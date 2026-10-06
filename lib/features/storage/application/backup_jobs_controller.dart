import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import '../data/backup_job_parser.dart';
import '../domain/backup_job.dart';

final backupJobsProvider =
    StateNotifierProvider.autoDispose<BackupJobsController, BackupJobsState>(
      (ref) {
        final controller = BackupJobsController(ref);
        ref.listen(liveConnectionProvider, (_, _) => controller.sync());
        ref.listen(
          companionProvider.select((s) => s.activeProfile),
          (_, _) => controller.sync(),
        );
        unawaited(Future.microtask(controller.sync));
        return controller;
      },
    );

class BackupJobsState {
  const BackupJobsState({
    this.jobs = const [],
    this.loading = false,
    this.checkedAt,
    this.failure,
    this.blockedReason,
  });
  final List<BackupJob> jobs;
  final bool loading;
  final DateTime? checkedAt;
  final ConnectionFailure? failure;
  final String? blockedReason;
  bool get ready => blockedReason == null && checkedAt != null;
}

/// Sys.Audit at `/` is what upstream checks for job reads. Missing visibility
/// means coverage is unknown, never "no scheduled backup".
class BackupJobsController extends StateNotifier<BackupJobsState> {
  BackupJobsController(this.ref) : super(const BackupJobsState());
  final Ref ref;
  bool _alive = true, _running = false, _queued = false;
  int _generation = 0;
  CancelToken? _cancellation;
  ConnectionVerification? _verification;

  @override
  void dispose() {
    _alive = false;
    _generation++;
    _cancellation?.cancel();
    super.dispose();
  }

  void sync() {
    if (!_alive) return;
    final profile = ref.read(companionProvider).activeProfile;
    final live = ref.read(liveConnectionProvider);
    String? reason;
    if (profile == null || live.saved?.id != profile.id) {
      reason = 'Select the server that owns these backup jobs.';
    } else if (!live.connected || live.verification == null) {
      reason = 'Reconnect this server to read its backup jobs.';
    }
    final verification = live.verification;
    if (!identical(_verification, verification) ||
        reason != state.blockedReason) {
      _verification = verification;
      state = BackupJobsState(
        jobs: state.jobs,
        checkedAt: state.checkedAt,
        blockedReason: reason,
        failure: reason == null ? state.failure : null,
      );
      if (reason == null) {
        _generation++;
        _requestSoon();
      } else {
        _generation++;
        _cancellation?.cancel();
      }
    }
  }

  void _requestSoon() {
    if (_running) {
      _queued = true;
      return;
    }
    unawaited(Future.microtask(refresh));
  }

  bool _current(int generation, ConnectionVerification verification) =>
      _alive &&
      generation == _generation &&
      state.blockedReason == null &&
      ref.read(liveConnectionProvider).connected &&
      identical(ref.read(liveConnectionProvider).verification, verification);

  Future<void> refresh() async {
    if (!_alive || _running) return;
    // A caller can ask for a refresh before the first sync has run.
    if (_verification == null) {
      sync();
      if (_verification == null) return;
    }
    if (state.blockedReason != null) return;
    final verification = _verification!;
    final generation = _generation;
    if (!_current(generation, verification)) return;
    _running = true;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = BackupJobsState(
      jobs: state.jobs,
      checkedAt: state.checkedAt,
      loading: true,
      blockedReason: state.blockedReason,
    );
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!_current(generation, verification)) return;
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .clusterBackupJobs(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            cancellation,
          );
      if (!_current(generation, verification)) return;
      state = BackupJobsState(
        jobs: BackupJobParser.jobs(data),
        checkedAt: ref.read(inventoryClockProvider)(),
      );
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t read the backup jobs. Refresh to try again.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      state = BackupJobsState(
        jobs: state.jobs,
        checkedAt: state.checkedAt,
        failure: failure,
      );
      if ({
        ConnectionProblem.unreachable,
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
      }.contains(failure.problem)) {
        ref
            .read(liveConnectionProvider.notifier)
            .reportReadFailure(verification, failure);
      }
    } finally {
      _running = false;
      if (_alive && _queued && state.blockedReason == null) {
        _queued = false;
        _requestSoon();
      }
    }
  }
}

/// One existing job, its reviewed draft and the authoritative readback. Save
/// is a changed-fields-only PUT of an existing job: no add, remove, run-now,
/// restore or prune is reachable from here.
final backupJobEditorProvider = StateNotifierProvider.autoDispose
    .family<BackupJobEditor, BackupJobEditorState, String>(
      (ref, id) => BackupJobEditor(ref, id),
    );

class BackupJobEditorState {
  const BackupJobEditorState({
    this.job,
    this.draft,
    this.loading = false,
    this.saving = false,
    this.failure,
    this.message,
    this.blockedReason,
    this.changed = const [],
    this.readBack = false,
  });
  final BackupJob? job;
  final BackupJobDraft? draft;
  final bool loading, saving, readBack;
  final ConnectionFailure? failure;
  final String? message;
  final String? blockedReason;
  final List<String> changed;
  bool get canSave =>
      blockedReason == null &&
      job != null &&
      draft != null &&
      changed.isNotEmpty &&
      !saving;
}

