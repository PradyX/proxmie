import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import '../data/backup_parser.dart';
import '../domain/storage.dart';

/// The exact guest whose archives are being read. Archives can outlive a VMID,
/// so the identity is the connection plus the guest and its node, never just a
/// number.
class GuestBackupQuery {
  const GuestBackupQuery(this.connectionId, this.node, this.kind, this.id);
  final String connectionId, node;
  final GuestKind kind;
  final int id;
  @override
  bool operator ==(Object other) =>
      other is GuestBackupQuery &&
      other.connectionId == connectionId &&
      other.node == node &&
      other.kind == kind &&
      other.id == id;
  @override
  int get hashCode => Object.hash(connectionId, node, kind, id);
}

final guestBackupsProvider = StateNotifierProvider.autoDispose
    .family<GuestBackupsController, GuestBackupsState, GuestBackupQuery>((
      ref,
      query,
    ) {
      final controller = GuestBackupsController(ref, query);
      ref.listen(liveConnectionProvider, (_, _) => controller.sync());
      ref.listen(liveInventoryProvider, (_, _) => controller.sync());
      unawaited(Future.microtask(controller.sync));
      return controller;
    });

class GuestBackupsState {
  const GuestBackupsState({
    this.files = const [],
    this.checked = const [],
    this.skipped = const [],
    this.loading = false,
    this.checkedAt,
    this.failure,
    this.blockedReason,
  });
  final List<BackupFile> files;

  /// The mounts that were actually read, and the ones that could not be.
  final List<String> checked, skipped;
  final bool loading;
  final DateTime? checkedAt;
  final ConnectionFailure? failure;
  final String? blockedReason;
  bool get canRead => blockedReason == null;
}

/// At most a handful of bounded reads, one after another. Nothing is summed
/// across shared storage and no permission is requested to fill an empty list.
class GuestBackupsController extends StateNotifier<GuestBackupsState> {
  GuestBackupsController(this.ref, this.query)
    : super(const GuestBackupsState());
  final Ref ref;
  final GuestBackupQuery query;
  static const maxMounts = 4;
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
    final inventory = ref.read(liveInventoryProvider);
    String? reason;
    if (profile == null || live.saved?.id != profile.id) {
      reason = 'Select the server that owns this VM or LXC.';
    } else if (!live.connected || live.verification == null) {
      reason = 'Reconnect this server to read its backup archives.';
    } else if (!inventory.fresh ||
        inventory.snapshot?.connectionId != profile.id) {
      reason = 'Refresh the inventory to read this VM or LXC’s backups.';
    } else if (!inventory.snapshot!.storages.any(
      (s) => s.target.node == query.node && s.supportsBackups,
    )) {
      reason =
          'No backup-capable storage is visible on this node. An empty list never proves there are no backups.';
    }
    final verification = live.verification;
    if (!identical(_verification, verification) ||
        reason != state.blockedReason) {
      _verification = verification;
      _generation++;
      _cancellation?.cancel();
      state = GuestBackupsState(
        checked: state.checked,
        skipped: state.skipped,
        files: state.files,
        checkedAt: state.checkedAt,
        blockedReason: reason,
      );
      if (reason == null) _requestSoon();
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
      _alive && generation == _generation && state.canRead;

  Future<void> refresh() async {
    if (!_alive || !state.canRead || _running) return;
    final verification = _verification!;
    final generation = _generation;
    if (!_current(generation, verification)) return;
    _running = true;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = GuestBackupsState(
      checked: state.checked,
      skipped: state.skipped,
      files: state.files,
      loading: true,
      checkedAt: state.checkedAt,
    );
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(verification);
      if (!_current(generation, verification)) return;
      final mounts = ref
          .read(liveInventoryProvider)
          .snapshot!
          .storages
          .where(
            (s) =>
                s.target.node == query.node &&
                s.status == StorageStatus.available &&
                s.supportsBackups,
          )
          .take(maxMounts)
          .toList();
      final checked = <String>[];
      final skipped = <String>[];
      final files = <BackupFile>[];
      ConnectionFailure? firstFailure;
      for (final mount in mounts) {
        if (!_current(generation, verification)) return;
        try {
          final data = await ref
              .read(proxmoxClientProvider)
              .transport
              .backups(
                ServerAddress.parse(verification.activeUrl),
                token,
                verification.certificate,
                cancellation,
                node: mount.target.node,
                storage: mount.target.storage,
                guestId: query.id,
              );
          if (!_current(generation, verification)) return;
          final snapshot = BackupParser().parse(
            data,
            target: mount.target,
            sourceUrl: verification.activeUrl,
            checkedAt: ref.read(inventoryClockProvider)(),
          );
          // Only this guest's own archives. A VMID can be reused after a
          // deletion, so the archive is shown with its own storage and date.
          files.addAll(snapshot.files.where((f) => f.guestId == query.id));
          checked.add(mount.target.storage);
        } on ConnectionFailure catch (error) {
          if (error.problem == ConnectionProblem.cancelled) return;
          firstFailure ??= error;
          skipped.add(mount.target.storage);
        }
      }
      state = GuestBackupsState(
        files: List.unmodifiable(files),
        checked: List.unmodifiable(checked),
        skipped: List.unmodifiable(skipped),
        checkedAt: ref.read(inventoryClockProvider)(),
        failure: firstFailure != null && checked.isEmpty ? firstFailure : null,
      );
      if (firstFailure != null &&
          {
            ConnectionProblem.unreachable,
            ConnectionProblem.authentication,
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
          }.contains(firstFailure.problem)) {
        ref
            .read(liveConnectionProvider.notifier)
            .reportReadFailure(verification, firstFailure);
      }
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t read this VM or LXC’s backups. Refresh to try again.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      state = GuestBackupsState(
        checked: state.checked,
        skipped: state.skipped,
        files: state.files,
        checkedAt: state.checkedAt,
        failure: failure,
      );
    } finally {
      _running = false;
      if (_alive && _queued && state.canRead) {
        _queued = false;
        _requestSoon();
      }
    }
  }
}
