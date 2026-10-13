import 'dart:async';
import 'dart:convert';
import 'package:crypto/crypto.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../data/notification_store.dart';
import '../domain/notification_history.dart';
import 'notification_observations.dart';
import 'notification_commits.dart';

final notificationStoreProvider = Provider<NotificationStore>(
  (ref) => SecureNotificationStore(),
);
final notificationHistoryProvider =
    NotifierProvider<NotificationHistoryController, NotificationHistoryState>(
      NotificationHistoryController.new,
    );

class NotificationHistoryState {
  const NotificationHistoryState({
    this.ledger = const NotificationLedger(),
    this.ready = false,
    this.failure = false,
    this.problem = NotificationStorageProblem.access,
  });
  final NotificationLedger ledger;
  final bool ready, failure;
  final NotificationStorageProblem problem;
  String get failureMessage => NotificationStorageFailure(problem).explanation;
}

/// Pure merge: source checkpoints suppress duplicates and older observations.
NotificationLedger mergeObservations(
  NotificationLedger ledger,
  ObservationBatch batch,
) {
  final checkpoints = {for (final c in ledger.checkpoints) c.key: c};
  final events = {for (final e in ledger.events) e.id: e};
  final preferences =
      ledger.preferences[batch.connectionId] ?? const AlertPreferences();
  for (final o in batch.observations) {
    final key = '${batch.connectionId}/${o.source}';
    final before = checkpoints[key];
    // Equal timestamps can advance a task phase (submit/accept in one tick),
    // but never regress a terminal task into an earlier progress phase.
    if (before != null &&
        (batch.observedAt.isBefore(before.observedAt) ||
            o.revision.isBefore(before.revision))) {
      continue;
    }
    final operation = o.source.startsWith('operation:');
    final backup = o.source.startsWith('backup:');
    if (operation && before != null && !_taskAdvance(before.code, o.code)) {
      continue;
    }
    if (backup && before != null && !_backupAdvance(before.code, o.code)) {
      continue;
    }
    if (before != null &&
        before.revision == o.revision &&
        (before.code == o.code || before.candidate == o.code)) {
      continue;
    }
    final stable = before?.code ?? o.initialCode ?? o.code;
    final needsConfirmation = stable != o.code && o.confirmations > 1;
    final consecutive =
        before != null &&
        before.candidate == o.code &&
        batch.observedAt.difference(before.observedAt) <=
            const Duration(minutes: 3);
    final samples = needsConfirmation
        ? (consecutive ? before.samples + 1 : 1)
        : 0;
    final confirmed = !needsConfirmation || samples >= o.confirmations;
    final nextCode = confirmed ? o.code : stable;
    final changed = before == null
        ? (operation ||
                  o.initialEvent &&
                      (o.initialCode == null || o.code != o.initialCode)) &&
              confirmed
        : before.code != nextCode;
    final baseline =
        o.baseline ||
        operation && !ledger.operationBaselines.contains(batch.connectionId);
    final cooling =
        changed &&
        !baseline &&
        before?.lastEventAt != null &&
        batch.observedAt.difference(before!.lastEventAt!) < o.cooldown;
    checkpoints[key] = SourceCheckpoint(
      connectionId: batch.connectionId,
      source: o.source,
      code: nextCode,
      observedAt: batch.observedAt,
      revision: o.revision,
      candidate: confirmed ? null : o.code,
      samples: confirmed ? 0 : samples,
      lastEventAt: changed && !baseline && !cooling
          ? batch.observedAt
          : before?.lastEventAt,
    );
    if (!changed || o.silent) continue;
    final identity = operation || backup
        ? '$key/${o.code.name}'
        : '$key/${o.code.name}/${o.revision.toUtc().toIso8601String()}';
    final id = 'event-${sha256.convert(utf8.encode(identity))}';
    events.putIfAbsent(
      id,
      () => NoticeEvent(
        id: id,
        connectionId: batch.connectionId,
        source: o.source,
        code: o.code,
        observedAt: batch.observedAt,
        occurredAt: o.occurredAt,
        evidence: o.evidence,
        scope: o.scope,
        decision: baseline
            ? AlertDecision.baseline
            : cooling
            ? AlertDecision.cooldown
            : preferences.decide(o.code, batch.observedAt),
        read: baseline,
        gap:
            o.gap ||
            before != null &&
                batch.observedAt.difference(before.observedAt) >
                    const Duration(minutes: 3),
      ),
    );
  }
  final ordered = checkpoints.values.toList()
    ..sort((a, b) {
      // Preserve journal checkpoints ahead of optional node observations so
      // clearing history cannot re-import retained power records on large labs.
      final priority = (b.source.startsWith('operation:') ? 1 : 0).compareTo(
        a.source.startsWith('operation:') ? 1 : 0,
      );
      return priority != 0 ? priority : b.observedAt.compareTo(a.observedAt);
    });
  return ledger
      .copyWith(
        events: events.values.toList(),
        checkpoints: ordered.take(NotificationLedger.maxCheckpoints).toList(),
        operationBaselines: {
          ...ledger.operationBaselines,
          if (batch.operationsReady) batch.connectionId,
        },
      )
      .retained(batch.observedAt);
}

