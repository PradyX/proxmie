import 'dart:async';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/platform/platform_capabilities.dart';
import '../../companion/presentation/companion_controller.dart';
import '../../connections/application/live_connection_controller.dart';
import '../../connections/domain/live_connection.dart';
import '../../console/application/console_controller.dart';
import '../../inventory/application/live_inventory_controller.dart';
import '../../inventory/domain/live_inventory.dart';
import '../../operations/application/operation_controller.dart';
import '../../provisioning/application/provisioning_controller.dart';
import '../../storage/domain/storage.dart';
import '../data/installation_runner.dart';
import '../data/installation_store.dart';
import '../data/node_shell.dart';
import '../data/expanded_installation_runner.dart';
import '../domain/installation.dart';
import '../domain/script_catalog.dart';
import 'catalog_controller.dart';
import 'upstream_runs.dart';

typedef InstallationShellOpener =
    Future<InstallationShell> Function(
      ConnectionVerification verification,
      RequestAuthentication authentication,
      String node,
    );
final installationShellOpenerProvider = Provider<InstallationShellOpener>(
  (ref) => (verification, authentication, node) async {
    final transport = ref.read(proxmoxClientProvider).transport;
    if (transport is! NodeShellTransport) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'The internal node shell is unavailable on this platform.',
      );
    }
    return NodeShell.open(
      transport: transport as NodeShellTransport,
      sockets: ref.read(consoleSocketFactoryProvider),
      verification: verification,
      authentication: authentication,
      node: node,
    );
  },
);
final installationsProvider =
    StateNotifierProvider<InstallationController, InstallationState>((ref) {
      final controller = InstallationController(ref);
      ref.listen(
        liveConnectionProvider,
        (_, _) => controller.connectionChanged(),
      );
      ref.listen(
        companionProvider.select((s) => s.activeProfile?.id),
        (_, _) => controller.connectionChanged(),
      );
      unawaited(controller.load());
      return controller;
    });

class InstallationState {
  const InstallationState({
    this.ready = false,
    this.busy = false,
    this.records = const [],
    this.failure,
  });
  final bool ready, busy;
  final List<InstallationRecord> records;
  final ConnectionFailure? failure;
}

class InstallationController extends StateNotifier<InstallationState> {
  InstallationController(this.ref) : super(const InstallationState());
  final Ref ref;
  bool _alive = true, _busy = false;
  int _generation = 0;
  InstallationShell? _shell;
  PreparedInstallation? _prepared;
  Future<void>? _loading;
  final Set<String> _forgotten = {};
  DateTime _now() => ref.read(inventoryClockProvider)();

  Future<void> load() => _loading ??= _load();
  Future<void> _load() async {
    try {
      final records = await ref.read(installationStoreProvider).load();
      if (_alive) state = InstallationState(ready: true, records: records);
    } catch (_) {
      if (_alive) {
        state = const InstallationState(
          failure: SecureInstallationStore.failure,
        );
      }
    }
  }

  @override
  void dispose() {
    _alive = false;
    _generation++;
    unawaited(_shell?.close());
    _shell = null;
    super.dispose();
  }

  void connectionChanged() {
    clearReview();
  }

  void clearReview() {
    _generation++;
    _prepared = null;
    final shell = _shell;
    _shell = null;
    unawaited(shell?.close());
  }

  void _set({
    bool? busy,
    List<InstallationRecord>? records,
    ConnectionFailure? failure,
  }) {
    if (_alive) {
      state = InstallationState(
        ready: state.ready,
        busy: busy ?? state.busy,
        records: records ?? state.records,
        failure: failure,
      );
    }
  }

