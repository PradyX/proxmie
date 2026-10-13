import 'dart:async';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../brief/application/guest_pins.dart';
import '../../companion/domain/companion_models.dart';
import '../../connections/application/live_connection_controller.dart';
import '../../connections/domain/live_connection.dart';
import '../../console/domain/console_session.dart';
import '../../operations/application/operation_controller.dart';
import '../../provisioning/application/provisioning_controller.dart';
import '../data/installation_store.dart';
import '../domain/installation.dart';
import '../data/catalog_parser.dart';
import '../data/node_shell.dart';
import '../data/upstream_result.dart';
import '../data/upstream_tmux.dart';
import 'installation_controller.dart';
import '../domain/upstream_script.dart';

final upstreamRunsProvider =
    StateNotifierProvider<UpstreamRunsController, UpstreamRunsState>((ref) {
      final controller = UpstreamRunsController(ref);
      unawaited(controller.load());
      return controller;
    });

/// What this app actually observed in the original shell. An exit code is
/// evidence of the command's result, not verification of the installed app.
enum UpstreamRunEvidence { reserved, submissionAttempted, started, exited }

class UpstreamRun {
  const UpstreamRun({
    required this.id,
    required this.target,
    required this.slug,
    required this.source,
    required this.fingerprint,
    required this.at,
    this.reviewed = false,
    this.evidence = UpstreamRunEvidence.reserved,
    this.exitCode,
    this.resultVersion = 0,
    this.tmuxVersion = 0,
  });
  final String id, slug, fingerprint;
  final ConsoleTarget target;
  final Uri source;
  final DateTime at;
  final bool reviewed;
  final UpstreamRunEvidence evidence;
  final int? exitCode;
  final int resultVersion;
  final int tmuxVersion;
  String? get sessionName => tmuxVersion == 1 ? UpstreamTmux.session(id) : null;
  String get resultDigest => UpstreamResult.digest({
    'id': id,
    'target':
        '${target.connectionId}:${target.node}:${target.isNode ? "node" : target.id}',
    'source': source.toString(),
    'fingerprint': fingerprint,
    'at': at.toUtc().toIso8601String(),
    'version': resultVersion,
    if (tmuxVersion != 0) 'tmuxVersion': tmuxVersion,
  });

  UpstreamRun copyWith({
    bool? reviewed,
    UpstreamRunEvidence? evidence,
    int? exitCode,
  }) => UpstreamRun(
    id: id,
    target: target,
    slug: slug,
    source: source,
    fingerprint: fingerprint,
    at: at,
    reviewed: reviewed ?? this.reviewed,
    evidence: evidence ?? this.evidence,
    exitCode: exitCode ?? this.exitCode,
    resultVersion: resultVersion,
    tmuxVersion: tmuxVersion,
  );

  Map<String, Object?> toJson() => {
    'id': id,
    'connectionId': target.connectionId,
    'node': target.node,
    'guestId': target.isNode ? null : target.id,
    'slug': slug,
    'source': source.toString(),
    'fingerprint': fingerprint,
    'at': at.toUtc().toIso8601String(),
    'reviewed': reviewed,
    'evidence': evidence.name,
    'exitCode': exitCode,
    'resultVersion': resultVersion,
    'tmuxVersion': tmuxVersion,
  };
  factory UpstreamRun.fromJson(Map row, {int schemaVersion = 2}) {
    final guestId = row['guestId'];
    final target = guestId == null
        ? ConsoleTarget.node(
            row['connectionId'] as String,
            row['node'] as String,
          )
        : ConsoleTarget(
            row['connectionId'] as String,
            row['node'] as String,
            // Only existing LXCs have an internal guest terminal.
            GuestKind.container,
            guestId as int,
            ConsoleMode.terminal,
          );
    final source = CatalogParser.sourceUrl(row['source']);
    final evidence = schemaVersion == 1
        ? UpstreamRunEvidence.reserved
        : UpstreamRunEvidence.values.singleWhere(
            (value) => value.name == row['evidence'],
          );
    final exitCode = schemaVersion == 1 ? null : row['exitCode'];
    final resultVersion = schemaVersion < 3 ? 0 : row['resultVersion'];
    final tmuxVersion = schemaVersion < 4 ? 0 : row['tmuxVersion'];
    if ((resultVersion != 0 && resultVersion != 1) ||
        (tmuxVersion != 0 && tmuxVersion != 1) ||
        (tmuxVersion == 1 && resultVersion != 1) ||
        !target.valid ||
        !RegExp(r'^server-[a-f0-9]{32}$').hasMatch(target.connectionId) ||
        !RegExp(r'^upstream-[a-f0-9]{32}$').hasMatch(row['id'] as String) ||
        !RegExp(
          r'^[a-z0-9][a-z0-9_-]{0,99}$',
        ).hasMatch(row['slug'] as String) ||
        !RegExp(r'^[a-f0-9]{64}$').hasMatch(row['fingerprint'] as String) ||
        source == null ||
        row['reviewed'] is! bool ||
        (evidence == UpstreamRunEvidence.exited
            ? exitCode is! int || exitCode < 0 || exitCode > 255
            : exitCode != null)) {
      throw UpstreamRunsController.storageFailure;
    }
    return UpstreamRun(
      id: row['id'] as String,
      target: target,
      slug: row['slug'] as String,
      source: source,
      fingerprint: row['fingerprint'] as String,
      at: DateTime.parse(row['at'] as String),
      reviewed: row['reviewed'] as bool,
      evidence: evidence,
      exitCode: exitCode as int?,
      resultVersion: resultVersion as int,
      tmuxVersion: tmuxVersion as int,
    );
  }
}

