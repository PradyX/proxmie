import 'package:proxmie/features/storage/application/backup_controller.dart';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import '../domain/backup_destination.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../domain/guest_snapshot.dart';
import 'dart:async';
import 'dart:math';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import '../data/guest_change_store.dart';
import '../data/guest_management_transport.dart';
import '../domain/guest_configuration.dart';
import '../domain/guest_change.dart';

final guestChangeStoreProvider = Provider<GuestChangeStore>(
  (ref) => SecureGuestChangeStore(),
);
final guestManagementProvider =
    NotifierProvider<GuestManagementController, GuestManagementState>(
      GuestManagementController.new,
    );

class GuestManagementState {
  const GuestManagementState({
    this.entries = const [],
    this.ready = false,
    this.busy = false,
    this.failure,
  });
  final List<GuestChange> entries;
  final bool ready, busy;
  final ConnectionFailure? failure;
}

class GuestManagementController extends Notifier<GuestManagementState> {
  bool _alive = true, _visible = false, _checking = false;
  int _generation = 0;
  Timer? _timer;
  final _cancellations = <CancelToken>{};
  Future<void> _writes = Future.value();
  PreparedGuestChange? _prepared;
  @override
  GuestManagementState build() {
    ref.listen(liveConnectionProvider, (_, _) => _invalidate());
    ref.listen(
      companionProvider.select((s) => s.activeProfile),
      (_, _) => _invalidate(),
    );
    ref.onDispose(() {
      _alive = false;
      _invalidate();
    });
    unawaited(Future.microtask(restore));
    return const GuestManagementState();
  }

  void _invalidate() {
    _generation++;
    _prepared = null;
    _timer?.cancel();
    for (final c in _cancellations) {
      c.cancel();
    }
    _cancellations.clear();
    if (_alive) _schedule();
  }

  void setVisible(bool value) {
    _visible = value;
    if (!value) {
      _invalidate();
    } else {
      _schedule();
    }
  }

  void _set({
    List<GuestChange>? entries,
    bool? ready,
    bool? busy,
    ConnectionFailure? failure,
  }) {
    if (_alive) {
      state = GuestManagementState(
        entries: entries ?? state.entries,
        ready: ready ?? state.ready,
        busy: busy ?? state.busy,
        failure: failure,
      );
    }
  }

  Future<void> restore() async {
    if (state.busy || _checking) return;
    try {
      final entries = await ref.read(guestChangeStoreProvider).load();
      _set(entries: entries, ready: true);
      _schedule();
    } catch (_) {
      _set(ready: false, failure: SecureGuestChangeStore.failure);
    }
  }

  Future<bool> _save() async {
    final entries = state.entries.toList();
    final store = ref.read(guestChangeStoreProvider);
    final result = _writes.then((_) => store.save(entries));
    _writes = result.then<void>((_) {}, onError: (Object _) {});
    try {
      await result;
      return true;
    } catch (_) {
      _set(ready: false, failure: SecureGuestChangeStore.failure);
      return false;
    }
  }

  void _replace(GuestChange e) {
    _set(
      entries: List.unmodifiable(
        state.entries.map((v) => v.id == e.id ? e : v),
      ),
    );
  }