bool _backupAdvance(EventCode before, EventCode after) {
  if (before == after) return true;
  if ({
    EventCode.backupSucceeded,
    EventCode.backupFailed,
    EventCode.backupWarning,
  }.contains(before)) {
    return false;
  }
  return before == EventCode.backupStarted ||
      before == EventCode.backupUnknown && after != EventCode.backupStarted;
}

bool _taskAdvance(EventCode before, EventCode after) {
  if (before == after) return true;
  if ({
    EventCode.succeeded,
    EventCode.failed,
    EventCode.rejected,
    EventCode.resolved,
  }.contains(before)) {
    return false;
  }
  if (before == EventCode.uncertain) {
    return {
      EventCode.succeeded,
      EventCode.failed,
      EventCode.resolved,
    }.contains(after);
  }
  return after.index > before.index;
}

class NotificationHistoryController extends Notifier<NotificationHistoryState> {
  bool _alive = true, _scheduled = false;
  bool _visible = false;
  Future<void>? _restoring;
  final Set<String> _removed = {};
  final Set<String> _firstSeen = {};
  Future<void> _writes = Future.value();
  NotificationLedger _persisted = const NotificationLedger();
  @override
  NotificationHistoryState build() {
    ref.listen(notificationObservationsProvider, (_, _) => _schedule());
    ref.onDispose(() => _alive = false);
    unawaited(Future.microtask(restore));
    return const NotificationHistoryState();
  }

  void _schedule() {
    if (_scheduled || !_alive || !_visible) return;
    _scheduled = true;
    scheduleMicrotask(() {
      _scheduled = false;
      if (_alive && _visible && state.ready && _restoring == null) _collect();
    });
  }

  void setVisible(bool visible) {
    if (!_alive || _visible == visible) return;
    _visible = visible;
    if (visible) {
      _firstSeen.clear();
      _schedule();
    }
  }

  /// Finish collection and verified commits before an unattended engine exits.
  Future<void> flush() async {
    await restore();
    if (_alive && _visible && state.ready) _collect();
    await _writes;
  }

  Future<void> restore() => _restoring ??= _restore().whenComplete(() {
    _restoring = null;
    _schedule();
  });

  Future<void> _restore() async {
    if (!_alive) return;
    try {
      await _writes;
      if (!_alive) return;
      final ledger = await ref.read(notificationStoreProvider).load();
      if (!_alive) return;
      final retained = ledger.retained(ref.read(notificationClockProvider)());
      if (retained.events.length != ledger.events.length) {
        await ref.read(notificationStoreProvider).save(retained);
        if (!_alive) return;
      }
      _persisted = retained;
      state = NotificationHistoryState(ledger: retained, ready: true);
    } catch (error) {
      if (_alive) {
        state = NotificationHistoryState(
          ledger: state.ledger,
          failure: true,
          problem: error is NotificationStorageFailure
              ? error.problem
              : NotificationStorageProblem.access,
        );
      }
    }
  }

