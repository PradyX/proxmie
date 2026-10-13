import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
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
import '../data/operation_parser.dart';
import '../data/operation_store.dart';
import '../domain/guest_operation.dart';
import '../../scripts/data/installation_store.dart';

final operationStoreProvider = Provider<OperationStore>(
  (ref) => SecureOperationStore(),
);
final operationPolicyProvider = Provider((ref) => const OperationPolicy());

class OperationPolicy {
  const OperationPolicy({
    this.interval = const Duration(seconds: 5),
    this.trackFor = const Duration(minutes: 5),
    this.confirmFor = const Duration(seconds: 30),
  });
  final Duration interval, trackFor, confirmFor;
}

final operationsProvider =
    NotifierProvider<OperationController, OperationsState>(
      OperationController.new,
    );

class OperationsState {
  const OperationsState({
    this.entries = const [],
    this.ready = false,
    this.busy = false,
    this.failure,
  });
  final List<GuestOperation> entries;
  final bool ready, busy;
  final ConnectionFailure? failure;
}

/// One mutation at a time. Task GETs can resume; POSTs are never replayed.
class OperationController extends Notifier<OperationsState> {
  bool _alive = true,
      _visible = false,
      _checking = false,
      _preparing = false,
      _mutating = false;
  Object? _lease;
  PreparedGuestAction? _prepared;
  CancelToken? _preflightCancel, _taskCancel, _postCancel;
  Timer? _timer;
  Future<void> _writes = Future.value();
  final Set<String> _removedConnections = {};
  @override
  OperationsState build() {
    ref.listen(liveConnectionProvider, (_, _) => _sessionChanged());
    ref.listen(
      companionProvider.select((s) => s.activeProfile),
      (_, _) => _sessionChanged(),
    );
    ref.onDispose(() {
      _alive = false;
      _timer?.cancel();
      _preflightCancel?.cancel();
      _taskCancel?.cancel();
      _postCancel?.cancel();
    });
    unawaited(Future.microtask(restore));
    return const OperationsState();
  }

  void _set({
    List<GuestOperation>? entries,
    bool? ready,
    bool? busy,
    ConnectionFailure? failure,
  }) {
    if (_alive) {
      state = OperationsState(
        entries: entries ?? state.entries,
        ready: ready ?? state.ready,
        busy: busy ?? state.busy,
        failure: failure,
      );
    }
  }

  Future<bool> _save({bool reservation = false}) {
    if (!_alive) return Future.value(false);
    final entries = state.entries
        .map(
          (e) => reservation && e.phase == OperationPhase.submitting
              ? e.copyWith(phase: OperationPhase.uncertain)
              : e,
        )
        .toList();
    final store = ref.read(operationStoreProvider);
    final result = _writes.then((_) => store.save(entries));
    _writes = result.then<void>((_) {}, onError: (Object _) {});
    return result.then(
      (_) => true,
      onError: (Object _) {
        _set(ready: false, failure: SecureOperationStore.failure);
        return false;
      },
    );
  }

  Future<void> restore() async {
    if (!_alive || _mutating || _preparing || _checking) return;
    try {
      final entries = await ref.read(operationStoreProvider).load();
      if (!_alive) return;
      _set(
        entries: entries
            .where((e) => !_removedConnections.contains(e.target.connectionId))
            .toList(),
        ready: true,
        busy: false,
      );
      _schedule();
    } catch (_) {
      _set(ready: false, failure: SecureOperationStore.failure);
    }
  }

  void _replace(GuestOperation entry) {
    if (!_alive || _removedConnections.contains(entry.target.connectionId)) {
      return;
    }
    _set(
      entries: List.unmodifiable(
        state.entries.map((e) => e.id == entry.id ? entry : e),
      ),
    );
  }

  void _sessionChanged() {
    _prepared = null;
    _preflightCancel?.cancel();
    _taskCancel?.cancel();
    _postCancel?.cancel();
    _timer?.cancel();
    _schedule();
  }

