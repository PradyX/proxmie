import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import '../data/backup_parser.dart';
import '../data/backup_activity_parser.dart';
import '../domain/storage.dart';

final backupProvider = StateNotifierProvider.autoDispose
    .family<BackupController, BackupState, StorageTarget>((ref, target) {
      return _controller(ref, target);
    });

final backupActivityProvider = StateNotifierProvider.autoDispose
    .family<BackupController, BackupState, StorageTarget>(
      (ref, target) => _controller(ref, target, activity: true),
    );

BackupController _controller(
  Ref ref,
  StorageTarget target, {
  bool activity = false,
}) {
  final controller = BackupController(ref, target, activity: activity);
  ref.listen(liveConnectionProvider, (_, _) => controller.sync());
  ref.listen(
    companionProvider.select((s) => s.activeProfile),
    (_, _) => controller.sync(),
  );
  ref.listen(liveInventoryProvider, (_, _) => controller.sync());
  unawaited(Future.microtask(controller.sync));
  return controller;
}

class BackupState {
  const BackupState({
    this.snapshot,
    this.loading = false,
    this.fresh = false,
    this.canRead = false,
    this.failure,
    this.blockedReason,
  });
  final BackupSnapshot? snapshot;
  final bool loading, fresh, canRead;
  final ConnectionFailure? failure;
  final String? blockedReason;
}

/// Only the opened mount is read. No timer polls backup content and no mutation
/// is exposed. Every response is owned by its profile, route and request epoch.
class BackupController extends StateNotifier<BackupState> {
  BackupController(this.ref, this.target, {this.activity = false})
    : super(const BackupState());
  final Ref ref;
  final StorageTarget target;
  final bool activity;
  Object? _key;
  ConnectionVerification? _verification;
  CancelToken? _cancellation;
  Timer? _expiry;
  int _generation = 0;
  bool _alive = true, _running = false, _queued = false;

  void _cancel() {
    _generation++;
    _cancellation?.cancel();
    _expiry?.cancel();
  }

  void sync() {
    if (!_alive) return;
    final profile = ref.read(companionProvider).activeProfile;
    final live = ref.read(liveConnectionProvider);
    final inventory = ref.read(liveInventoryProvider);
    final saved = live.saved;
    final owns =
        profile != null &&
        profile.id == target.connectionId &&
        saved?.id == target.connectionId &&
        target.valid;
    final key = owns
        ? (
            saved!.id,
            saved.primary.url,
            saved.localBackup?.url,
            saved.primaryFingerprint,
            saved.backupFingerprint,
            saved.authenticationMethod,
            saved.credentialId,
          )
        : null;
    String? reason;
    if (!owns) {
      reason = 'Select the server that owns this storage.';
    } else if (!live.connected) {
      reason = 'Reconnect your server to read backup files.';
    } else if (!inventory.monitoring ||
        !inventory.fresh ||
        inventory.snapshot?.connectionId != target.connectionId) {
      reason =
          'Refresh the storage inventory while this screen is visible to read backups.';
    } else if (!activity &&
        !inventory.snapshot!.nodes.any(
          (n) => n.name == target.node && n.status == NodeStatus.online,
        )) {
      reason =
          'This node is not confirmed online. Its last-known backups may be incomplete.';
    } else if (!inventory.snapshot!.storages.any(
      (s) => s.target == target && s.supportsBackups,
    )) {
      reason =
          'Backup storage is no longer visible. Check the selected mount and permissions.';
    }
    final eligible = reason == null;
    final ownerChanged = key != _key;
    final changed =
        ownerChanged ||
        !identical(_verification, live.verification) ||
        eligible != state.canRead ||
        reason != state.blockedReason;
    _key = key;
    _verification = live.verification;
    if (!changed) return;
    _cancel();
    _queued = false;
    state = BackupState(
      snapshot: ownerChanged ? null : state.snapshot,
      failure: ownerChanged ? null : state.failure,
      canRead: eligible,
      blockedReason: reason,
    );
    if (eligible) _requestSoon();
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
    final verification = _verification!;
    final generation = _generation;
    if (!_current(generation, verification)) return;
    _running = true;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = BackupState(
      snapshot: state.snapshot,
      fresh: state.fresh,
      loading: true,
      canRead: true,
    );
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(verification);
      if (!_current(generation, verification)) return;
      final transport = ref.read(proxmoxClientProvider).transport;
      final data = activity
          ? await transport.backupTasks(
              ServerAddress.parse(verification.activeUrl),
              token,
              verification.certificate,
              cancellation,
            )
          : await transport.backups(
              ServerAddress.parse(verification.activeUrl),
              token,
              verification.certificate,
              cancellation,
              node: target.node,
              storage: target.storage,
            );
      if (!_current(generation, verification)) return;
      final snapshot = activity
          ? BackupActivityParser().parse(
              data,
              target: target,
              sourceUrl: verification.activeUrl,
              checkedAt: ref.read(inventoryClockProvider)(),
            )
          : BackupParser().parse(
              data,
              target: target,
              sourceUrl: verification.activeUrl,
              checkedAt: ref.read(inventoryClockProvider)(),
            );
      state = BackupState(snapshot: snapshot, fresh: true, canRead: true);
      _expiry?.cancel();
      _expiry = Timer(ref.read(inventoryRefreshPolicyProvider).freshFor, () {
        if (!_current(generation, verification) ||
            !identical(state.snapshot, snapshot)) {
          return;
        }
        state = BackupState(
          snapshot: snapshot,
          canRead: true,
          loading: state.loading,
          failure: state.failure,
        );
      });
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t read backup information. Refresh this list to try again.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      _expiry?.cancel();
      state = BackupState(
        snapshot: state.snapshot,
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
        state = BackupState(
          snapshot: state.snapshot,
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

  @override
  void dispose() {
    _alive = false;
    _cancel();
    super.dispose();
  }
}