class UpstreamRunsState {
  const UpstreamRunsState({
    this.ready = false,
    this.busy = false,
    this.records = const [],
    this.failure,
  });
  final bool ready, busy;
  final List<UpstreamRun> records;
  final ConnectionFailure? failure;
  bool pendingOn(String connectionId, String node) => records.any(
    (r) =>
        !r.reviewed &&
        r.target.connectionId == connectionId &&
        r.target.node == node,
  );
}

/// Submission identity and bounded shell evidence are durable. Terminal output
/// and credentials are never stored. Recovery may attach an existing tmux PTY;
/// it never replays an installer command.
class UpstreamRunsController extends StateNotifier<UpstreamRunsState> {
  UpstreamRunsController(this.ref) : super(const UpstreamRunsState());
  final Ref ref;
  static const key = 'proxmie.scripts.upstream-runs.v1';
  static const storageFailure = ConnectionFailure(
    ConnectionProblem.storage,
    'Script attempts could not be verified in secure storage. Existing data was preserved.',
  );
  Future<void> _tail = Future.value();
  bool _alive = true;
  final _forgotten = <String>{};

  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) => work());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  @override
  void dispose() {
    _alive = false;
    super.dispose();
  }

  static List<UpstreamRun> decode(String raw) {
    try {
      if (raw.length > 128 * 1024) throw storageFailure;
      final data = jsonDecode(raw) as Map;
      final rows = data['records'] as List;
      final version = data['schemaVersion'];
      if (![1, 2, 3, 4].contains(version) || rows.length > 50) {
        throw storageFailure;
      }
      final records = rows
          .map((r) => UpstreamRun.fromJson(r as Map, schemaVersion: version))
          .toList();
      if (records.map((r) => r.id).toSet().length != records.length) {
        throw storageFailure;
      }
      return List.unmodifiable(records);
    } catch (_) {
      throw storageFailure;
    }
  }

  Future<void> load() => _serial(() async {
    if (state.ready) return;
    try {
      final raw = await ref.read(companionPrefProvider).load(key);
      if (_alive) {
        state = UpstreamRunsState(
          ready: true,
          records: raw == null ? [] : decode(raw),
        );
      }
    } catch (_) {
      if (_alive) state = const UpstreamRunsState(failure: storageFailure);
    }
  });
  Future<void> _save(List<UpstreamRun> records) async {
    final raw = jsonEncode({
      'schemaVersion': 4,
      'records': records.map((r) => r.toJson()).toList(),
    });
    decode(raw);
    final store = ref.read(companionPrefProvider);
    await store.save(key, raw);
    if (await store.load(key) != raw) throw storageFailure;
    if (_alive) {
      state = UpstreamRunsState(
        ready: true,
        records: List.unmodifiable(records),
      );
    }
  }

  Future<UpstreamRun> reserve(
    ConsoleTarget target,
    UpstreamScript script,
    ConnectionVerification verification, {
    bool persistentTerminal = false,
  }) => _serial(() async {
    if (!state.ready ||
        state.failure != null ||
        _forgotten.contains(target.connectionId)) {
      throw storageFailure;
    }
    if (!target.valid ||
        target.mode != ConsoleMode.terminal ||
        (!target.isNode &&
            (target.kind != GuestKind.container || !script.allowsGuest)) ||
        ref.read(liveConnectionProvider).saved?.id != target.connectionId ||
        !identical(
          ref.read(liveConnectionProvider).verification,
          verification,
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review the target again.',
      );
    }
    if (state.pendingOn(target.connectionId, target.node)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Review the earlier script attempt on this node before starting another.',
      );
    }
    await _checkOtherWork(target);
    _checkConnection(target, verification);
    final retained = state.records.toList();
    if (retained.length >= 50) {
      final reviewed = retained.where((r) => r.reviewed).toList()
        ..sort((a, b) => a.at.compareTo(b.at));
      if (reviewed.isEmpty) throw storageFailure;
      retained.remove(reviewed.first);
    }
    final run = UpstreamRun(
      id: 'upstream-${NodeShell.nonce()}',
      target: target,
      slug: script.entry.slug,
      source: script.source,
      fingerprint: verification.certificate.fingerprint,
      at: DateTime.now(),
      resultVersion: 1,
      tmuxVersion: persistentTerminal ? 1 : 0,
    );
    state = UpstreamRunsState(ready: true, busy: true, records: state.records);
    try {
      await _save([...retained, run]);
      return run;
    } catch (_) {
      if (_alive) {
        state = UpstreamRunsState(
          records: state.records,
          failure: storageFailure,
        );
      }
      throw storageFailure;
    }
  });
  void _checkConnection(
    ConsoleTarget target,
    ConnectionVerification verification,
  ) {
    final live = ref.read(liveConnectionProvider);
    if (!_alive ||
        _forgotten.contains(target.connectionId) ||
        !live.connected ||
        live.saved?.id != target.connectionId ||
        !identical(live.verification, verification)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review the target again.',
      );
    }
  }

  Future<void> _checkOtherWork(ConsoleTarget target) async {
    final reuse = await ref.read(guestReuseStoreProvider).load();
    if (reuse.records.any(
          (r) =>
              r.request.source.connectionId == target.connectionId && r.blocks,
        ) ||
        (ref.exists(guestReuseProvider) && ref.read(guestReuseProvider).busy)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Finish or review the guest copy in Activity before starting a script.',
      );
    }
    final installs = await ref.read(installationStoreProvider).load();
    final creates = await ref.read(provisioningStoreProvider).load();
    final operations = await ref.read(operationStoreProvider).load();
    if (installs.any(
          (r) =>
              r.connectionId == target.connectionId &&
              r.settings.node == target.node &&
              {
                InstallationPhase.reserved,
                InstallationPhase.running,
                InstallationPhase.uncertain,
              }.contains(r.phase),
        ) ||
        creates.any(
          (r) =>
              r.connectionId == target.connectionId &&
              r.node == target.node &&
              r.blocks,
        ) ||
        operations.any(
          (r) =>
              r.target.connectionId == target.connectionId &&
              r.target.node == target.node &&
              r.blocksTarget,
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Review the pending installation, creation or power operation on this node before starting a script.',
      );
    }
  }

  /// Recheck after durable reservation, immediately before the single send.
  /// Other workflows also check this journal after making their reservations.
  Future<void> verifySubmission(
    UpstreamRun run,
    ConnectionVerification verification,
  ) async {
    await _checkOtherWork(run.target);
    _checkConnection(run.target, verification);
    if (!state.ready ||
        state.failure != null ||
        !state.records.any((r) => r.id == run.id && !r.reviewed)) {
      throw storageFailure;
    }
  }

  void verifyResume(UpstreamRun run, ConnectionVerification verification) {
    _checkConnection(run.target, verification);
    if (!state.ready ||
        state.failure != null ||
        run.tmuxVersion != 1 ||
        run.fingerprint != verification.certificate.fingerprint ||
        !state.records.any(
          (r) =>
              r.id == run.id &&
              !r.reviewed &&
              r.resultDigest == run.resultDigest &&
              r.tmuxVersion == 1,
        )) {
      throw NodeResultFailure.failure;
    }
  }

  /// Monotonic, connection-bound observations from the original terminal.
  /// No observation reviews an attempt or unlocks another submission.
  Future<void> observe(
    String id,
    ConnectionVerification verification,
    UpstreamRunEvidence evidence, {
    int? exitCode,
  }) => _serial(() async {
    if (!_alive) return;
    if (!state.ready || state.failure != null) throw storageFailure;
    final matches = state.records.where((r) => r.id == id).toList();
    if (matches.isEmpty || matches.single.reviewed) return;
    final run = matches.single;
    _checkConnection(run.target, verification);
    if (run.fingerprint != verification.certificate.fingerprint ||
        (evidence == UpstreamRunEvidence.exited
            ? exitCode == null || exitCode < 0 || exitCode > 255
            : exitCode != null)) {
      throw storageFailure;
    }
    if (evidence.index <= run.evidence.index) return;
    try {
      await _save([
        for (final record in state.records)
          if (record.id == id)
            record.copyWith(evidence: evidence, exitCode: exitCode)
          else
            record,
      ]);
    } catch (_) {
      if (_alive) {
        state = UpstreamRunsState(
          records: state.records,
          failure: storageFailure,
        );
      }
      throw storageFailure;
    }
  });

  /// Explicit, read-only receipt lookup. Restoration never opens a shell.
  Future<void> reconcile(UpstreamRun run) async {
    final verification = ref.read(liveConnectionProvider).verification;
    if (!state.ready ||
        state.failure != null ||
        !state.records.any(
          (r) =>
              r.id == run.id &&
              !r.reviewed &&
              r.resultDigest == run.resultDigest,
        ) ||
        run.resultVersion != 1 ||
        run.reviewed ||
        verification == null ||
        run.fingerprint != verification.certificate.fingerprint) {
      throw NodeResultFailure.failure;
    }
    _checkConnection(run.target, verification);
    final auth = await ref
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(verification);
    _checkConnection(run.target, verification);
    final shell = await ref.read(installationShellOpenerProvider)(
      verification,
      auth,
      run.target.node,
    );
    try {
      final code = UpstreamResult.parse(
        jsonDecode(
          await shell.run(
            UpstreamResult.read(
              run.id,
              run.resultDigest,
              guestId: run.target.isNode ? null : run.target.id,
            ),
          ),
        ),
        run.id,
        run.resultDigest,
      );
      _checkConnection(run.target, verification);
      await observe(
        run.id,
        verification,
        code == null ? UpstreamRunEvidence.started : UpstreamRunEvidence.exited,
        exitCode: code,
      );
    } finally {
      await shell.close();
    }
  }

  Future<void> acknowledge(String id) => _serial(() async {
    if (!state.ready || state.failure != null) throw storageFailure;
    await _save([
      for (final run in state.records)
        if (run.id == id) run.copyWith(reviewed: true) else run,
    ]);
  });
  Future<bool> forgetConnection(String id) {
    _forgotten.add(id);
    return _serial(() async {
      if (!state.ready) return false;
      if (!state.records.any((r) => r.target.connectionId == id)) return true;
      try {
        await _save(
          state.records.where((r) => r.target.connectionId != id).toList(),
        );
        return true;
      } catch (_) {
        return false;
      }
    });
  }
}

