import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import '../data/disk_parser.dart';
import '../domain/disk.dart';

/// The physical disks one node reports. Read-only and never polled: a disk
/// list is hardware, and it is read when its page needs it.
final nodeDisksProvider = StateNotifierProvider.autoDispose
    .family<NodeDisksController, NodeDisksState, DiskTarget>((ref, target) {
      final controller = NodeDisksController(ref, target);
      ref.listen(liveConnectionProvider, (_, _) => controller.sync());
      ref.listen(
        companionProvider.select((s) => s.activeProfile),
        (_, _) => controller.sync(),
      );
      ref.listen(liveInventoryProvider, (_, _) => controller.sync());
      unawaited(Future.microtask(controller.sync));
      return controller;
    });

/// SMART for one device on one node. Always a deliberate, single read:
/// SMART makes the host touch the drive, so nothing here runs on a timer.
final diskSmartProvider = StateNotifierProvider.autoDispose
    .family<
      DiskSmartController,
      DiskSmartState,
      ({DiskTarget target, String device})
    >((ref, query) => DiskSmartController(ref, query.target, query.device));

class NodeDisksState {
  const NodeDisksState({
    this.disks,
    this.loading = false,
    this.fresh = false,
    this.canRead = false,
    this.failure,
    this.blockedReason,
  });
  final List<NodeDisk>? disks;
  final bool loading, fresh, canRead;
  final ConnectionFailure? failure;
  final String? blockedReason;
}

class DiskSmartState {
  const DiskSmartState({
    this.report,
    this.loading = false,
    this.canRead = false,
    this.failure,
    this.blockedReason,
  });
  final SmartReport? report;
  final bool loading, canRead;
  final ConnectionFailure? failure;
  final String? blockedReason;
}

/// The same ownership and route checks every other read uses: this screen only
/// reads the node of the connection that is signed in and being shown.
String? diskReadBlockedReason(Ref ref, DiskTarget target) {
  final profile = ref.read(companionProvider).activeProfile;
  final live = ref.read(liveConnectionProvider);
  final inventory = ref.read(liveInventoryProvider);
  if (profile == null ||
      profile.id != target.connectionId ||
      live.saved?.id != target.connectionId ||
      !target.valid) {
    return 'Select the server that owns this node.';
  }
  if (!live.connected) {
    return 'Reconnect your server to read this node’s disks.';
  }
  if (!inventory.monitoring ||
      !inventory.fresh ||
      inventory.snapshot?.connectionId != target.connectionId) {
    return 'Refresh the storage inventory while this screen is visible to read this node’s disks.';
  }
  if (!inventory.snapshot!.nodes.any(
    (n) => n.name == target.node && n.status == NodeStatus.online,
  )) {
    return 'This node is not confirmed online, so its disks cannot be read.';
  }
  return null;
}

class NodeDisksController extends StateNotifier<NodeDisksState> {
  NodeDisksController(this.ref, this.target) : super(const NodeDisksState());
  final Ref ref;
  final DiskTarget target;
  Object? _key;
  CancelToken? _cancellation;
  int _generation = 0;
  bool _alive = true, _running = false, _queued = false;

