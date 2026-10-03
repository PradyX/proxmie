import 'dart:async';
import 'dart:math';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/health/application/health_observations.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import '../data/backup_task_parser.dart';
import '../domain/observed_backup.dart';

final backupObserverProvider =
    NotifierProvider<BackupObserver, BackupObserverState>(BackupObserver.new);

class BackupObserverState {
  const BackupObserverState({
    this.connectionId,
    this.sourceUrl,
    this.checkedAt,
    this.tasks = const [],
    this.coverage = const [],
    this.loading = false,
    this.fresh = false,
    this.failure,
  });
  final String? connectionId, sourceUrl;
  final DateTime? checkedAt;
  final List<ObservedBackup> tasks;
  final List<BackupCoverage> coverage;
  final bool loading, fresh;
  final ConnectionFailure? failure;
}

class _Catchup {
  _Catchup(this.from, this.until);
  final DateTime from, until;
  int offset = 0;
  bool partial = false;
  DateTime? oldest;
}

/// Uses shared foreground inventory ticks; no timer or hidden/background reads.
/// At most two nodes, eight list pages, two scoped permission reads and eight
/// exact statuses per tick, serial.
class BackupObserver extends Notifier<BackupObserverState> {
  bool _alive = true, _visible = false, _scheduled = false, _running = false;
  int _epoch = 0, _nodeIndex = 0, _failures = 0;
  Object? _identity;
  ConnectionVerification? _verification;
  DateTime? _lastInventory, _retryAt;
  CancelToken? _cancel;
  final Map<String, _Catchup> _catchup = {};
  final Map<String, BackupCoverage> _coverage = {};
  final Map<String, ObservedBackup> _tasks = {};

  @override
  BackupObserverState build() {
    ref.listen(liveInventoryProvider, (_, _) => _schedule());
    ref.listen(liveConnectionProvider, (_, _) => _schedule());
    ref.listen(
      companionProvider.select((s) => s.activeProfile),
      (_, _) => _schedule(),
    );
    ref.listen(
      notificationHistoryProvider.select((s) => s.ready),
      (_, _) => _schedule(),
    );
    ref.onDispose(() {
      _alive = false;
      _cancel?.cancel();
    });
    return const BackupObserverState();
  }

  void setVisible(bool visible) {
    if (_visible == visible) return;
    _visible = visible;
    _epoch++;
    _cancel?.cancel();
    if (visible) _lastInventory = null;
    _schedule();
  }

  void _schedule() {
    if (!_alive || _scheduled) return;
    _scheduled = true;
    scheduleMicrotask(() {
      _scheduled = false;
      if (_alive) unawaited(_sync());
    });
  }

  bool _eligible(ConnectionVerification verification) {
    final live = ref.read(liveConnectionProvider);
    final inventory = ref.read(liveInventoryProvider);
    return _alive &&
        _visible &&
        live.connected &&
        identical(live.verification, verification) &&
        inventory.monitoring &&
        inventory.fresh &&
        inventory.snapshot?.connectionId == live.saved?.id &&
        ref.read(companionProvider).activeProfile?.id == live.saved?.id &&
        inventory.snapshot?.sourceUrl == verification.activeUrl &&
        ref.read(notificationHistoryProvider).ready;
  }

