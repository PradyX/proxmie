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
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../data/backup_parser.dart';
import '../data/restore_parser.dart';
import '../data/restore_store.dart';
import '../domain/restore.dart';
import '../domain/storage.dart';

final restoreStoreProvider = Provider<RestoreStore>(
  (ref) => SecureRestoreStore(),
);

final restoreProvider = NotifierProvider<RestoreController, RestoreState>(
  RestoreController.new,
);

class RestoreState {
  const RestoreState({
    this.records = const [],
    this.ready = false,
    this.busy = false,
    this.failure,
  });
  final List<RestoreRecord> records;
  final bool ready, busy;
  final ConnectionFailure? failure;

  /// The journal is shared by every screen, so a restore started on one mount
  /// stays visible on another.
  List<RestoreRecord> forArchive(String node, String volume) =>
      List.unmodifiable(
        records.where((r) => r.node == node && r.volume == volume),
      );
  RestoreRecord? active(String node, String volume) {
    final matching = forArchive(node, volume);
    return matching.isEmpty ? null : matching.first;
  }
}

/// One restore at a time, for the connection that is signed in. A durable
/// reservation is written before the single POST, so a lost response can be
/// reconciled with the server but never replayed.
class RestoreController extends Notifier<RestoreState> {
  static const confirmFor = Duration(seconds: 60);
  static const interval = Duration(seconds: 5);
  static const trackFor = Duration(minutes: 60);
  bool _alive = true, _visible = false, _checking = false, _mutating = false;
  Object? _lease;
  PreparedRestore? _prepared;
  CancelToken? _taskCancel, _postCancel;
  Timer? _timer;
  Future<void> _writes = Future.value();
  final Set<String> _removedConnections = {};

  @override
  RestoreState build() {
    ref.listen(liveConnectionProvider, (_, _) => _sessionChanged());
    ref.listen(
      companionProvider.select((s) => s.activeProfile),
      (_, _) => _sessionChanged(),
    );
    ref.onDispose(() {
      _alive = false;
      _timer?.cancel();
      _taskCancel?.cancel();
      _postCancel?.cancel();
    });
    unawaited(Future.microtask(_load));
    return const RestoreState();
  }

  void _set({
    List<RestoreRecord>? records,
    bool? ready,
    bool? busy,
    ConnectionFailure? failure,
  }) {
    if (_alive) {
      state = RestoreState(
        records: records ?? state.records,
        ready: ready ?? state.ready,
        busy: busy ?? state.busy,
        failure: failure,
      );
    }
  }

  Future<bool> _save({bool reservation = false}) {
    if (!_alive) return Future.value(false);
    final records = state.records
        .map(
          (e) => reservation && e.phase == OperationPhase.submitting
              ? e.copyWith(phase: OperationPhase.uncertain)
              : e,
        )
        .toList();
    final store = ref.read(restoreStoreProvider);
    final result = _writes.then((_) => store.save(records));
    _writes = result.then<void>((_) {}, onError: (Object _) {});
    return result.then(
      (_) => true,
      onError: (Object _) {
        _set(ready: false, failure: SecureRestoreStore.failure);
        return false;
      },
    );
  }

  Future<void> _load() async {
    if (!_alive || _mutating || _checking) return;
    try {
      final records = await ref.read(restoreStoreProvider).load();
      if (!_alive) return;
      _set(
        records: records
            .where((e) => !_removedConnections.contains(e.connectionId))
            .toList(),
        ready: true,
        busy: false,
      );
      _schedule();
    } catch (_) {
      _set(ready: false, failure: SecureRestoreStore.failure);
    }
  }

  void _replace(RestoreRecord record) {
    if (!_alive || _removedConnections.contains(record.connectionId)) return;
    _set(
      records: List.unmodifiable(
        state.records.map((e) => e.id == record.id ? record : e),
      ),
    );
  }

  void _sessionChanged() {
    _prepared = null;
    _taskCancel?.cancel();
    _postCancel?.cancel();
    _timer?.cancel();
    _schedule();
  }

  /// Only the visible screen polls and submits; a backgrounded app leaves the
  /// server's own task alone and asks for its result again when it returns.
  void setVisible(Object lease, bool visible) {
    if (!_alive) return;
    if (visible) {
      _lease = lease;
      if (_visible) return;
      _visible = true;
      _schedule();
    } else if (identical(_lease, lease)) {
      _visible = false;
      _lease = null;
      _timer?.cancel();
      _taskCancel?.cancel();
      _postCancel?.cancel();
      _prepared = null;
    }
  }