class BackupJobDraft {
  BackupJobDraft.from(BackupJob job)
    : enabled = job.enabled,
      schedule = job.schedule,
      node = job.node ?? '',
      storage = job.storage,
      selection = job.selection,
      vmids = {...job.vmids},
      excludes = {...job.excludes},
      pool = job.pool,
      mode = job.mode,
      compression = job.compression,
      retention = job.retention,
      repeatMissed = job.repeatMissed;
  bool enabled;
  String schedule, node, storage;
  JobSelection selection;
  Set<int> vmids, excludes;
  String? pool;
  String? mode, compression;
  JobRetention retention;
  bool? repeatMissed;
}

class BackupJobEditor extends StateNotifier<BackupJobEditorState> {
  BackupJobEditor(this.ref, this.id) : super(const BackupJobEditorState());
  final Ref ref;
  final String id;
  bool _alive = true, _running = false;
  int _generation = 0;
  CancelToken? _cancellation;
  Object? _lease;
  bool _armed = false;

  @override
  void dispose() {
    _alive = false;
    _generation++;
    _cancellation?.cancel();
    super.dispose();
  }

  /// A write is reachable only while its own screen is visible.
  void setVisible(Object lease, bool visible) {
    if (!_alive) return;
    if (visible) {
      _lease = lease;
      if (_armed) return;
      _armed = true;
      _generation++;
      unawaited(Future.microtask(load));
    } else if (identical(_lease, lease)) {
      _armed = false;
      _lease = null;
      _generation++;
      _cancellation?.cancel();
      state = BackupJobEditorState(
        job: state.job,
        blockedReason: 'Open this job again to edit it.',
      );
    }
  }