  Future<void> _sync() async {
    final live = ref.read(liveConnectionProvider);
    final saved = live.saved;
    final key = saved == null
        ? null
        : (
            saved.id,
            saved.credentialId,
            saved.authenticationMethod,
            saved.primary.url,
            saved.localBackup?.url,
            saved.primaryFingerprint,
            saved.backupFingerprint,
          );
    if (key != _identity) {
      _epoch++;
      _cancel?.cancel();
      _identity = key;
      _tasks.clear();
      _coverage.clear();
      _catchup.clear();
      _lastInventory = null;
      _retryAt = null;
      _failures = 0;
      _nodeIndex = 0;
      state = const BackupObserverState();
    }
    if (!identical(_verification, live.verification)) {
      _epoch++;
      _cancel?.cancel();
      _verification = live.verification;
      _lastInventory = null;
      _catchup.clear();
      _coverage.clear();
    }
    final v = live.verification;
    if (v == null || !_eligible(v)) {
      _epoch++;
      _cancel?.cancel();
      final inventory = ref.read(liveInventoryProvider);
      final checked = state.checkedAt;
      final now = ref.read(notificationClockProvider)();
      final retained =
          v != null &&
          live.connected &&
          inventory.fresh &&
          state.connectionId == saved?.id &&
          state.sourceUrl == v.activeUrl &&
          checked != null &&
          !now.isBefore(checked) &&
          now.difference(checked) <
              ref.read(inventoryRefreshPolicyProvider).freshFor;
      if (state.fresh != retained || state.loading) {
        state = _state(fresh: retained, failure: state.failure);
      }
      return;
    }
    final inventory = ref.read(liveInventoryProvider).snapshot!;
    if (_running || inventory.checkedAt == _lastInventory) return;
    _lastInventory = inventory.checkedAt;
    final history = ref.read(notificationHistoryProvider);
    final prefs =
        history.ledger.preferences[saved!.id] ?? const AlertPreferences();
    await ref
        .read(notificationHistoryProvider.notifier)
        .observe(
          ObservationBatch(
            saved.id,
            ref.read(notificationClockProvider)(),
            healthObservations(inventory, prefs.health, history.ledger),
          ),
        );
    if (!_eligible(v)) return;
    final now = ref.read(notificationClockProvider)();
    if (_retryAt?.isAfter(now) == true) return;
    _running = true;
    final epoch = _epoch;
    final cancel = CancelToken();
    _cancel = cancel;
    bool current() => epoch == _epoch && _eligible(v);
    state = _state(loading: true, fresh: state.fresh);
    try {
      final auth = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(v);
      if (!current()) return;
      final transport = ref.read(proxmoxClientProvider).transport;
      final address = ServerAddress.parse(v.activeUrl);
      final nodes = inventory.nodes
          .where((n) => n.status == NodeStatus.online)
          .take(64)
          .toList();
      final newSources = <String>{};
      for (var n = 0; n < min(2, nodes.length); n++) {
        final node = nodes[(_nodeIndex + n) % nodes.length].name;
        final window = _catchup.putIfAbsent(
          node,
          () => _Catchup(now.subtract(const Duration(days: 8)), now),
        );
        final active = BackupTaskParser.page(
          await transport.nodeBackupTasks(
            address,
            auth,
            v.certificate,
            cancel,
            node: node,
            source: 'active',
            start: 0,
            limit: 50,
            since: now.subtract(const Duration(days: 30)),
            until: now,
          ),
          node,
        );
        if (!current()) return;
        window.partial |= active.partial || active.rowCount == 50;
        void retain(BackupTaskPage page) {
          for (final task in page.tasks) {
            newSources.add(task.source);
            final old = _tasks[task.source];
            // A list cannot overwrite an authoritative terminal result.
            if (old?.verified == true &&
                old!.result != ObservedBackupResult.running &&
                old.result != ObservedBackupResult.unknown) {
              continue;
            }
            _tasks[task.source] = task;
          }
        }

        retain(active);
        var drained = false;
        for (var p = 0; p < 3; p++) {
          final page = BackupTaskParser.page(
            await transport.nodeBackupTasks(
              address,
              auth,
              v.certificate,
              cancel,
              node: node,
              source: 'archive',
              start: window.offset,
              limit: 50,
              since: window.from,
              until: window.until,
            ),
            node,
          );
          if (!current()) return;
          for (final task in page.tasks) {
            if (window.oldest == null ||
                task.startedAt.isBefore(window.oldest!)) {
              window.oldest = task.startedAt;
            }
          }
          retain(page);
          window.partial |= page.partial;
          window.offset += page.rowCount;
          if (page.rowCount < 50) {
            drained = true;
            break;
          }
          if (window.offset >= 10000) break;
        }
        var audited = false;
        try {
          final permissions = await transport.backupNodePermissions(
            address,
            auth,
            v.certificate,
            cancel,
            node: node,
          );
          if (!current()) return;
          final exact = permissions is Map ? permissions['/nodes/$node'] : null;
          audited =
              exact is Map &&
              exact.containsKey('Sys.Audit') &&
              [0, 1, false, true].contains(exact['Sys.Audit']);
        } on ConnectionFailure catch (failure) {
          if (!current()) return;
          if (failure.problem != ConnectionProblem.permission &&
              failure.problem != ConnectionProblem.response) {
            rethrow;
          }
        }
        _coverage[node] = BackupCoverage(
          node: node,
          from: window.oldest ?? window.until,
          through: window.until,
          complete: drained && !window.partial && audited && !inventory.partial,
        );
        if (drained || window.offset >= 10000) _catchup.remove(node);
      }
      if (nodes.isNotEmpty) {
        _nodeIndex = (_nodeIndex + min(2, nodes.length).toInt()) % nodes.length;
      }
      final checkpoints = {
        for (final c
            in ref.read(notificationHistoryProvider).ledger.checkpoints)
          if (c.connectionId == saved.id) c.source: c,
      };
      final pending =
          _tasks.values
              .where(
                (t) =>
                    !t.verified &&
                        !{
                          EventCode.backupSucceeded,
                          EventCode.backupWarning,
                          EventCode.backupFailed,
                        }.contains(checkpoints[t.source]?.code) ||
                    t.result == ObservedBackupResult.running ||
                    t.result == ObservedBackupResult.unknown,
              )
              .toList()
            ..sort((a, b) {
              final priority =
                  (b.result == ObservedBackupResult.running ? 1 : 0).compareTo(
                    a.result == ObservedBackupResult.running ? 1 : 0,
                  );
              return priority != 0
                  ? priority
                  : b.startedAt.compareTo(a.startedAt);
            });
      final checkedSources = <String>{};
      var statusLimited = pending.length > 8;
      for (final task in pending.take(8)) {
        if (!current()) return;
        checkedSources.add(task.source);
        try {
          final checked = BackupTaskParser.status(
            await transport.backupTaskStatus(
              address,
              auth,
              v.certificate,
              cancel,
              node: task.node,
              taskId: task.taskId,
            ),
            task,
          );
          _tasks[task.source] = checked;
          if (checked.result == ObservedBackupResult.unknown) {
            statusLimited = true;
          }
        } on ConnectionFailure catch (failure) {
          if (!current()) return;
          if ({
            ConnectionProblem.unreachable,
            ConnectionProblem.authentication,
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
          }.contains(failure.problem)) {
            rethrow;
          }
          statusLimited = true;
          _tasks[task.source] = ObservedBackup(
            taskId: task.taskId,
            node: task.node,
            startedAt: task.startedAt,
            guestId: task.guestId,
            endedAt: task.endedAt,
            result: ObservedBackupResult.unknown,
          );
        }
      }
      if (!current()) return;
      // Persisted terminal checkpoints carry exact evidence across restarts.
      for (final task in _tasks.values.toList()) {
        final c = checkpoints[task.source];
        if (!task.verified &&
            c != null &&
            _code(task.result) == c.code &&
            {
              EventCode.backupSucceeded,
              EventCode.backupFailed,
              EventCode.backupWarning,
            }.contains(c.code)) {
          _tasks[task.source] = ObservedBackup(
            taskId: task.taskId,
            node: task.node,
            startedAt: task.startedAt,
            guestId: task.guestId,
            endedAt: task.endedAt,
            result: task.result,
            verified: true,
          );
        }
      }
      if (statusLimited || _tasks.length > 128) {
        for (final node in _coverage.keys.toList()) {
          final c = _coverage[node]!;
          _coverage[node] = BackupCoverage(
            node: node,
            from: c.from,
            through: c.through,
            complete: false,
          );
        }
      }
      final observations = <NoticeObservation>[];
      for (final task in _tasks.values.where(
        (t) =>
            newSources.contains(t.source) || checkedSources.contains(t.source),
      )) {
        final terminal = task.result != ObservedBackupResult.running;
        final code = task.verified
            ? _code(task.result)
            : EventCode.backupUnknown;
        final previous = checkpoints[task.source];
        // Initial archived records are quiet, using original server event time.
        // Subsequent short jobs have only a terminal event, never a fake start.
        final old =
            (task.endedAt ?? task.startedAt).isBefore(
              now.subtract(const Duration(minutes: 3)),
            ) &&
            previous == null;
        observations.add(
          NoticeObservation(
            task.source,
            code,
            now,
            occurredAt: terminal ? task.endedAt : task.startedAt,
            scope: EventScope(
              node: task.node,
              guestId: task.guestId,
              durationSeconds: terminal ? task.durationSeconds : null,
            ),
            evidence: EventEvidence.backupTask,
            initialEvent:
                !terminal ||
                !old ||
                !checkpoints.containsKey('coverage:${task.node}'),
            baseline: old && terminal,
            gap: terminal && previous == null,
          ),
        );
      }
      for (final c in _coverage.values) {
        observations.add(
          NoticeObservation(
            'coverage:${c.node}',
            c.complete
                ? EventCode.backupCoverageAvailable
                : EventCode.backupCoverageUnknown,
            now,
            scope: EventScope(node: c.node),
          ),
        );
      }
      observations.addAll(
        backupAgeObservations(
          inventory,
          prefs,
          _tasks.values.toList(),
          _coverage.values.toList(),
          now,
        ),
      );
      if (!current()) return;
      await ref
          .read(notificationHistoryProvider.notifier)
          .observe(ObservationBatch(saved.id, now, observations));
      if (!current()) return;
      _failures = 0;
      _retryAt = null;
      // Bounded memory, retaining unresolved tasks preferentially.
      final kept = _tasks.values.toList()
        ..sort((a, b) => b.startedAt.compareTo(a.startedAt));
      _tasks
        ..clear()
        ..addEntries(kept.take(128).map((t) => MapEntry(t.source, t)));
      state = _state(fresh: true, checkedAt: now);
    } catch (error) {
      if (!current()) return;
      final failure = error is ConnectionFailure
          ? error
          : BackupTaskParser.invalid;
      if (failure.problem == ConnectionProblem.cancelled) return;
      _failures++;
      _retryAt = now.add(
        Duration(seconds: min(300, 60 * pow(2, min(_failures - 1, 3)).toInt())),
      );
      _coverage.clear();
      _catchup.clear();
      state = _state(fresh: false, failure: failure);
      if ({
        ConnectionProblem.unreachable,
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
      }.contains(failure.problem)) {
        ref.read(liveConnectionProvider.notifier).reportReadFailure(v, failure);
      }
    } finally {
      _running = false;
      if (_alive && epoch != _epoch) {
        _lastInventory = null;
        _schedule();
      }
    }
  }