  void setVisible(Object lease, bool visible) {
    if (!_alive) return;
    if (visible) {
      _lease = lease;
      if (_visible) return;
      _visible = true;
      _schedule(immediate: true);
    } else if (identical(_lease, lease)) {
      _visible = false;
      _lease = null;
      _timer?.cancel();
      _preflightCancel?.cancel();
      _taskCancel?.cancel();
      // Remote work can continue. Cancelling a POST cannot promise cancellation.
      _postCancel?.cancel();
      _prepared = null;
    }
  }

  ConnectionVerification _verification(GuestTarget target) {
    final live = ref.read(liveConnectionProvider),
        profile = ref.read(companionProvider).activeProfile;
    if (_removedConnections.contains(target.connectionId) ||
        !_visible ||
        profile == null ||
        profile.id != target.connectionId ||
        live.saved?.id != target.connectionId ||
        !live.connected ||
        !target.valid) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Select and reconnect this server before a power action.',
      );
    }
    return live.verification!;
  }

  LiveGuest _eligible(
    GuestTarget target,
    GuestAction action, {
    String? name,
    String? ownOperation,
  }) {
    final verification = _verification(target);
    final inventory = ref.read(liveInventoryProvider),
        snapshot = inventory.snapshot;
    final now = ref.read(inventoryClockProvider)();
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
        (ref.exists(guestManagementProvider) &&
            ref.read(guestManagementProvider).busy) ||
        (ref.exists(guestManagementProvider) &&
            ref
                .read(guestManagementProvider)
                .entries
                .any(
                  (e) =>
                      e.target.connectionId == target.connectionId && e.blocks,
                )) ||
        !state.ready ||
        (state.busy && ownOperation == null) ||
        state.entries.any(
          (e) =>
              e.id != ownOperation &&
              e.target.connectionId == target.connectionId &&
              (e.tracking ||
                  e.phase == OperationPhase.submitting ||
                  (e.target.key == target.key && e.blocksTarget)),
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Resolve or finish the existing operation before another action.',
      );
    }
    if (!inventory.fresh ||
        !inventory.monitoring ||
        snapshot?.connectionId != target.connectionId ||
        snapshot?.sourceUrl != verification.activeUrl ||
        now.difference(snapshot!.checkedAt) >
            ref.read(inventoryRefreshPolicyProvider).freshFor) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Refresh this VM or LXC’s inventory before a power action.',
      );
    }
    final matches = snapshot.guests
        .where(
          (g) =>
              g.id == target.id &&
              g.kind == target.kind &&
              g.node == target.node,
        )
        .toList();
    if (matches.length != 1 ||
        !snapshot.nodes.any(
          (n) => n.name == target.node && n.status == NodeStatus.online,
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The VM or LXC or its online node is no longer visible. Refresh the inventory.',
      );
    }
    final guest = matches.single;
    if (guest.template ||
        guest.lock != null ||
        guest.status != action.requiredStatus ||
        (name != null && name != guest.name)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The VM or LXC changed, is locked, or is not in the expected state. Refresh its details.',
      );
    }
    return guest;
  }

  bool _same(ConnectionVerification verification, GuestTarget target) {
    try {
      return identical(_verification(target), verification);
    } catch (_) {
      return false;
    }
  }

  Future<void> _preflight(
    GuestTarget target,
    GuestAction action,
    String name,
    ConnectionVerification verification,
  ) async {
    final token = await ref
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(verification);
    if (!_same(verification, target)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review the action again.',
      );
    }
    _preflightCancel = CancelToken();
    Object? data;
    try {
      data = await ref
          .read(proxmoxClientProvider)
          .transport
          .guestPreflight(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            _preflightCancel!,
            target,
          );
    } on ConnectionFailure catch (error) {
      if (_alive &&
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
      rethrow;
    }
    if (!_same(verification, target)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review the action again.',
      );
    }
    OperationParser.preflight(data, target, action, name);
  }

  Future<PreparedGuestAction> prepare(
    GuestTarget target,
    GuestAction action,
  ) async {
    if (_preparing || _mutating) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Another operation is being checked.',
      );
    }
    final guest = _eligible(target, action),
        verification = _verification(target);
    _preparing = true;
    try {
      await _checkInstallation(target);
      await _preflight(target, action, guest.name, verification);
      _eligible(target, action, name: guest.name);
      final ticket = PreparedGuestAction(
        target: target,
        guestName: guest.name,
        serverName: ref.read(liveConnectionProvider).saved!.name,
        action: action,
        verification: verification,
        createdAt: ref.read(inventoryClockProvider)(),
      );
      _prepared = ticket;
      return ticket;
    } finally {
      _preparing = false;
    }
  }

  Future<void> _checkInstallation(GuestTarget target) async {
    final records = await ref.read(installationStoreProvider).load();
    if (records.any(
      (r) =>
          r.connectionId == target.connectionId &&
          r.settings.node == target.node &&
          r.settings.vmid == target.id &&
          r.blocks,
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Check and resolve this guest’s installation record before changing its power state.',
      );
    }
  }

  Future<void> submit(PreparedGuestAction ticket) async {
    if (_mutating ||
        !identical(ticket, _prepared) ||
        ref.read(inventoryClockProvider)().difference(ticket.createdAt) >
            ref.read(operationPolicyProvider).confirmFor ||
        !_same(ticket.verification, ticket.target)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'This confirmation expired or the connection changed. Review the action again.',
      );
    }
    _eligible(ticket.target, ticket.action, name: ticket.guestName);
    _mutating = true;
    _prepared = null;
    GuestOperation? entry;
    var posted = false;
    try {
      await _checkInstallation(ticket.target);
      await _preflight(
        ticket.target,
        ticket.action,
        ticket.guestName,
        ticket.verification,
      );
      _eligible(ticket.target, ticket.action, name: ticket.guestName);
      final saved = ref.read(liveConnectionProvider).saved!;
      final random = Random.secure();
      entry = GuestOperation(
        id: 'op-${List.generate(16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0')).join()}',
        target: ticket.target,
        guestName: ticket.guestName,
        serverName: ticket.serverName,
        action: ticket.action,
        phase: OperationPhase.submitting,
        submittedAt: ref.read(inventoryClockProvider)(),
        fingerprint: ticket.verification.certificate.fingerprint,
        routes: List.unmodifiable([
          saved.primary.url,
          if (saved.backupVerified) saved.localBackup!.url,
        ]),
      );
      final history = state.entries.toList();
      if (history.length >= 50) {
        final removable = history.lastIndexWhere((e) => !e.blocksTarget);
        if (removable < 0) {
          throw const ConnectionFailure(
            ConnectionProblem.response,
            'Resolve existing operations before adding another.',
          );
        }
        history.removeAt(removable);
      }
      _set(entries: List.unmodifiable([entry, ...history]), busy: true);
      // A durable uncertain reservation must be verified BEFORE the POST.
      if (!await _save(reservation: true)) return;
      if (!_same(ticket.verification, ticket.target)) {
        _replace(
          entry.copyWith(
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
      _eligible(
        ticket.target,
        ticket.action,
        name: ticket.guestName,
        ownOperation: entry.id,
      );
      if (!_same(ticket.verification, ticket.target)) {
        throw const ConnectionFailure(
          ConnectionProblem.cancelled,
          'The connection changed before submission.',
        );
      }
      _postCancel = CancelToken();
      posted = true;
      final raw = await ref
          .read(proxmoxClientProvider)
          .transport
          .guestAction(
            ServerAddress.parse(ticket.verification.activeUrl),
            token,
            ticket.verification.certificate,
            _postCancel!,
            ticket.target,
            ticket.action,
          );
      final task = OperationParser.taskId(raw, ticket.target, ticket.action);
      _replace(
        entry.copyWith(
          phase: OperationPhase.accepted,
          taskId: task,
          message:
              'The server accepted this request. Completion is not yet confirmed.',
        ),
      );
      await _save();
      _schedule(immediate: true);
    } catch (error) {
      if (entry == null) rethrow;
      final denied =
          error is ConnectionFailure &&
          {
            ConnectionProblem.permission,
            ConnectionProblem.authentication,
          }.contains(error.problem);
      _replace(
        entry.copyWith(
          phase: !posted || denied
              ? OperationPhase.rejected
              : OperationPhase.uncertain,
          message: !posted
              ? 'The request was not submitted. Review the connection and try again.'
              : denied
              ? 'The server rejected this request. Review your sign-in and permissions.'
              : 'The request may have reached the server. Proxmie will not resend it. Check the VM or LXC and its task in Proxmox.',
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

  bool _canCheck(GuestOperation entry) {
    try {
      final v = _verification(entry.target);
      return state.ready &&
          entry.taskId != null &&
          v.certificate.fingerprint == entry.fingerprint &&
          entry.routes.contains(v.activeUrl);
    } catch (_) {
      return false;
    }
  }

  void _schedule({bool immediate = false}) {
    _timer?.cancel();
    if (!_alive || !_visible || !state.ready) return;
    final pending = state.entries
        .where((e) => e.tracking && _canCheck(e))
        .toList();
    if (pending.isEmpty) return;
    _timer = Timer(
      immediate ? Duration.zero : ref.read(operationPolicyProvider).interval,
      () => check(pending.first.id),
    );
  }

  Future<void> check(String id) async {
    final matches = state.entries.where((e) => e.id == id).toList();
    if (_checking || matches.isEmpty || !_canCheck(matches.single)) return;
    final entry = matches.single;
    if (!entry.blocksTarget || entry.phase == OperationPhase.submitting) return;
    _checking = true;
    final verification = _verification(entry.target);
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!_same(verification, entry.target)) return;
      _taskCancel = CancelToken();
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .taskStatus(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            _taskCancel!,
            entry,
          );
      if (!_same(verification, entry.target)) return;
      final phase = OperationParser.taskStatus(data, entry);
      final now = ref.read(inventoryClockProvider)();
      final expired =
          phase == OperationPhase.running &&
          now.difference(entry.submittedAt) >
              ref.read(operationPolicyProvider).trackFor;
      _replace(
        entry.copyWith(
          phase: expired ? OperationPhase.uncertain : phase,
          checkedAt: now,
          message: expired
              ? 'This task is taking longer than expected. Check its status manually.'
              : phase == OperationPhase.failed
              ? 'The server task reported an error. Inspect it in Proxmox for details.'
              : null,
        ),
      );
      await _save();
      if (phase == OperationPhase.succeeded || phase == OperationPhase.failed) {
        unawaited(ref.read(liveInventoryProvider.notifier).refresh());
      }
    } catch (error) {
      if (_same(verification, entry.target)) {
        _replace(
          entry.copyWith(
            phase: OperationPhase.uncertain,
            message:
                'Task status could not be confirmed. The server may still be working. Reconnect and check status; the action will not be resent.',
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

  Future<void> resolve(String id) async {
    final entries = state.entries.where((e) => e.id == id).toList();
    if (!state.ready ||
        state.busy ||
        _checking ||
        entries.length != 1 ||
        entries.single.phase != OperationPhase.uncertain ||
        ref.read(companionProvider).activeProfile?.id !=
            entries.single.target.connectionId) {
      return;
    }
    _replace(
      entries.single.copyWith(
        phase: OperationPhase.resolved,
        message:
            'You marked this outcome reviewed in Proxmox. Proxmie did not verify success.',
      ),
    );
    await _save();
  }

  /// Removal forgets local tracking; the server may still finish its task.
  Future<bool> forgetConnection(String connectionId) async {
    if (!state.ready) {
      await restore();
      if (!state.ready) return false;
    }
    _prepared = null;
    _timer?.cancel();
    _preflightCancel?.cancel();
    _taskCancel?.cancel();
    _postCancel?.cancel();
    _removedConnections.add(connectionId);
    _set(
      entries: List.unmodifiable(
        state.entries.where((e) => e.target.connectionId != connectionId),
      ),
      busy: false,
    );
    return _save();
  }
}