/// Only observes the private receipt while an installer terminal is visible.
/// A missing receipt during launch is temporary; it never triggers a submit.
final upstreamResultWatchProvider = Provider.autoDispose.family<void, String>((
  ref,
  id,
) {
  var alive = true, busy = false;
  Future<void> read() async {
    if (!alive || busy) return;
    final matches = ref
        .read(upstreamRunsProvider)
        .records
        .where((r) => r.id == id);
    if (matches.length != 1 ||
        matches.single.reviewed ||
        matches.single.evidence == UpstreamRunEvidence.exited) {
      return;
    }
    busy = true;
    try {
      await ref.read(upstreamRunsProvider.notifier).reconcile(matches.single);
    } catch (_) {
      // Input/output remain in the PTY; retry only the read on a later tick.
    } finally {
      busy = false;
    }
  }

  final timer = Timer.periodic(
    const Duration(seconds: 10),
    (_) => unawaited(read()),
  );
  ref.onDispose(() {
    alive = false;
    timer.cancel();
  });
});

/// Shared guard for structured creation/installation, including their final
/// submission checks. Failure to read this separate journal disables writes.
Future<void> checkUpstreamNode(
  Ref ref,
  String connectionId,
  String node,
) async {
  final controller = ref.read(upstreamRunsProvider.notifier);
  await controller.load();
  final state = ref.read(upstreamRunsProvider);
  if (!state.ready || state.failure != null) {
    throw UpstreamRunsController.storageFailure;
  }
  if (state.pendingOn(connectionId, node)) {
    throw const ConnectionFailure(
      ConnectionProblem.response,
      'Check the earlier script attempt on this node before starting another installation or creating a guest.',
    );
  }
}