  BackupObserverState _state({
    bool loading = false,
    bool fresh = false,
    DateTime? checkedAt,
    ConnectionFailure? failure,
  }) => BackupObserverState(
    connectionId: ref.read(liveConnectionProvider).saved?.id,
    sourceUrl: _verification?.activeUrl,
    checkedAt: checkedAt ?? state.checkedAt,
    tasks: List.unmodifiable(
      _tasks.values.map(
        (t) => t.verified || t.result == ObservedBackupResult.running
            ? t
            : ObservedBackup(
                taskId: t.taskId,
                node: t.node,
                startedAt: t.startedAt,
                guestId: t.guestId,
                endedAt: t.endedAt,
                result: ObservedBackupResult.unknown,
              ),
      ),
    ),
    coverage: List.unmodifiable(_coverage.values),
    loading: loading,
    fresh: fresh,
    failure: failure,
  );
}

EventCode _code(ObservedBackupResult r) => switch (r) {
  ObservedBackupResult.running => EventCode.backupStarted,
  ObservedBackupResult.succeeded => EventCode.backupSucceeded,
  ObservedBackupResult.warning => EventCode.backupWarning,
  ObservedBackupResult.failed => EventCode.backupFailed,
  ObservedBackupResult.unknown => EventCode.backupUnknown,
};

