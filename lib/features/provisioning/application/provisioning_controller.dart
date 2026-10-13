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
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../data/provisioning_parser.dart';
import '../data/provisioning_store.dart';
import '../domain/provisioning.dart';
import '../../scripts/data/installation_store.dart';
import '../../scripts/application/upstream_runs.dart';

final provisioningStoreProvider = Provider<ProvisioningStore>(
  (ref) => SecureProvisioningStore(),
);

final nodeDiscoveryProvider = StateNotifierProvider.autoDispose
    .family<NodeDiscoveryController, NodeDiscoveryState, String>((ref, node) {
      final controller = NodeDiscoveryController(ref, node);
      ref.listen(liveConnectionProvider, (_, _) => controller.sync());
      ref.listen(liveInventoryProvider, (_, _) => controller.sync());
      unawaited(Future.microtask(controller.sync));
      return controller;
    });

class NodeDiscoveryState {
  const NodeDiscoveryState({
    this.discovery,
    this.nextId,
    this.loading = false,
    this.failure,
    this.blockedReason,
  });
  final NodeDiscovery? discovery;
  final NextIdSuggestion? nextId;
  final bool loading;
  final ConnectionFailure? failure;
  final String? blockedReason;
  bool get ready =>
      blockedReason == null && discovery != null && nextId != null;
}

/// Bounded, on-demand discovery for one node: the cluster's suggested VMID
/// plus the media and links that node actually offers. Reads are capped so a
/// large cluster cannot turn a wizard step into a crawl.
class NodeDiscoveryController extends StateNotifier<NodeDiscoveryState> {
  NodeDiscoveryController(this.ref, this.node)
    : super(const NodeDiscoveryState());
  final Ref ref;
  final String node;
  static const maxMediaReads = 8;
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
      reason = 'Select the server that owns this node.';
    } else if (!live.connected || live.verification == null) {
      reason = 'Reconnect this server to read its creation options.';
    } else if (!inventory.fresh ||
        inventory.snapshot?.connectionId != profile.id) {
      reason = 'Refresh the inventory before creating a guest.';
    } else if (!inventory.snapshot!.nodes.any(
      (n) => n.name == node && n.status == NodeStatus.online,
    )) {
      reason = 'This node is not confirmed online.';
    }
    final verification = live.verification;
    final changed =
        !identical(_verification, verification) ||
        reason != state.blockedReason;
    _verification = verification;
    if (!changed) return;
    _generation++;
    _cancellation?.cancel();
    state = NodeDiscoveryState(
      discovery: state.discovery,
      nextId: state.nextId,
      failure: null,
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
      state.blockedReason == null &&
      ref.read(liveConnectionProvider).connected &&
      identical(ref.read(liveConnectionProvider).verification, verification);

  Future<void> refresh() async {
    if (!_alive || state.blockedReason != null || _running) return;
    final verification = _verification!;
    final generation = _generation;
    if (!_current(generation, verification)) return;
    _running = true;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = NodeDiscoveryState(
      discovery: state.discovery,
      nextId: state.nextId,
      loading: true,
      blockedReason: state.blockedReason,
    );
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!_current(generation, verification)) return;
      final transport = ref.read(proxmoxClientProvider).transport;
      final address = ServerAddress.parse(verification.activeUrl);
      final rawNext = await transport.nextId(
        address,
        token,
        verification.certificate,
        cancellation,
      );
      if (!_current(generation, verification)) return;
      final suggestion = NextIdSuggestion(
        suggested: ProvisioningParser.nextId(rawNext),
        confirmedFree: false,
        sourceUrl: verification.activeUrl,
        checkedAt: ref.read(inventoryClockProvider)(),
      );
      final links = ProvisioningParser.networks(
        await transport.nodeNetworks(
          address,
          token,
          verification.certificate,
          cancellation,
          node: node,
        ),
        node: node,
      );
      if (!_current(generation, verification)) return;
      final mounts = ref
          .read(liveInventoryProvider)
          .snapshot!
          .storages
          .where(
            (s) => s.target.node == node && s.status == StorageStatus.available,
          )
          .toList();
      final templates = <MediaVolume>[];
      final isos = <MediaVolume>[];
      var failed = 0;
      var reads = 0;
      for (final mount in mounts) {
        for (final content in ['vztmpl', 'iso']) {
          if (reads >= maxMediaReads) break;
          if (!mount.content.contains(content)) continue;
          reads++;
          try {
            final media = ProvisioningParser.media(
              await transport.storageContent(
                address,
                token,
                verification.certificate,
                cancellation,
                node: node,
                storage: mount.target.storage,
                content: content,
              ),
              node: node,
              storage: mount.target.storage,
              content: content,
            );
            if (content == 'vztmpl') {
              templates.addAll(media);
            } else {
              isos.addAll(media);
            }
          } on ConnectionFailure catch (error) {
            if (error.problem == ConnectionProblem.permission) {
              failed++;
              continue;
            }
            rethrow;
          }
          if (!_current(generation, verification)) return;
        }
      }
      state = NodeDiscoveryState(
        discovery: NodeDiscovery(
          node: node,
          templates: List.unmodifiable(templates),
          isos: List.unmodifiable(isos),
          links: links,
          checkedAt: ref.read(inventoryClockProvider)(),
          failedReads: failed,
        ),
        nextId: suggestion,
        blockedReason: state.blockedReason,
      );
    } catch (error) {
      if (!_current(generation, verification)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t read this node’s creation options. Refresh to try again.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      state = NodeDiscoveryState(
        discovery: state.discovery,
        nextId: state.nextId,
        failure: failure,
        blockedReason: state.blockedReason,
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
      if (_alive && _queued) {
        _queued = false;
        if (state.blockedReason == null) _requestSoon();
      }
    }
  }
}