  ConnectionVerification _verification() {
    final profile = ref.read(companionProvider).activeProfile;
    final live = ref.read(liveConnectionProvider);
    if (!_armed ||
        profile == null ||
        live.saved?.id != profile.id ||
        !live.connected ||
        live.verification == null) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Reconnect this server and open this job again.',
      );
    }
    return live.verification!;
  }

  Future<void> load() async {
    if (!_alive || _running || !_armed) return;
    late final ConnectionVerification verification;
    try {
      verification = _verification();
    } on ConnectionFailure {
      return;
    }
    _running = true;
    final generation = ++_generation;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = BackupJobEditorState(job: state.job, loading: true);
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!_current(generation, verification)) return;
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .clusterBackupJob(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            cancellation,
            id: id,
          );
      if (!_current(generation, verification)) return;
      final job = BackupJobParser.parse(data, id: id, fallbackSchedule: null);
      state = BackupJobEditorState(job: job, draft: BackupJobDraft.from(job));
    } catch (error) {
      if (!_current(generation, verification)) return;
      state = BackupJobEditorState(
        job: state.job,
        failure: _safe(error),
      );
    } finally {
      _running = false;
    }
  }

  bool _current(int generation, ConnectionVerification verification) =>
      _alive && _armed && generation == _generation;

  ConnectionFailure _safe(Object error) => error is ConnectionFailure
      ? error
      : const ConnectionFailure(
          ConnectionProblem.response,
          'The backup job could not be read. Refresh this screen and try again.',
        );

  /// The exact fields a save would send, derived only from real differences.
  Map<String, Object?> changedFields() {
    final job = state.job, draft = state.draft;
    if (job == null || draft == null) return const {};
    final body = <String, Object?>{};
    final deletions = <String>[];
    if (draft.enabled != job.enabled) body['enabled'] = draft.enabled ? 1 : 0;
    if (draft.schedule.trim() != job.schedule) {
      body['schedule'] = draft.schedule.trim();
    }
    if (draft.node.trim() != (job.node ?? '')) {
      body['node'] = draft.node.trim();
    }
    if (draft.storage != job.storage) body['storage'] = draft.storage;
    if (draft.mode != job.mode && draft.mode != null) body['mode'] = draft.mode;
    if (draft.compression != job.compression && draft.compression != null) {
      body['compress'] = draft.compression;
    }
    if (draft.repeatMissed != null &&
        draft.repeatMissed != job.repeatMissed &&
        job.repeatMissed != null) {
      body['repeat-missed'] = draft.repeatMissed! ? 1 : 0;
    }
    if (job.selection == JobSelection.pool) {
      // Changing a pool-selected job needs VM.Backup on that pool and stays
      // out of this increment; every other field above is still editable.
    } else if (draft.selection != job.selection) {
      if (draft.selection == JobSelection.all) {
        body['all'] = 1;
        if (job.vmids.isNotEmpty) deletions.add('vmid');
      } else {
        body['all'] = 0;
        final ids = draft.vmids.toList()..sort();
        if (ids.isNotEmpty) body['vmid'] = ids.join(',');
      }
    } else if (draft.selection == JobSelection.explicit) {
      final ids = draft.vmids.toList()..sort();
      if (!_sameIds(ids, job.vmids)) body['vmid'] = ids.join(',');
      final excludes = draft.excludes.toList()..sort();
      if (!_sameIds(excludes, job.excludes)) {
        body['exclude'] = excludes.join(',');
      }
    }
    if (!job.retentionUnsupported &&
        draft.retention != job.retention &&
        draft.retention.set) {
      body['prune-backups'] = draft.retention.encode();
    }
    if (deletions.isNotEmpty) body['delete'] = deletions.join(',');
    return body;
  }

  bool _sameIds(List<int> a, List<int> b) {
    final left = [...a]..sort();
    final right = [...b]..sort();
    if (left.length != right.length) return false;
    for (var i = 0; i < left.length; i++) {
      if (left[i] != right[i]) return false;
    }
    return true;
  }

  void update(void Function(BackupJobDraft draft) change) {
    final draft = state.draft;
    if (!_alive || draft == null) return;
    change(draft);
    state = BackupJobEditorState(
      job: state.job,
      draft: draft,
      changed: changedFields().keys.toList(),
      message: state.message,
    );
  }

  /// One reviewed PUT of an existing job, then an authoritative exact readback.
  Future<void> save() async {
    final job = state.job, draft = state.draft;
    if (!_alive || job == null || draft == null || state.saving) return;
    final body = changedFields();
    if (body.isEmpty) return;
    final verification = _verification();
    _running = true;
    final generation = ++_generation;
    state = BackupJobEditorState(
      job: job,
      draft: draft,
      saving: true,
      changed: body.keys.toList(),
    );
    final cancellation = CancelToken();
    _cancellation = cancellation;
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!_current(generation, verification)) return;
      await ref
          .read(proxmoxClientProvider)
          .transport
          .updateClusterBackupJob(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            cancellation,
            id: id,
            body: body,
          );
      if (!_current(generation, verification)) return;
      // Configuration success is not a backup task. Confirm with an exact read.
      final confirmed = await ref
          .read(proxmoxClientProvider)
          .transport
          .clusterBackupJob(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            CancelToken(),
            id: id,
          );
      if (!_current(generation, verification)) return;
      final readBack = BackupJobParser.parse(
        confirmed,
        id: id,
        fallbackSchedule: null,
      );
      final mismatch = _mismatch(body, readBack);
      state = BackupJobEditorState(
        job: readBack,
        draft: BackupJobDraft.from(readBack),
        readBack: mismatch == null,
        message: mismatch == null
            ? 'Saved and read back from the server. This confirms the configuration, not that a backup has run.'
            : 'The server accepted the save, but the readback does not match: $mismatch. Check this job in Proxmox; Proxmie will not resend it.',
      );
      unawaited(ref.read(backupJobsProvider.notifier).refresh());
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = _safe(error);
      state = BackupJobEditorState(
        job: state.job,
        draft: state.draft,
        failure: failure,
        message:
            'This save could not be confirmed. The job may already have changed on the server. Proxmie will not resend it: reopen the job and compare before saving again.',
      );
      if ({
        ConnectionProblem.unreachable,
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
      }.contains(failure.problem)) {
        ref
            .read(liveConnectionProvider.notifier)
            .reportReadFailure(verification, failure);
      }
    } finally {
      _running = false;
    }
  }

  /// Returns a human description of the first field that did not read back.
  String? _mismatch(Map<String, Object?> body, BackupJob after) {
    String describe(Object? value) => '${value ?? 'unset'}';
    for (final entry in body.entries) {
      switch (entry.key) {
        case 'enabled':
          final expected = (entry.value as int) == 1;
          if (after.enabled != expected) {
            return 'enabled is ${after.enabled}';
          }
        case 'schedule':
          if (after.schedule != entry.value) {
            return 'schedule is ${after.schedule}';
          }
        case 'node':
          if ((after.node ?? '') != entry.value) {
            return 'node is ${_orAll(after.node)}';
          }
        case 'storage':
          if (after.storage != entry.value) {
            return 'storage is ${after.storage}';
          }
        case 'all':
          final expectedForAll = (entry.value as int) == 1;
          if (expectedForAll && after.selection != JobSelection.all) {
            return 'guest selection is ${after.selection.name}';
          }
        case 'vmid':
          final expectedIds = '${entry.value}'
              .split(',')
              .map(int.parse)
              .toList()
            ..sort();
          final actual = [...after.vmids]..sort();
          if (expectedIds.join(',') != actual.join(',')) {
            return 'selected guests are ${actual.join(', ')}';
          }
        case 'prune-backups':
          final expected = BackupJobParser.retention(entry.value).retention;
          if (after.retention != expected) {
            return 'retention is ${after.retention.label}';
          }
        case 'mode':
          if (after.mode != entry.value) return 'mode is ${after.mode}';
        case 'compress':
          if (after.compression != entry.value) {
            return 'compression is ${after.compression}';
          }
        case 'repeat-missed':
          final expected = (entry.value as int) == 1;
          if (after.repeatMissed != expected) {
            return 'repeat-missed is ${_orAll(after.repeatMissed)}';
          }
        default:
          return '${describe(entry.key)} could not be confirmed';
      }
    }
    return null;
  }

  String _orAll(Object? value) => value == null ? 'unset' : '$value';
}