List<NoticeObservation> backupAgeObservations(
  LiveInventory inventory,
  AlertPreferences prefs,
  List<ObservedBackup> tasks,
  List<BackupCoverage> coverage,
  DateTime now,
) {
  final result = <NoticeObservation>[];
  final cutoff = now.subtract(Duration(days: prefs.health.backupAgeDays));
  final ambiguous = tasks.any(
    (t) =>
        !t.startedAt.isBefore(cutoff) &&
        (t.guestId == null ||
            t.result == ObservedBackupResult.unknown ||
            t.result == ObservedBackupResult.succeeded && t.endedAt == null),
  );
  final enough =
      !ambiguous &&
      !inventory.partial &&
      inventory.nodes.isNotEmpty &&
      inventory.nodes.every(
        (n) =>
            n.status == NodeStatus.online &&
            coverage.any(
              (c) =>
                  c.node == n.name &&
                  c.complete &&
                  !c.from.isAfter(cutoff) &&
                  now.difference(c.through) <= const Duration(minutes: 3),
            ),
      );
  for (final guest in inventory.guests.where(
    (g) => prefs.health.protectedGuests.contains(g.routeId) && !g.template,
  )) {
    final successful = tasks.any(
      (t) =>
          t.verified &&
          t.guestId == guest.id &&
          t.node == guest.node &&
          t.result == ObservedBackupResult.succeeded &&
          t.endedAt != null &&
          !t.endedAt!.isBefore(cutoff),
    );
    final code = successful
        ? EventCode.backupRecent
        : enough
        ? EventCode.backupOverdue
        : EventCode.backupAgeUnknown;
    result.add(
      NoticeObservation(
        'age:${guest.routeId}',
        code,
        now,
        scope: EventScope(
          node: guest.node,
          kind: guest.kind,
          guestId: guest.id,
        ),
        initialCode: EventCode.backupAgeUnknown,
        initialEvent: true,
        confirmations: prefs.health.samples,
        cooldown: Duration(minutes: prefs.health.cooldownMinutes),
      ),
    );
  }
  return result;
}