final provisioningProvider =
    NotifierProvider<ProvisioningController, ProvisioningState>(
      ProvisioningController.new,
    );

class ProvisioningState {
  const ProvisioningState({
    this.records = const [],
    this.ready = false,
    this.busy = false,
    this.failure,
  });
  final List<ProvisionRecord> records;
  final bool ready, busy;
  final ConnectionFailure? failure;
}

/// Creation is serialized per connection + VMID across both guest kinds.
/// A durable uncertain reservation always precedes the single POST, and no
/// timeout, restart or route fallback can replay it.
class ProvisioningController extends Notifier<ProvisioningState> {
  static const confirmFor = Duration(seconds: 30);
  static const interval = Duration(seconds: 5);
  static const trackFor = Duration(minutes: 20);
  bool _alive = true, _visible = false, _checking = false, _mutating = false;
  Object? _lease;
  PreparedProvision? _prepared;
  CancelToken? _taskCancel, _postCancel;
  Timer? _timer;
  Future<void> _writes = Future.value();
  final Set<String> _removedConnections = {};

  @override
  ProvisioningState build() {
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
    unawaited(Future.microtask(restore));
    return const ProvisioningState();
  }

  void _set({
    List<ProvisionRecord>? records,
    bool? ready,
    bool? busy,
    ConnectionFailure? failure,
  }) {
    if (_alive) {
      state = ProvisioningState(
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
    final store = ref.read(provisioningStoreProvider);
    final result = _writes.then((_) => store.save(records));
    _writes = result.then<void>((_) {}, onError: (Object _) {});
    return result.then(
      (_) => true,
      onError: (Object _) {
        _set(ready: false, failure: SecureProvisioningStore.failure);
        return false;
      },
    );
  }

  Future<void> restore() async {
    if (!_alive || _mutating || _checking) return;
    try {
      final records = await ref.read(provisioningStoreProvider).load();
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
      _set(ready: false, failure: SecureProvisioningStore.failure);
    }
  }

  void _replace(ProvisionRecord record) {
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
    final live = ref.read(liveConnectionProvider),
        profile = ref.read(companionProvider).activeProfile;
    if (!_visible ||
        profile == null ||
        live.saved?.id != profile.id ||
        !live.connected ||
        live.verification == null) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Select and reconnect this server before creating a guest.',
      );
    }
    return live.verification!;
  }