  ConnectionVerification _verification(GuestTarget target) {
    final live = ref.read(liveConnectionProvider);
    final profile = ref.read(companionProvider).activeProfile;
    if (!_alive ||
        !_visible ||
        !target.valid ||
        !live.connected ||
        live.saved?.id != target.connectionId ||
        profile?.id != target.connectionId) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Reconnect the selected server before changing a guest.',
      );
    }
    return live.verification!;
  }

  Future<T> _request<T>(
    GuestTarget target,
    Future<T> Function(
      GuestManagementTransport,
      ServerAddress,
      RequestAuthentication,
      CertificateDetails,
      CancelToken,
    )
    work,
  ) async {
    final verification = _verification(target);
    final generation = _generation;
    final transport = ref.read(proxmoxClientProvider).transport;
    if (transport is! GuestManagementTransport) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'Guest editing is unavailable on this platform.',
      );
    }
    final auth = await ref
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(verification);
    if (generation != _generation) throw managementInvalid;
    final cancellation = CancelToken();
    _cancellations.add(cancellation);
    try {
      final result = await work(
        transport as GuestManagementTransport,
        ServerAddress.parse(verification.activeUrl),
        auth,
        verification.certificate,
        cancellation,
      );
      if (generation != _generation ||
          !identical(verification, _verification(target))) {
        throw managementInvalid;
      }
      return result;
    } finally {
      _cancellations.remove(cancellation);
    }
  }

  Future<GuestConfiguration> read(GuestTarget target) async =>
      GuestConfiguration.parse(
        target,
        await _request(
          target,
          (t, a, s, c, x) => t.configuration(a, s, c, x, target),
        ),
      );
  Future<BackupDestination> destination(
    GuestTarget target,
    String storage,
  ) async => BackupDestination.parse(
    storage,
    await _request(
      target,
      (t, a, s, c, x) => t.backupDestination(a, s, c, x, target, storage),
    ),
  );
  Future<void> _validateBackup(
    GuestTarget target,
    Map<String, Object?> body,
  ) async {
    final storage = body['storage'];
    if (storage is! String ||
        !StorageTarget.validSegment(storage) ||
        body['vmid'] != '${target.id}' ||
        body['remove'] != 0 ||
        body.keys.any(
          (k) => !{
            'vmid',
            'storage',
            'mode',
            'compress',
            'remove',
            'digest',
          }.contains(k),
        ) ||
        !{'snapshot', 'suspend', 'stop'}.contains(body['mode']) ||
        !{'zstd', 'gzip', 'lzo', '0'}.contains(body['compress'])) {
      throw managementInvalid;
    }
    if (!(await destination(target, storage)).permitted) {
      throw const ConnectionFailure(
        ConnectionProblem.permission,
        'Choose an active backup storage with available space and Datastore.AllocateSpace permission.',
      );
    }
  }

  Future<GuestSnapshots> snapshots(GuestTarget target) async =>
      GuestSnapshots.parse(
        await _request(
          target,
          (t, a, s, c, x) => t.guestSnapshots(a, s, c, x, target),
        ),
      );
  Future<void> _validateSnapshot(
    GuestTarget target,
    GuestChangeKind kind,
    Map<String, Object?> body,
  ) async {
    final name = body['snapname'];
    if (name is! String ||
        !validSnapshotName(name) ||
        body.keys.any(
          (k) => !{
            'snapname',
            'description',
            'vmstate',
            'start',
            'digest',
          }.contains(k),
        ) ||
        (body['description'] != null &&
            (body['description'] is! String ||
                (body['description'] as String).length > 4096)) ||
        (body['vmstate'] != null &&
            (target.apiKind != 'qemu' || body['vmstate'] != 0)) ||
        (body['start'] != null && body['start'] != 0)) {
      throw managementInvalid;
    }
    final data = await snapshots(target);
    final existing = data.entries.where((e) => e.name == name);
    if (kind == GuestChangeKind.snapshot &&
        (!data.canCreate || existing.isNotEmpty)) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'Snapshot creation is unavailable for this storage, or that snapshot name already exists.',
      );
    }
    if (kind == GuestChangeKind.rollback &&
        (existing.length != 1 || !existing.single.ready)) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'The selected snapshot is missing or incomplete. Refresh the snapshot list.',
      );
    }
  }

  void _guard(GuestTarget target) {
    final power = ref.read(operationsProvider);
    final creation = ref.read(provisioningProvider);
    if ((ref.exists(guestReuseProvider) &&
            (!ref.read(guestReuseProvider).ready ||
                ref.read(guestReuseProvider).busy ||
                ref
                    .read(guestReuseProvider)
                    .data
                    .records
                    .any(
                      (r) =>
                          r.request.source.connectionId ==
                              target.connectionId &&
                          r.blocks,
                    ))) ||
        !state.ready ||
        state.busy ||
        state.entries.any(
          (e) => e.target.connectionId == target.connectionId && e.blocks,
        ) ||
        !power.ready ||
        power.busy ||
        power.entries.any(
          (e) => e.target.connectionId == target.connectionId && e.blocksTarget,
        ) ||
        !creation.ready ||
        creation.records.any(
          (e) =>
              e.connectionId == target.connectionId &&
              e.node == target.node &&
              e.vmid == target.id &&
              e.blocks,
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Finish or review the existing operation in Activity first.',
      );
    }
  }

  Future<PreparedGuestChange> prepare(
    GuestTarget target,
    GuestChangeKind kind,
    Map<String, Object?> desired,
  ) async {
    if (!ref.read(operationsProvider).ready) {
      await ref.read(operationsProvider.notifier).restore();
    }
    if (!ref.read(provisioningProvider).ready) {
      await ref.read(provisioningProvider.notifier).restore();
    }
    _guard(target);
    _set(busy: true);
    try {
      final installations = await ref.read(installationStoreProvider).load();
      if (installations.any(
        (e) =>
            e.connectionId == target.connectionId &&
            e.settings.node == target.node &&
            e.settings.vmid == target.id &&
            e.blocks,
      )) {
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'Review the active installation first.',
        );
      }
      final config = await read(target);
      final body = kind == GuestChangeKind.edit
          ? config.edits(desired)
          : Map<String, Object?>.from(desired);
      if (body.isEmpty) {
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'No changed values to save.',
        );
      }
      if (kind == GuestChangeKind.grow) {
        final disk = body['disk'];
        final size = body['size'];
        final old = config.disks[disk];
        if (body.length != 2 ||
            disk is! String ||
            size is! String ||
            !RegExp(r'^\d{1,5}G$').hasMatch(size) ||
            old == null ||
            int.parse(size.substring(0, size.length - 1)) * 1073741824 <= old ||
            int.parse(size.substring(0, size.length - 1)) > 16384) {
          throw const ConnectionFailure(
            ConnectionProblem.unsupported,
            'Choose a supported disk and a larger total size in GiB. Disk shrinking is unavailable.',
          );
        }
      }
      if (kind == GuestChangeKind.snapshot ||
          kind == GuestChangeKind.rollback) {
        await _validateSnapshot(target, kind, body);
      }
      if (kind == GuestChangeKind.backup) {
        await _validateBackup(target, body);
      }
      body['digest'] = config.digest;
      config.authorize(kind, body);
      return _prepared = PreparedGuestChange(
        config,
        kind,
        body,
        _verification(target),
      );
    } finally {
      _set(busy: false);
    }
  }

  Future<void> submit(PreparedGuestChange ticket) async {
    final target = ticket.configuration.target;
    _guard(target);
    if (!identical(_prepared, ticket) ||
        DateTime.now().difference(ticket.createdAt) >
            const Duration(seconds: 60) ||
        !identical(_verification(target), ticket.verification)) {
      throw managementInvalid;
    }
    _prepared = null;
    _set(busy: true);
    GuestChange? record;
    bool sent = false;
    try {
      final installations = await ref.read(installationStoreProvider).load();
      if (installations.any(
        (e) =>
            e.connectionId == target.connectionId &&
            e.settings.node == target.node &&
            e.settings.vmid == target.id &&
            e.blocks,
      )) {
        throw managementInvalid;
      }
      final fresh = await read(target);
      fresh.authorize(ticket.kind, ticket.body);
      if (ticket.kind == GuestChangeKind.backup) {
        await _validateBackup(target, ticket.body);
      }
      if (ticket.kind == GuestChangeKind.snapshot ||
          ticket.kind == GuestChangeKind.rollback) {
        await _validateSnapshot(target, ticket.kind, ticket.body);
      }
      if (fresh.digest != ticket.configuration.digest) throw managementInvalid;
      final random = Random.secure();
      final id =
          'change-${List.generate(16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0')).join()}';
      record = GuestChange(
        id: id,
        target: target,
        name: fresh.name,
        kind: ticket.kind,
        phase: OperationPhase.uncertain,
        submittedAt: DateTime.now(),
        fingerprint: ticket.verification.certificate.fingerprint,
        route: ticket.verification.activeUrl,
        expected: Map.unmodifiable({...ticket.body}..remove('digest')),
      );
      final entries = state.entries.toList();
      if (entries.length >= 50) {
        final removable = entries.indexWhere((e) => !e.blocks);
        if (removable < 0) throw managementInvalid;
        entries.removeAt(removable);
      }
      _set(entries: List.unmodifiable([record, ...entries]));
      if (!await _save()) return;
      if (!identical(_verification(target), ticket.verification)) {
        throw managementInvalid;
      }
      sent = true;
      final response = await _request(
        target,
        (t, a, s, c, x) =>
            t.changeGuest(a, s, c, x, target, ticket.kind, ticket.body),
      );
      String? task;
      if (response != null) {
        task = record.validateTask(response);
      } else if (ticket.kind != GuestChangeKind.edit) {
        throw managementInvalid;
      }
      record = record.copy(phase: OperationPhase.accepted, taskId: task);
      _replace(record);
      await _save();
    } catch (error) {
      if (record != null) {
        final rejected =
            error is ConnectionFailure &&
            {
              ConnectionProblem.permission,
              ConnectionProblem.authentication,
            }.contains(error.problem);
        _replace(
          record.copy(
            phase: !sent || rejected
                ? OperationPhase.rejected
                : OperationPhase.uncertain,
            message:
                'Check Activity and Proxmox before another attempt. This request will not be resent.',
          ),
        );
        await _save();
      } else if (error is ConnectionFailure) {
        _set(failure: error);
      } else {
        _set(failure: managementInvalid);
      }
    } finally {
      _set(busy: false, failure: state.failure);
      _schedule();
    }
  }

  void _schedule() {
    _timer?.cancel();
    if (!_alive || !_visible || !state.ready || state.busy || _checking) return;
    final id = ref.read(companionProvider).activeProfile?.id;
    final pending = state.entries.where(
      (e) =>
          e.target.connectionId == id &&
          {OperationPhase.accepted, OperationPhase.running}.contains(e.phase),
    );
    if (pending.isNotEmpty) {
      _timer = Timer(const Duration(seconds: 3), () => check(pending.first.id));
    }
  }

  Future<void> check(String id) async {
    if (_checking || state.busy || !state.ready) return;
    final matches = state.entries.where((e) => e.id == id);
    if (matches.length != 1) return;
    final record = matches.single;
    if (!record.blocks) return;
    final verification = _verification(record.target);
    if (verification.certificate.fingerprint != record.fingerprint ||
        verification.activeUrl != record.route) {
      throw managementInvalid;
    }
    _checking = true;
    try {
      if (record.taskId != null) {
        final auth = await ref
            .read(liveConnectionProvider.notifier)
            .authenticationForRequest(verification);
        final generation = _generation;
        final cancellation = CancelToken();
        _cancellations.add(cancellation);
        Object? data;
        try {
          data = await ref
              .read(proxmoxClientProvider)
              .transport
              .nodeTaskStatus(
                ServerAddress.parse(record.route),
                auth,
                verification.certificate,
                cancellation,
                node: record.target.node,
                taskId: record.taskId!,
              );
        } finally {
          _cancellations.remove(cancellation);
        }
        if (generation != _generation) return;
        if (data is! Map ||
            data['upid'] != record.taskId ||
            data['node'] != record.target.node ||
            data['id'].toString() != '${record.target.id}' ||
            data['type'] != record.taskType) {
          throw managementInvalid;
        }
        if (data['status'] == 'running' && data['exitstatus'] == null) {
          _replace(record.copy(phase: OperationPhase.running));
          await _save();
          return;
        }
        if (data['status'] != 'stopped' || data['exitstatus'] is! String) {
          throw managementInvalid;
        }
        if (data['exitstatus'] != 'OK') {
          _replace(
            record.copy(
              phase: OperationPhase.failed,
              message: 'The server task failed. Inspect Proxmox for details.',
            ),
          );
          await _save();
          return;
        }
      }
      final config = await read(record.target);
      final verified = switch (record.kind) {
        GuestChangeKind.backup => record.taskId != null,
        GuestChangeKind.edit => config.matches(record.expected),
        GuestChangeKind.grow =>
          (config.disks[record.expected['disk']] ?? 0) >=
              int.parse(
                    (record.expected['size'] as String).replaceAll('G', ''),
                  ) *
                  1073741824,
        GuestChangeKind.snapshot =>
          record.taskId != null &&
              (await snapshots(record.target)).entries.any(
                (e) => e.name == record.expected['snapname'] && e.ready,
              ),
        GuestChangeKind.rollback =>
          record.taskId != null && config.status['status'] == 'stopped',
      };
      final pending = record.expected.keys
          .where((k) => config.pending.containsKey(k))
          .toList();
      _replace(
        record.copy(
          phase: verified ? OperationPhase.succeeded : OperationPhase.uncertain,
          message: verified
              ? (pending.isEmpty
                    ? record.kind == GuestChangeKind.backup
                          ? 'Backup task succeeded. The archive has not been restore-tested.'
                          : record.kind == GuestChangeKind.rollback
                          ? 'Rollback task succeeded; guest is stopped. Start it when you are ready.'
                          : 'Server configuration verified. Changes are applied.'
                    : 'Server configuration verified. Pending until restart: ${pending.join(', ')}.')
              : 'The expected configuration was not confirmed. Review Proxmox; this action will not be repeated.',
        ),
      );
      await _save();
      if (verified && record.kind == GuestChangeKind.backup) {
        final storage = StorageTarget(
          record.target.connectionId,
          record.target.node,
          record.expected['storage'] as String,
        );
        if (ref.exists(backupProvider(storage))) {
          unawaited(ref.read(backupProvider(storage).notifier).refresh());
        }
        if (ref.exists(backupActivityProvider(storage))) {
          unawaited(
            ref.read(backupActivityProvider(storage).notifier).refresh(),
          );
        }
      }
      unawaited(ref.read(liveInventoryProvider.notifier).refresh());
    } catch (_) {
      _replace(
        record.copy(
          phase: OperationPhase.uncertain,
          message:
              'The outcome could not be confirmed. Reconnect and check again; the action will not be resent.',
        ),
      );
      await _save();
    } finally {
      _checking = false;
      _schedule();
    }
  }

  Future<void> resolve(String id) async {
    if (state.busy || _checking || !state.ready) return;
    final entries = state.entries.where(
      (e) =>
          e.id == id &&
          e.phase == OperationPhase.uncertain &&
          e.target.connectionId ==
              ref.read(companionProvider).activeProfile?.id,
    );
    if (entries.length != 1) return;
    _replace(
      entries.single.copy(
        phase: OperationPhase.resolved,
        message: 'Reviewed in Proxmox by you; success was not verified.',
      ),
    );
    await _save();
  }

  Future<bool> forgetConnection(String id) async {
    _invalidate();
    if (!state.ready) await restore();
    if (!state.ready || state.busy) return false;
    _set(
      entries: state.entries.where((e) => e.target.connectionId != id).toList(),
    );
    return _save();
  }
}