  void _collect() {
    final batch = ref.read(notificationObservationsProvider);
    if (batch == null || _removed.contains(batch.connectionId)) return;
    final first = _firstSeen.add(batch.connectionId);
    // A changed observation after reopening may span an unobserved interval.
    final previous = state.ledger;
    var next = mergeObservations(previous, batch);
    if (first &&
        previous.checkpoints.any((c) => c.connectionId == batch.connectionId)) {
      final existing = previous.events.map((e) => e.id).toSet();
      next = next.copyWith(
        events: [
          for (final e in next.events)
            existing.contains(e.id)
                ? e
                : NoticeEvent(
                    id: e.id,
                    connectionId: e.connectionId,
                    source: e.source,
                    code: e.code,
                    observedAt: e.observedAt,
                    occurredAt: e.occurredAt,
                    evidence: e.evidence,
                    decision: e.decision,
                    scope: e.scope,
                    gap: true,
                    read: e.read,
                  ),
        ],
      );
    }
    if (SecureNotificationStore.encode(next) ==
        SecureNotificationStore.encode(previous)) {
      return;
    }
    _replace(next);
  }

  Future<bool> _replace(NotificationLedger ledger) {
    if (!_alive || !state.ready || _restoring != null) {
      return Future.value(false);
    }
    state = NotificationHistoryState(ledger: ledger, ready: true);
    final store = ref.read(notificationStoreProvider);
    final result = _writes
        .then((_) async {
          // Stop subsequent queued writes after any failed verification.
          if (!_alive) throw const NotificationStorageFailure();
          if (state.failure) throw NotificationStorageFailure(state.problem);
          await store.save(ledger);
          final previousIds = _persisted.events.map((e) => e.id).toSet();
          _persisted = ledger;
          if (_alive) {
            final events = [
              for (final e in ledger.events)
                if (!previousIds.contains(e.id)) e,
            ];
            if (events.isNotEmpty) {
              ref.read(notificationCommitsProvider).add(events);
            }
          }
        })
        .then(
          (_) => true,
          onError: (Object error) {
            if (_alive) {
              state = NotificationHistoryState(
                ledger: state.ledger,
                failure: true,
                problem: error is NotificationStorageFailure
                    ? error.problem
                    : NotificationStorageProblem.access,
              );
            }
            return false;
          },
        );
    // Record failure before releasing the next write in the queue.
    _writes = result.then<void>((_) {});
    return result;
  }

  Future<bool> observe(ObservationBatch batch) {
    if (!_visible || !state.ready || _removed.contains(batch.connectionId)) {
      return Future.value(false);
    }
    final next = mergeObservations(state.ledger, batch);
    if (SecureNotificationStore.encode(next) ==
        SecureNotificationStore.encode(state.ledger)) {
      return Future.value(true);
    }
    return _replace(next);
  }

  Future<bool> preferences(String connectionId, AlertPreferences value) =>
      _replace(
        state.ledger
            .copyWith(
              preferences: {...state.ledger.preferences, connectionId: value},
              checkpoints:
                  identical(
                    state.ledger.preferences[connectionId]?.health,
                    value.health,
                  )
                  ? state.ledger.checkpoints
                  : state.ledger.checkpoints
                        .where(
                          (c) =>
                              c.connectionId != connectionId ||
                              ![
                                'storage:',
                                'cpu:',
                                'memory:',
                                'guest:',
                                'age:',
                              ].any(c.source.startsWith),
                        )
                        .toList(),
            )
            .retained(ref.read(notificationClockProvider)()),
      );
  Future<bool> markRead(String connectionId) => _replace(
    state.ledger.copyWith(
      events: [
        for (final e in state.ledger.events)
          e.connectionId == connectionId ? e.markRead() : e,
      ],
    ),
  );
  Future<bool> clearHistory(String connectionId) => _replace(
    state.ledger.copyWith(
      events: state.ledger.events
          .where((e) => e.connectionId != connectionId)
          .toList(),
    ),
  );
  Future<bool> dismiss(String eventId) => _replace(
    state.ledger.copyWith(
      events: state.ledger.events.where((e) => e.id != eventId).toList(),
    ),
  );
  Future<bool> forgetConnection(String connectionId) async {
    if (!state.ready || _restoring != null) {
      await restore();
      if (!state.ready) return false;
    }
    _removed.add(connectionId);
    return _replace(
      state.ledger.copyWith(
        events: state.ledger.events
            .where((e) => e.connectionId != connectionId)
            .toList(),
        checkpoints: state.ledger.checkpoints
            .where((c) => c.connectionId != connectionId)
            .toList(),
        preferences: {...state.ledger.preferences}..remove(connectionId),
        operationBaselines: {...state.ledger.operationBaselines}
          ..remove(connectionId),
      ),
    );
  }
}