  void _eligible(
    ProvisionKind kind,
    String node,
    int vmid, {
    String? ownRecord,
  }) {
    final verification = _verification();
    final connectionId = ref.read(companionProvider).activeProfile!.id;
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
                          r.request.source.connectionId == connectionId &&
                          r.blocks,
                    ))) ||
        (ref.exists(guestManagementProvider) &&
            ref.read(guestManagementProvider).busy) ||
        (ref.exists(guestManagementProvider) &&
            ref
                .read(guestManagementProvider)
                .entries
                .any(
                  (e) => e.target.connectionId == connectionId && e.blocks,
                )) ||
        !state.ready ||
        (state.busy && ownRecord == null) ||
        state.records.any(
          (r) =>
              r.id != ownRecord &&
              r.connectionId == connectionId &&
              (r.tracking ||
                  r.phase == OperationPhase.submitting ||
                  ((r.kind == kind && r.vmid == vmid) && r.blocks)),
        )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Resolve or finish the existing creation record before another attempt.',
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
        'Refresh the inventory before creating a guest.',
      );
    }
    if (!snapshot.nodes.any(
      (n) => n.name == node && n.status == NodeStatus.online,
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'This node is not confirmed online. Refresh the inventory.',
      );
    }
    if (snapshot.guests.any((g) => g.id == vmid)) {
      // VM and LXC ids share one cluster namespace in the visible inventory.
      throw ConnectionFailure(
        ConnectionProblem.response,
        'ID $vmid is already used in this cluster. Choose another ID.',
      );
    }
  }

  ConnectionVerification get _owner => _verification();

  /// Re-reads the exact media and re-asserts the VMID against the server.
  Future<void> _revalidate(PreparedProvision ticket) async {
    final installs = await ref.read(installationStoreProvider).load();
    final connectionId = ref.read(companionProvider).activeProfile?.id;
    if (connectionId != null) {
      await checkUpstreamNode(ref, connectionId, ticket.node);
    }
    if (installs.any(
      (r) =>
          r.connectionId == connectionId &&
          r.settings.vmid == ticket.vmid &&
          r.blocks,
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'An installation record reserves this ID. Review that record before creating another guest.',
      );
    }
    final verification = ticket.verification;
    if (!identical(_verification(), verification)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review this creation again.',
      );
    }
    final token = await ref
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(verification);
    if (!identical(_verification(), verification)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'The connection changed. Review this creation again.',
      );
    }
    final transport = ref.read(proxmoxClientProvider).transport;
    final address = ServerAddress.parse(verification.activeUrl);
    final cancellation = CancelToken();
    try {
      // The ID is only a suggestion until the server confirms it is still free.
      ProvisioningParser.nextId(
        await transport.nextId(
          address,
          token,
          verification.certificate,
          cancellation,
          assertId: ticket.vmid,
        ),
      );
      final media = ProvisioningParser.media(
        await transport.storageContent(
          address,
          token,
          verification.certificate,
          cancellation,
          node: ticket.node,
          storage: ticket.mediaStorage,
          content: ticket.kind == ProvisionKind.vm ? 'iso' : 'vztmpl',
        ),
        node: ticket.node,
        storage: ticket.mediaStorage,
        content: ticket.kind == ProvisionKind.vm ? 'iso' : 'vztmpl',
      );
      if (!media.any((m) => m.volid == ticket.mediaVolid)) {
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'The selected template or ISO is no longer visible on that storage. Choose the media again.',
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

  Future<PreparedProvision> prepare({
    required ProvisionKind kind,
    required String node,
    required int vmid,
    required String name,
    required String mediaStorage,
    required String mediaVolid,
    required Map<String, Object?> payload,
    required List<String> review,
  }) async {
    if (_mutating) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Another creation is being submitted.',
      );
    }
    final verification = _owner;
    _eligible(kind, node, vmid);
    final ticket = PreparedProvision(
      kind: kind,
      node: node,
      vmid: vmid,
      name: name,
      payload: payload,
      review: List.unmodifiable(review),
      verification: verification,
      createdAt: ref.read(inventoryClockProvider)(),
      serverName: ref.read(liveConnectionProvider).saved!.name,
      mediaStorage: mediaStorage,
      mediaVolid: mediaVolid,
    );
    _prepared = ticket;
    return ticket;
  }

  Future<void> submit(PreparedProvision ticket) async {
    if (_mutating ||
        !identical(ticket, _prepared) ||
        ref.read(inventoryClockProvider)().difference(ticket.createdAt) >
            confirmFor) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'This confirmation expired. Review the creation again.',
      );
    }
    _eligible(ticket.kind, ticket.node, ticket.vmid);
    _mutating = true;
    _prepared = null;
    ProvisionRecord? record;
    var posted = false;
    try {
      await _revalidate(ticket);
      _eligible(ticket.kind, ticket.node, ticket.vmid);
      final random = Random.secure();
      record = ProvisionRecord(
        id: 'prov-${List.generate(16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0')).join()}',
        connectionId: ref.read(companionProvider).activeProfile!.id,
        node: ticket.node,
        kind: ticket.kind,
        vmid: ticket.vmid,
        name: ticket.name,
        serverName: ticket.serverName,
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
            'Resolve existing creation records before adding another.',
          );
        }
        history.removeAt(removable);
      }
      _set(records: List.unmodifiable([record, ...history]), busy: true);
      // Durable reservation before the POST. A lost response can no longer be
      // mistaken for "nothing happened".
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
      _eligible(ticket.kind, ticket.node, ticket.vmid, ownRecord: record.id);
      await checkUpstreamNode(ref, record.connectionId, ticket.node);
      _eligible(ticket.kind, ticket.node, ticket.vmid, ownRecord: record.id);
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
            body: ticket.payload,
          );
      final task = ProvisioningParser.createTaskId(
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
              'The server accepted the creation request. The guest is not verified until its task reports stopped/OK and its configuration reads back.',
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
              ? 'The creation request was not submitted. Review the connection and try again.'
              : denied
              ? 'The server rejected this creation. Review the sign-in’s permissions; Proxmie never changes ACLs.'
              : 'The request may have reached the server. Proxmie will not resend it. Check the node’s tasks and the VM/LXC list in Proxmox before trying again.',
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

  bool _canCheck(ProvisionRecord record) {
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
      final phase = ProvisioningParser.taskStatus(data, record);
      final now = ref.read(inventoryClockProvider)();
      final expired =
          phase == OperationPhase.running &&
          now.difference(record.submittedAt) > trackFor;
      _replace(
        record.copyWith(
          phase: expired ? OperationPhase.uncertain : phase,
          checkedAt: now,
          message: expired
              ? 'This creation task is taking longer than expected. Check its status in Proxmox; Proxmie will not resend it.'
              : phase == OperationPhase.failed
              ? 'The server task reported an error. Check the node’s task log in Proxmox; Proxmox may have created a partial guest.'
              : phase == OperationPhase.succeeded
              ? 'The server task completed. Confirm the VM or LXC reads back before relying on it.'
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
                'Task status could not be confirmed. The server may still be creating this guest. Reconnect and check; the request is never resent.',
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
            'You marked this creation reviewed in Proxmox. Proxmie did not verify the guest.',
      ),
    );
    await _save();
  }

  /// Forgets local tracking only. Server resources are never touched.
  Future<bool> forgetConnection(String connectionId) async {
    if (!state.ready) {
      await restore();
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