  void sync() {
    if (!_alive) return;
    final live = ref.read(liveConnectionProvider);
    final saved = live.saved;
    final key = saved == null
        ? null
        : (
            saved.id,
            saved.primary.url,
            saved.localBackup?.url,
            saved.primaryFingerprint,
            saved.backupFingerprint,
            saved.authenticationMethod,
            saved.credentialId,
          );
    final reason = diskReadBlockedReason(ref, target);
    final ownerChanged = key != _key;
    _key = key;
    if (!ownerChanged && reason == state.blockedReason) return;
    _cancellation?.cancel();
    _queued = false;
    state = NodeDisksState(
      disks: ownerChanged ? null : state.disks,
      failure: ownerChanged ? null : state.failure,
      canRead: reason == null,
      blockedReason: reason,
    );
    if (reason == null) _requestSoon();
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
      state.canRead &&
      ref.read(companionProvider).activeProfile?.id == target.connectionId &&
      ref.read(liveConnectionProvider).connected &&
      identical(ref.read(liveConnectionProvider).verification, verification);

  Future<void> refresh() async {
    if (!_alive || !state.canRead || _running) return;
    final verification = ref.read(liveConnectionProvider).verification;
    if (verification == null) return;
    final generation = _generation;
    if (!_current(generation, verification)) return;
    _running = true;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = NodeDisksState(
      disks: state.disks,
      fresh: state.fresh,
      loading: true,
      canRead: true,
    );
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(verification);
      if (!_current(generation, verification)) return;
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .nodeDisks(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            cancellation,
            node: target.node,
          );
      if (!_current(generation, verification)) return;
      state = NodeDisksState(
        disks: DiskParser.disks(data),
        fresh: true,
        canRead: true,
      );
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t read this node’s disks. Try again from this screen.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      state = NodeDisksState(
        disks: state.disks,
        canRead: true,
        failure: failure,
      );
      _report(verification, failure);
    } finally {
      _running = false;
      if (_current(generation, verification) && state.loading) {
        state = NodeDisksState(
          disks: state.disks,
          fresh: state.fresh,
          canRead: true,
          failure: state.failure,
        );
      }
      if (_alive && _queued && state.canRead) {
        _queued = false;
        _requestSoon();
      }
    }
  }

  void _report(ConnectionVerification verification, ConnectionFailure failure) {
    if (!{
      ConnectionProblem.unreachable,
      ConnectionProblem.authentication,
      ConnectionProblem.certificate,
      ConnectionProblem.certificateChanged,
    }.contains(failure.problem)) {
      return;
    }
    ref
        .read(liveConnectionProvider.notifier)
        .reportReadFailure(verification, failure);
  }

  @override
  void dispose() {
    _alive = false;
    _generation++;
    _cancellation?.cancel();
    super.dispose();
  }
}

class DiskSmartController extends StateNotifier<DiskSmartState> {
  DiskSmartController(this.ref, this.target, this.device)
    : super(const DiskSmartState());
  final Ref ref;
  final DiskTarget target;
  final String device;
  CancelToken? _cancellation;
  int _generation = 0;
  bool _alive = true, _running = false;

  Future<void> refresh() async {
    if (!_alive || _running) return;
    final live = ref.read(liveConnectionProvider);
    final verification = live.verification;
    final reason = diskReadBlockedReason(ref, target);
    if (verification == null || reason != null) {
      state = DiskSmartState(canRead: false, blockedReason: reason);
      return;
    }
    if (!DiskParser.device.hasMatch(device)) {
      state = const DiskSmartState(
        canRead: true,
        blockedReason: null,
        failure: ConnectionFailure(
          ConnectionProblem.address,
          'Enter a device path such as /dev/sda. Proxmox reads SMART from one device at a time.',
        ),
      );
      return;
    }
    final generation = _generation;
    if (!_current(generation, verification)) return;
    _running = true;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = DiskSmartState(report: state.report, loading: true, canRead: true);
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(verification);
      if (!_current(generation, verification)) return;
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .diskSmart(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            cancellation,
            node: target.node,
            disk: device,
          );
      if (!_current(generation, verification)) return;
      state = DiskSmartState(
        report: DiskParser.smart(
          data,
          device: device,
          checkedAt: ref.read(inventoryClockProvider)(),
        ),
        canRead: true,
      );
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t read SMART for this disk. Try again from this screen.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      state = DiskSmartState(
        report: state.report,
        canRead: true,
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
      if (_current(generation, verification) && state.loading) {
        state = DiskSmartState(report: state.report, canRead: true);
      }
    }
  }

  bool _current(int generation, ConnectionVerification verification) =>
      _alive &&
      generation == _generation &&
      ref.read(companionProvider).activeProfile?.id == target.connectionId &&
      ref.read(liveConnectionProvider).connected &&
      identical(ref.read(liveConnectionProvider).verification, verification);

  @override
  void dispose() {
    _alive = false;
    _generation++;
    _cancellation?.cancel();
    super.dispose();
  }
}