  ConnectionVerification _verification() {
    final live = ref.read(liveConnectionProvider);
    final profile = ref.read(companionProvider).activeProfile;
    if (!_visible ||
        profile == null ||
        live.saved?.id != profile.id ||
        !live.connected ||
        live.verification == null) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Select and reconnect this server before restoring a backup.',
      );
    }
    return live.verification!;
  }

  /// Every check a restore must pass before a request can leave the device.
  /// [ownRecord] excludes the reservation this attempt just wrote.
  void _eligible(PreparedRestore ticket, {String? ownRecord}) {
    final verification = _verification();
    final connectionId = ref.read(companionProvider).activeProfile!.id;
    final inventory = ref.read(liveInventoryProvider);
    final snapshot = inventory.snapshot;
    final now = ref.read(inventoryClockProvider)();
    if (!state.ready ||
        (state.busy && ownRecord == null) ||
        state.records.any(
          (r) =>
              r.id != ownRecord &&
              r.connectionId == connectionId &&
              (r.tracking ||
                  r.phase == OperationPhase.submitting ||
                  (r.vmid == ticket.vmid && r.node == ticket.node && r.blocks)),
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Finish or resolve the restore already in progress before another one.',
      );
    }
    if (!inventory.fresh ||
        !inventory.monitoring ||
        snapshot?.connectionId != connectionId ||
        snapshot?.sourceUrl != verification.activeUrl ||
        now.difference(snapshot!.checkedAt) >
            ref.read(inventoryRefreshPolicyProvider).freshFor) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Refresh the storage inventory before restoring a backup.',
      );
    }
    if (!snapshot.nodes.any(
      (n) => n.name == ticket.node && n.status == NodeStatus.online,
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'This node is not confirmed online. Refresh the inventory.',
      );
    }
    if (!snapshot.storages.any(
      (s) => s.target.node == ticket.node && s.target.storage == ticket.storage,
    )) {
      throw ConnectionFailure(
        ConnectionProblem.response,
        'Storage ${ticket.storage} is not visible on ${ticket.node}. Choose another target storage.',
      );
    }
    if (!ticket.overwrite && snapshot.guests.any((g) => g.id == ticket.vmid)) {
      // VM and LXC IDs share one cluster namespace in the visible inventory.
      throw ConnectionFailure(
        ConnectionProblem.response,
        'ID ${ticket.vmid} is already used in this cluster. Choose another ID, or confirm that the existing ${ticket.kind.label} is replaced.',
      );
    }
  }

  /// Re-reads the exact archive on the server immediately before the POST: a
  /// backup that vanished or moved must not be restored from memory.
  Future<void> _revalidate(PreparedRestore ticket) async {
    final verification = ticket.verification;
    if (!identical(_verification(), verification)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review this restore again.',
      );
    }
    final token = await ref
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(verification);
    final cancellation = CancelToken();
    try {
      if (!identical(_verification(), verification)) {
        throw const ConnectionFailure(
          ConnectionProblem.cancelled,
          'The connection changed. Review this restore again.',
        );
      }
      final storage = archiveStorage(ticket.volume);
      if (storage.isEmpty) throw RestoreParser.invalid;
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .backups(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            cancellation,
            node: ticket.node,
            storage: storage,
          );
      final listed = BackupParser().parse(
        data,
        target: StorageTarget(ticket.connectionId, ticket.node, storage),
        sourceUrl: verification.activeUrl,
        checkedAt: ref.read(inventoryClockProvider)(),
      );
      if (!listed.files.any((file) => file.volumeId == ticket.volume)) {
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'This archive is no longer visible on its storage. Refresh the list before restoring it.',
        );
      }
    } on ConnectionFailure catch (error) {
      if ({
        ConnectionProblem.unreachable,
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
      }.contains(error.problem)) {
        ref
            .read(liveConnectionProvider.notifier)
            .reportReadFailure(verification, error);
      }
      rethrow;
    } finally {
      cancellation.cancel();
    }
  }

  /// Reviews one archive against the server's current state. Nothing is sent.
  Future<PreparedRestore> prepare({
    required RestoreKind kind,
    required String node,
    required String volume,
    required String archiveName,
    required int vmid,
    required String storage,
    required bool overwrite,
    required bool start,
    int? archiveGuestId,
  }) async {
    if (_mutating) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Another restore is being submitted.',
      );
    }
    final verification = _verification();
    final volumeStorage = archiveStorage(volume);
    if (volumeStorage.isEmpty) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'This archive’s volume ID names no storage. Refresh the list and try again.',
      );
    }
    final ticket = PreparedRestore(
      connectionId: ref.read(companionProvider).activeProfile!.id,
      serverName: ref.read(liveConnectionProvider).saved!.name,
      node: node,
      kind: kind,
      volume: volume,
      archiveName: archiveName,
      vmid: vmid,
      storage: storage,
      overwrite: overwrite,
      start: start,
      archiveGuestId: archiveGuestId,
      review: List.unmodifiable([
        '$archiveName from $volumeStorage',
        kind.what,
        'The restored ${kind.label} is created as ID $vmid on $node.',
        overwrite
            ? 'An existing ${kind.label} with ID $vmid is replaced (force).'
            : 'No existing ID $vmid is replaced; the server refuses if it is taken.',
        'Its disks are placed on $storage.',
        start
            ? 'The server starts it after the restore finishes.'
            : 'It is left stopped after the restore.',
      ]),
      verification: verification,
      createdAt: ref.read(inventoryClockProvider)(),
    );
    _eligible(ticket);
    _prepared = ticket;
    return ticket;
  }

  /// The single POST for one reviewed restore, after a durable reservation.
  Future<void> submit(PreparedRestore ticket) async {
    if (_mutating ||
        !identical(ticket, _prepared) ||
        ref.read(inventoryClockProvider)().difference(ticket.createdAt) >
            confirmFor) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'This confirmation expired. Review the restore again.',
      );
    }
    _eligible(ticket);
    _mutating = true;
    _prepared = null;
    RestoreRecord? record;
    var posted = false;
    try {
      await _revalidate(ticket);
      _eligible(ticket);
      final random = Random.secure();
      record = RestoreRecord(
        id: 'restore-${List.generate(16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0')).join()}',
        connectionId: ticket.connectionId,
        serverName: ticket.serverName,
        node: ticket.node,
        kind: ticket.kind,
        volume: ticket.volume,
        vmid: ticket.vmid,
        storage: ticket.storage,
        overwrite: ticket.overwrite,
        phase: OperationPhase.submitting,
        submittedAt: ref.read(inventoryClockProvider)(),
        fingerprint: ticket.verification.certificate.fingerprint,
        routes: List.unmodifiable([
          ticket.verification.activeUrl,
          if (ref.read(liveConnectionProvider).saved!.backupVerified)
            ref.read(liveConnectionProvider).saved!.localBackup!.url,
        ]),
      );
      final history = state.records.toList();
      if (history.length >= 50) {
        final removable = history.lastIndexWhere((r) => !r.blocks);
        if (removable < 0) {
          throw const ConnectionFailure(
            ConnectionProblem.response,
            'Resolve the existing restore records before adding another.',
          );
        }
        history.removeAt(removable);
      }
      _set(records: List.unmodifiable([record, ...history]), busy: true);
      if (!await _save(reservation: true)) return;
      if (!identical(_verification(), ticket.verification)) {
        _replace(
          record.copyWith(
            phase: OperationPhase.rejected,
            message: 'The connection changed before submission.',
          ),
        );
        await _save();
        return;
      }
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(ticket.verification);
      _eligible(ticket, ownRecord: record.id);
      _postCancel = CancelToken();
      posted = true;
      final raw = await ref
          .read(proxmoxClientProvider)
          .transport
          .createGuest(
            ServerAddress.parse(ticket.verification.activeUrl),
            token,
            ticket.verification.certificate,
            _postCancel!,
            kind: ticket.kind.guestKind,
            node: ticket.node,
            body: ticket.body,
          );
      final task = RestoreParser.taskId(
        raw,
        node: ticket.node,
        kind: ticket.kind,
        vmid: ticket.vmid,
      );
      _replace(
        record.copyWith(
          phase: OperationPhase.accepted,
          taskId: task,
          message:
              'The server accepted the restore. The guest is not verified until its task reports stopped/OK.',
        ),
      );
      await _save();
      _schedule();
    } catch (error) {
      if (record == null) rethrow;
      final denied =
          error is ConnectionFailure &&
          {
            ConnectionProblem.permission,
            ConnectionProblem.authentication,
          }.contains(error.problem);
      _replace(
        record.copyWith(
          phase: !posted || denied
              ? OperationPhase.rejected
              : OperationPhase.uncertain,
          message: !posted
              ? 'The restore was not submitted. Review the connection and try again.'
              : denied
              ? 'The server rejected this restore. Review the sign-in’s permissions; Proxmie never changes ACLs.'
              : 'The request may have reached the server. Proxmie will not resend it. Check the node’s tasks in Proxmox before trying again.',
        ),
      );
      await _save();
      if (_alive &&
          error is ConnectionFailure &&
          {
            ConnectionProblem.unreachable,
            ConnectionProblem.authentication,
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
          }.contains(error.problem)) {
        ref
            .read(liveConnectionProvider.notifier)
            .reportReadFailure(ticket.verification, error);
      }
    } finally {
      _mutating = false;
      _postCancel = null;
      if (_alive) _set(busy: false, failure: state.failure);
    }
  }

  bool _canCheck(RestoreRecord record) {
    try {
      final verification = _verification();
      return state.ready &&
          record.taskId != null &&
          verification.certificate.fingerprint == record.fingerprint &&
          record.routes.contains(verification.activeUrl) &&
          ref.read(companionProvider).activeProfile?.id == record.connectionId;
    } catch (_) {
      return false;
    }
  }

  void _schedule() {
    _timer?.cancel();
    if (!_alive || !_visible || !state.ready) return;
    final pending = state.records
        .where((r) => r.tracking && _canCheck(r))
        .toList();
    if (pending.isEmpty) return;
    _timer = Timer(interval, () => check(pending.first.id));
  }

  Future<void> check(String id) async {
    final matches = state.records.where((r) => r.id == id).toList();
    if (_checking || matches.isEmpty || !_canCheck(matches.single)) return;
    final record = matches.single;
    if (!record.blocks) return;
    _checking = true;
    final verification = _verification();
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!identical(_verification(), verification)) return;
      _taskCancel = CancelToken();
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .nodeTaskStatus(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            _taskCancel!,
            node: record.node,
            taskId: record.taskId!,
          );
      if (!identical(_verification(), verification)) return;
      final phase = RestoreParser.taskStatus(data, record);
      final now = ref.read(inventoryClockProvider)();
      final expired =
          phase == OperationPhase.running &&
          now.difference(record.submittedAt) > trackFor;
      _replace(
        record.copyWith(
          phase: expired ? OperationPhase.uncertain : phase,
          checkedAt: now,
          message: expired
              ? 'This restore task is taking longer than expected. Check its status in Proxmox; Proxmie will not resend it.'
              : phase == OperationPhase.failed
              ? 'The server task reported an error. Check the node’s task log in Proxmox: a partial ${record.kind.label} may exist.'
              : phase == OperationPhase.succeeded
              ? 'The server task completed. Confirm the ${record.kind.label} reads back before relying on it.'
              : null,
        ),
      );
      await _save();
      if (phase == OperationPhase.succeeded || phase == OperationPhase.failed) {
        unawaited(ref.read(liveInventoryProvider.notifier).refresh());
      }
    } catch (error) {
      if (identical(_verification(), verification)) {
        _replace(
          record.copyWith(
            phase: OperationPhase.uncertain,
            message:
                'The task status could not be confirmed. The server may still be restoring. Reconnect and check; the request is never resent.',
          ),
        );
        await _save();
        if (error is ConnectionFailure &&
            {
              ConnectionProblem.unreachable,
              ConnectionProblem.authentication,
              ConnectionProblem.certificate,
              ConnectionProblem.certificateChanged,
            }.contains(error.problem)) {
          ref
              .read(liveConnectionProvider.notifier)
              .reportReadFailure(verification, error);
        }
      }
    } finally {
      _checking = false;
      _schedule();
    }
  }

  /// The user checked the server themselves and marked the record reviewed.
  Future<void> resolve(String id) async {
    final matches = state.records.where((r) => r.id == id).toList();
    if (!state.ready ||
        state.busy ||
        _checking ||
        matches.length != 1 ||
        matches.single.phase != OperationPhase.uncertain) {
      return;
    }
    _replace(
      matches.single.copyWith(
        phase: OperationPhase.resolved,
        message:
            'You marked this restore reviewed in Proxmox. Proxmie did not verify the guest.',
      ),
    );
    await _save();
  }

  /// Forgets local tracking only. Server resources are never touched.
  Future<bool> forgetConnection(String connectionId) async {
    if (!state.ready) {
      await _load();
      if (!state.ready) return false;
    }
    _prepared = null;
    _timer?.cancel();
    _taskCancel?.cancel();
    _postCancel?.cancel();
    _removedConnections.add(connectionId);
    _set(
      records: List.unmodifiable(
        state.records.where((r) => r.connectionId != connectionId),
      ),
      busy: false,
    );
    return _save();
  }
}