  static const changed = ConnectionFailure(
    ConnectionProblem.cancelled,
    'The connection or review changed. Prepare a fresh installation review.',
  );
  static void _targetPreflightResult(Object? value) {
    if (value is! Map || value['preflight'] != 'blocked') return;
    final message = switch (value['reason']) {
      'guest-os' => 'This addon needs a Debian 13 LXC.',
      'guest-architecture' => 'This addon needs an amd64 LXC.',
      'existing-glances' =>
        'Glances or its configuration is already present. This adapter only supports a fresh installation and preserves existing setups.',
      'guest-space' =>
        'This LXC needs more than 1 GiB of free disk space before installing Glances.',
      'guest-commands' =>
        'The guest is missing required Debian package, service, or socket tools.',
      'guest-root' =>
        'The guest’s root directory does not match this adapter’s supported layout.',
      _ =>
        'The existing guest could not pass its read-only compatibility check.',
    };
    throw ConnectionFailure(ConnectionProblem.response, message);
  }

  void _current(int generation, ConnectionVerification verification) {
    if (!_alive ||
        generation != _generation ||
        !ref.read(liveConnectionProvider).connected ||
        !identical(
          ref.read(liveConnectionProvider).verification,
          verification,
        )) {
      throw changed;
    }
  }

  ConnectionVerification _eligible(
    InstallationAdapter adapter,
    InstallationSettings settings, {
    String? ownId,
  }) {
    settings.validate();
    if (settings.target != adapter.target) throw InstallationSettings.invalid;
    final live = ref.read(liveConnectionProvider);
    final profile = ref.read(companionProvider).activeProfile;
    final verification = live.verification;
    if (!state.ready) throw state.failure ?? SecureInstallationStore.failure;
    final platform = ref.read(platformCapabilitiesProvider).operatingSystem;
    if (!{'android', 'macos'}.contains(platform)) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'Installation pilots are available on Android and macOS.',
      );
    }
    if (profile == null ||
        live.saved?.id != profile.id ||
        !live.connected ||
        verification == null) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Select and connect the server for this installation.',
      );
    }
    if (live.saved!.authenticationMethod != AuthenticationMethod.password ||
        live.saved!.username != 'root@pam') {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'Use a root@pam password connection for the internal node shell. Enter passwords only in Proxmie.',
      );
    }
    final major = int.tryParse(verification.version.split('.').first);
    if (major != 8 && major != 9) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'These pilot adapters support Proxmox VE 8 and 9.',
      );
    }
    if (!['/', '/nodes', '/nodes/${settings.node}'].any(
      (p) => verification.permissions[p]?.contains('Sys.Console') == true,
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.permission,
        'This sign-in needs Sys.Console on the selected node.',
      );
    }
    final entry = ref.read(scriptCatalogProvider).catalog?.entry(adapter.slug);
    if (entry == null || InstallationAdapters.forEntry(entry) != adapter) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'This adapter revision is unavailable or withdrawn. Refresh and review its details.',
      );
    }
    final inventory = ref.read(liveInventoryProvider),
        snapshot = inventory.snapshot;
    if (!inventory.fresh ||
        !inventory.monitoring ||
        snapshot?.connectionId != profile.id ||
        snapshot?.sourceUrl != verification.activeUrl ||
        _now().difference(snapshot!.checkedAt) >
            ref.read(inventoryRefreshPolicyProvider).freshFor) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Refresh the server inventory before preparing an installation.',
      );
    }
    final nodes = snapshot.nodes.where(
      (n) => n.name == settings.node && n.status == NodeStatus.online,
    );
    final creates = {
      ScriptTarget.createLxc,
      ScriptTarget.createVm,
    }.contains(settings.target);
    if (nodes.length != 1 ||
        (creates && snapshot.guests.any((g) => g.id == settings.vmid))) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Choose an online node and a new, unused guest ID. Existing guests are preserved.',
      );
    }
    final node = nodes.single;
    if (creates &&
        (node.metrics.cpus == null ||
            settings.cores > node.metrics.cpus! ||
            node.metrics.maxMemory == null ||
            node.metrics.memory == null ||
            node.metrics.maxMemory! - node.metrics.memory! <
                (settings.memoryMiB + 256) * 1048576)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The selected node does not report enough free CPU or memory for this plan.',
      );
    }
    final mounts = snapshot.storages.where(
      (s) =>
          s.target.node == settings.node &&
          s.target.storage == settings.storage &&
          s.status == StorageStatus.available &&
          s.content.contains(
            settings.target == ScriptTarget.createVm ? 'images' : 'rootdir',
          ),
    );
    if (creates &&
        (mounts.length != 1 ||
            mounts.single.free == null ||
            mounts.single.free! < (settings.diskGiB + 1) * 1073741824)) {
      throw ConnectionFailure(
        ConnectionProblem.response,
        'Select available ${settings.target == ScriptTarget.createVm ? 'images' : 'rootdir'} storage with space for the disk and a 1 GiB reserve.',
      );
    }
    if (settings.target == ScriptTarget.guestAddon) {
      final guests = snapshot.guests.where(
        (g) =>
            g.id == settings.vmid &&
            g.node == settings.node &&
            g.kind.name == 'container' &&
            g.name == settings.hostname &&
            g.status.name == 'running',
      );
      if (guests.length != 1) throw InstallationSettings.invalid;
    }
    if (state.records.any(
      (r) =>
          r.id != ownId &&
          r.connectionId == profile.id &&
          ((r.settings.vmid == settings.vmid &&
                  r.settings.node == settings.node &&
                  r.blocks) ||
              {
                InstallationPhase.reserved,
                InstallationPhase.running,
                InstallationPhase.uncertain,
              }.contains(r.phase)),
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Reconcile the existing installation before another attempt. No installation is replayed.',
      );
    }
    return verification;
  }

  Future<void> _checkCreationJournal(
    String connectionId,
    int vmid,
    String node,
  ) async {
    await checkUpstreamNode(ref, connectionId, node);
    final reuse = await ref.read(guestReuseStoreProvider).load();
    if (reuse.records.any(
          (r) => r.request.source.connectionId == connectionId && r.blocks,
        ) ||
        (ref.exists(guestReuseProvider) && ref.read(guestReuseProvider).busy)) {
      throw changed;
    }
    final records = await ref.read(provisioningStoreProvider).load();
    if (records.any((r) => r.connectionId == connectionId && r.blocks)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Resolve the existing guest-creation record before installing an app.',
      );
    }
    final operations = await ref.read(operationStoreProvider).load();
    if (operations.any(
      (r) =>
          r.target.connectionId == connectionId &&
          r.target.id == vmid &&
          r.blocksTarget,
    )) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Resolve the existing power operation before changing this guest.',
      );
    }
  }

  Future<Map<String, dynamic>> inspectTarget(
    String node,
    ScriptTarget target, {
    int? vmid,
  }) async {
    if (_busy) throw changed;
    final live = ref.read(liveConnectionProvider);
    final verification = live.verification;
    if (!live.connected ||
        verification == null ||
        live.saved?.username != 'root@pam' ||
        live.saved?.authenticationMethod != AuthenticationMethod.password) {
      throw changed;
    }
    clearReview();
    final generation = _generation;
    _busy = true;
    _set(busy: true);
    InstallationShell? shell;
    try {
      final auth = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      _current(generation, verification);
      shell = await ref.read(installationShellOpenerProvider)(
        verification,
        auth,
        node,
      );
      _current(generation, verification);
      final value = jsonDecode(
        await shell.run(
          ExpandedInstallationRunner.inspect(node, target, vmid: vmid),
        ),
      );
      _current(generation, verification);
      _targetPreflightResult(value);
      if (value is! Map ||
          value['digest'] is! String ||
          !RegExp(r'^[a-f0-9]{64}$').hasMatch(value['digest'] as String)) {
        throw NodeShell.failure;
      }
      return Map<String, dynamic>.from(value);
    } finally {
      await shell?.close();
      _busy = false;
      _set(busy: false);
    }
  }

  Future<PreparedInstallation> prepare(
    InstallationAdapter adapter,
    InstallationSettings settings,
  ) async {
    await load();
    if (_busy) throw changed;
    final verification = _eligible(adapter, settings);
    final saved = ref.read(liveConnectionProvider).saved!;
    _busy = true;
    clearReview();
    _set(busy: true);
    final generation = _generation;
    InstallationShell? opened;
    try {
      await _checkCreationJournal(saved.id, settings.vmid, settings.node);
      _current(generation, verification);
      final authentication = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      _current(generation, verification);
      opened = await ref.read(installationShellOpenerProvider)(
        verification,
        authentication,
        settings.node,
      );
      _current(generation, verification);
      final result = jsonDecode(
        await opened.run(InstallationRunner.preflight(settings)),
      );
      _current(generation, verification);
      _targetPreflightResult(result);
      if (result is! Map ||
          result['preflight'] != 'ok' ||
          result['architecture'] != 'x86_64') {
        throw NodeShell.failure;
      }
      _eligible(adapter, settings);
      final ticket = PreparedInstallation(
        connectionId: saved.id,
        serverName: saved.name,
        verification: verification,
        adapter: adapter,
        settings: settings,
        preparedAt: _now(),
        runnerDigest: InstallationRunner.codeDigest(adapter),
      );
      _shell = opened;
      opened = null;
      _prepared = ticket;
      return ticket;
    } catch (error) {
      final failure = error is ConnectionFailure ? error : NodeShell.failure;
      _set(failure: failure);
      throw failure;
    } finally {
      await opened?.close();
      _busy = false;
      _set(busy: false, failure: state.failure);
    }
  }

  Future<InstallationRecord> submit(PreparedInstallation ticket) async {
    if (_busy ||
        !identical(ticket, _prepared) ||
        _shell == null ||
        _now().difference(ticket.preparedAt) > const Duration(minutes: 2) ||
        ticket.runnerDigest != InstallationRunner.codeDigest(ticket.adapter)) {
      throw changed;
    }
    _eligible(ticket.adapter, ticket.settings);
    final generation = _generation;
    final shell = _shell!;
    _shell = null;
    _prepared = null;
    _busy = true;
    _set(busy: true);
    InstallationRecord? record;
    var submitted = false;
    try {
      await _checkCreationJournal(
        ticket.connectionId,
        ticket.settings.vmid,
        ticket.settings.node,
      );
      _current(generation, ticket.verification);
      final result = jsonDecode(
        await shell.run(InstallationRunner.preflight(ticket.settings)),
      );
      _current(generation, ticket.verification);
      _targetPreflightResult(result);
      if (result is! Map || result['preflight'] != 'ok') {
        throw NodeShell.failure;
      }
      _eligible(ticket.adapter, ticket.settings);
      record = InstallationRecord(
        id: 'install-${NodeShell.nonce()}',
        connectionId: ticket.connectionId,
        fingerprint: ticket.verification.certificate.fingerprint,
        routes: List.unmodifiable([ticket.verification.activeUrl]),
        adapterSlug: ticket.adapter.slug,
        runnerDigest: ticket.runnerDigest,
        settings: ticket.settings,
        submittedAt: _now(),
        phase: InstallationPhase.reserved,
      );
      final retained = state.records.toList();
      if (retained.length >= 50) {
        final index = retained.lastIndexWhere((r) => !r.blocks);
        if (index < 0) throw SecureInstallationStore.failure;
        retained.removeAt(index);
      }
      final reservation = List<InstallationRecord>.unmodifiable([
        record,
        ...retained,
      ]);
      // A verified durable reservation precedes the one and only submission.
      await ref.read(installationStoreProvider).save(reservation);
      _set(records: reservation);
      _current(generation, ticket.verification);
      _eligible(ticket.adapter, ticket.settings, ownId: record.id);
      await checkUpstreamNode(ref, ticket.connectionId, ticket.settings.node);
      _current(generation, ticket.verification);
      submitted = true;
      final response = jsonDecode(
        await shell.run(InstallationRunner.launch(record, ticket.adapter)),
      );
      if (response is! Map || response['accepted'] != true) {
        throw NodeShell.failure;
      }
      record = record.withStatus(InstallationPhase.running, 'preparing');
      await _replace(record);
      return record;
    } catch (error) {
      if (record != null) {
        record = record.withStatus(
          submitted ? InstallationPhase.uncertain : InstallationPhase.reviewed,
          submitted ? 'unverified' : 'reserved',
        );
        await _replace(record);
      }
      final failure = error is ConnectionFailure ? error : NodeShell.failure;
      _set(failure: failure);
      throw failure;
    } finally {
      await shell.close();
      _busy = false;
      _set(busy: false, failure: state.failure);
    }
  }

  Future<void> _replace(InstallationRecord record) async {
    if (_forgotten.contains(record.connectionId) || !_alive) return;
    final records = List<InstallationRecord>.unmodifiable(
      state.records.map((r) => r.id == record.id ? record : r),
    );
    _set(records: records);
    try {
      await ref.read(installationStoreProvider).save(records);
    } catch (_) {
      _set(failure: SecureInstallationStore.failure);
      throw SecureInstallationStore.failure;
    }
  }

  Future<void> reconcile(InstallationRecord record) async {
    if (_busy ||
        !state.ready ||
        !state.records.any((r) => identical(r, record))) {
      return;
    }
    final live = ref.read(liveConnectionProvider),
        verification = ref.read(liveConnectionProvider).verification;
    if (!live.connected ||
        live.saved?.id != record.connectionId ||
        verification == null ||
        verification.certificate.fingerprint != record.fingerprint ||
        !record.routes.contains(verification.activeUrl)) {
      _set(
        failure: const ConnectionFailure(
          ConnectionProblem.cancelled,
          'Reconnect the same saved server and verified endpoint to check this installation.',
        ),
      );
      return;
    }
    _busy = true;
    clearReview();
    _set(busy: true);
    final generation = _generation;
    InstallationShell? shell;
    try {
      final authentication = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      _current(generation, verification);
      shell = await ref.read(installationShellOpenerProvider)(
        verification,
        authentication,
        record.settings.node,
      );
      _current(generation, verification);
      final result = parseStatus(
        jsonDecode(await shell.run(InstallationRunner.status(record))),
        record,
      );
      _current(generation, verification);
      await _replace(result);
      if (result.phase == InstallationPhase.complete) {
        unawaited(ref.read(liveInventoryProvider.notifier).refresh());
      }
    } catch (error) {
      _set(failure: error is ConnectionFailure ? error : NodeShell.failure);
    } finally {
      await shell?.close();
      _busy = false;
      _set(busy: false, failure: state.failure);
    }
  }

  static InstallationRecord parseStatus(
    Object? value,
    InstallationRecord record,
  ) {
    final evidence = switch (record.settings.target) {
      ScriptTarget.createVm => 'appliance',
      ScriptTarget.guestAddon => 'glances-local-server',
      ScriptTarget.host => 'governor-readback',
      _ => null,
    };
    if (value is! Map ||
        value['id'] != record.id ||
        value['settings'] != record.settings.digest ||
        value['code'] != record.runnerDigest ||
        value['vmid'] != record.settings.vmid ||
        !SecureInstallationStore.steps.contains(value['step']) ||
        (value['phase'] == 'complete' &&
            evidence != null &&
            value['evidence'] != evidence)) {
      throw NodeShell.failure;
    }
    final phase = switch (value['phase']) {
      'running' => InstallationPhase.running,
      'failed' => InstallationPhase.failed,
      'uncertain' => InstallationPhase.uncertain,
      'complete'
          when value['verified'] == true && value['step'] == 'complete' =>
        InstallationPhase.complete,
      _ => throw NodeShell.failure,
    };
    return record.withStatus(phase, value['step'] as String);
  }

  Future<void> acknowledge(InstallationRecord record) async {
    if (_busy ||
        !state.ready ||
        record.phase != InstallationPhase.uncertain ||
        !state.records.any((r) => identical(r, record))) {
      return;
    }
    _busy = true;
    try {
      await _replace(
        record.withStatus(InstallationPhase.reviewed, record.step),
      );
    } finally {
      _busy = false;
    }
  }

  Future<bool> forgetConnection(String id) async {
    await load();
    if (_busy || !state.ready) return false;
    clearReview();
    _generation++;
    _forgotten.add(id);
    try {
      final retained = state.records
          .where((r) => r.connectionId != id)
          .toList();
      await ref.read(installationStoreProvider).save(retained);
      _set(records: List.unmodifiable(retained));
      return true;
    } catch (_) {
      _forgotten.remove(id);
      _set(failure: SecureInstallationStore.failure);
      return false;
    }
  }
}
