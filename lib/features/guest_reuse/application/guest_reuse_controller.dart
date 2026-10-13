import 'package:proxmie/i18n/strings.g.dart';
import 'dart:async';
import 'dart:math';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/provisioning/data/provisioning_parser.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/application/upstream_runs.dart';
import '../data/guest_reuse_store.dart';
import '../data/guest_reuse_transport.dart';
import '../domain/cloud_init_preset.dart';
import '../domain/guest_clone.dart';

final guestReuseStoreProvider = Provider<GuestReuseStore>(
  (ref) => SecureGuestReuseStore(),
);
final guestReuseProvider =
    NotifierProvider<GuestReuseController, GuestReuseState>(
      GuestReuseController.new,
    );

class GuestReuseState {
  const GuestReuseState({
    this.data = const GuestReuseData(),
    this.ready = false,
    this.busy = false,
    this.failure,
  });
  final GuestReuseData data;
  final bool ready, busy;
  final ConnectionFailure? failure;
}

class GuestReuseController extends Notifier<GuestReuseState> {
  bool _alive = true, _visible = false, _checking = false;
  int _generation = 0;
  final _cancellations = <CancelToken>{};
  final _removed = <String>{};
  PreparedClone? _prepared;
  Timer? _timer;
  @override
  GuestReuseState build() {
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
    return const GuestReuseState();
  }

  static String randomId(String prefix) {
    final random = Random.secure();
    return '$prefix-${List.generate(16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0')).join()}';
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
    GuestReuseData? data,
    bool? ready,
    bool? busy,
    ConnectionFailure? failure,
  }) {
    if (_alive) {
      state = GuestReuseState(
        data: data ?? state.data,
        ready: ready ?? state.ready,
        busy: busy ?? state.busy,
        failure: failure,
      );
    }
  }

  Future<void> restore() async {
    if (!_alive || state.busy || _checking) return;
    try {
      final data = await ref.read(guestReuseStoreProvider).load();
      if (!_alive) return;
      _set(
        data: GuestReuseData(
          records: data.records
              .where((r) => !_removed.contains(r.request.source.connectionId))
              .toList(),
          presets: data.presets
              .where((p) => !_removed.contains(p.connectionId))
              .toList(),
        ),
        ready: true,
      );
      _schedule();
    } catch (_) {
      _set(ready: false, failure: SecureGuestReuseStore.failure);
    }
  }

  Future<bool> _save() async {
    if (!_alive) return false;
    try {
      await ref.read(guestReuseStoreProvider).save(state.data);
      return _alive;
    } catch (_) {
      _set(ready: false, failure: SecureGuestReuseStore.failure);
      return false;
    }
  }

  void _replace(CloneRecord r) => _set(
    data: GuestReuseData(
      presets: state.data.presets,
      records: List.unmodifiable(
        state.data.records.map((e) => e.id == r.id ? r : e),
      ),
    ),
  );
  ConnectionVerification _verification(String id) {
    final live = ref.read(liveConnectionProvider),
        profile = ref.read(companionProvider).activeProfile;
    if (!_alive ||
        !_visible ||
        _removed.contains(id) ||
        !live.connected ||
        live.saved?.id != id ||
        profile?.id != id) {
      throw ConnectionFailure(
        ConnectionProblem.cancelled,
        t.guestReuse.reconnect,
      );
    }
    return live.verification!;
  }

  Future<T> _request<T>(
    String id,
    Future<T> Function(
      GuestReuseTransport,
      ServerAddress,
      RequestAuthentication,
      CertificateDetails,
      CancelToken,
    )
    work,
  ) async {
    final v = _verification(id), generation = _generation;
    final transport = ref.read(proxmoxClientProvider).transport;
    if (transport is! GuestReuseTransport) {
      throw ConnectionFailure(
        ConnectionProblem.unsupported,
        t.guestReuse.unsupportedPlatform,
      );
    }
    final auth = await ref
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(v);
    if (generation != _generation) throw reuseInvalid;
    final cancellation = CancelToken();
    _cancellations.add(cancellation);
    try {
      final value = await work(
        transport as GuestReuseTransport,
        ServerAddress.parse(v.activeUrl),
        auth,
        v.certificate,
        cancellation,
      );
      if (generation != _generation || !identical(v, _verification(id))) {
        throw reuseInvalid;
      }
      return value;
    } finally {
      _cancellations.remove(cancellation);
    }
  }

  Future<CloneInspection> inspect(
    CloneRequest request, {
    bool cloudInit = false,
  }) async => CloneInspection.parse(
    request,
    await _request(
      request.source.connectionId,
      (t, a, s, c, x) => t.inspectClone(a, s, c, x, request),
    ),
    cloudInit: cloudInit,
  );

  Future<int> suggestId(GuestTarget source) async => ProvisioningParser.nextId(
    await _request(
      source.connectionId,
      (t, a, s, c, x) =>
          ref.read(proxmoxClientProvider).transport.nextId(a, s, c, x),
    ),
  );

  void _guard(CloneRequest request) {
    final id = request.source.connectionId;
    _verification(id);
    final inventory = ref.read(liveInventoryProvider);
    if (!state.ready ||
        state.busy ||
        _checking ||
        state.data.records.any(
          (r) => r.request.source.connectionId == id && r.blocks,
        ) ||
        !inventory.fresh ||
        inventory.snapshot?.connectionId != id ||
        inventory.snapshot?.sourceUrl != _verification(id).activeUrl ||
        !inventory.snapshot!.guests.any(
          (g) => GuestTarget.fromGuest(g) == request.source,
        ) ||
        inventory.snapshot!.guests.any((g) => g.id == request.newId) ||
        ref.read(operationsProvider).busy ||
        ref
            .read(operationsProvider)
            .entries
            .any((e) => e.target.connectionId == id && e.blocksTarget) ||
        ref.read(guestManagementProvider).busy ||
        ref
            .read(guestManagementProvider)
            .entries
            .any((e) => e.target.connectionId == id && e.blocks) ||
        ref.read(provisioningProvider).busy ||
        ref
            .read(provisioningProvider)
            .records
            .any((e) => e.connectionId == id && e.blocks) ||
        !ref.read(operationsProvider).ready ||
        !ref.read(guestManagementProvider).ready ||
        !ref.read(provisioningProvider).ready) {
      throw ConnectionFailure(
        ConnectionProblem.response,
        t.guestReuse.existingOperation,
      );
    }
  }

  Future<void> _installationGuard(CloneRequest request) async {
    await ref.read(upstreamRunsProvider.notifier).load();
    final records = await ref.read(installationStoreProvider).load();
    if (records.any(
          (r) => r.connectionId == request.source.connectionId && r.blocks,
        ) ||
        (ref.exists(upstreamRunsProvider) &&
            ref
                .read(upstreamRunsProvider)
                .records
                .any(
                  (r) =>
                      r.target.connectionId == request.source.connectionId &&
                      !r.reviewed,
                ))) {
      throw ConnectionFailure(
        ConnectionProblem.response,
        t.guestReuse.existingInstallation,
      );
    }
  }

  Future<PreparedClone> prepare(
    CloneRequest request, {
    CloudInitPreset? preset,
  }) async {
    request.validate();
    if (!ref.read(operationsProvider).ready) {
      await ref.read(operationsProvider.notifier).restore();
    }
    if (!ref.read(guestManagementProvider).ready) {
      await ref.read(guestManagementProvider.notifier).restore();
    }
    if (!ref.read(provisioningProvider).ready) {
      await ref.read(provisioningProvider.notifier).restore();
    }
    _guard(request);
    _prepared = null;
    _set(busy: true);
    final generation = _generation;
    try {
      if (preset != null &&
          preset.connectionId != request.source.connectionId) {
        throw reuseInvalid;
      }
      final cloudInit = preset?.configuration ?? const <String, String>{};
      await _installationGuard(request);
      final inspection = await inspect(request, cloudInit: preset != null);
      if (generation != _generation) throw reuseInvalid;
      final selected = inspection.selected;
      final id = randomId('reuse');
      final record = CloneRecord(
        id: id,
        request: request,
        sourceName: inspection.source.name,
        description:
            'Created by Proxmie from ${request.source.kind.shortLabel} ${request.source.id}. Reference: $id',
        digest: inspection.source.digest,
        fingerprint: _verification(
          request.source.connectionId,
        ).certificate.fingerprint,
        route: _verification(request.source.connectionId).activeUrl,
        submittedAt: DateTime.now(),
        phase: OperationPhase.uncertain,
        stage: CloneStage.cloning,
        sourceDisks: inspection.disks,
        sizes: inspection.sizes,
        expected: Map.unmodifiable({
          for (final key in [
            'cores',
            'memory',
            'sockets',
            ...selected.keys.where((k) => RegExp(r'^net\d+$').hasMatch(k)),
          ])
            if (selected[key] != null) key: selected[key],
        }),
        cloudInit: cloudInit,
      );
      return _prepared = PreparedClone(
        record,
        inspection,
        _verification(request.source.connectionId),
        DateTime.now(),
      );
    } finally {
      _set(busy: false);
    }
  }

  Future<void> submit(PreparedClone ticket) async {
    final request = ticket.record.request;
    _guard(request);
    if (!identical(ticket, _prepared) ||
        DateTime.now().difference(ticket.createdAt) >
            const Duration(seconds: 60) ||
        !identical(
          ticket.verification,
          _verification(request.source.connectionId),
        )) {
      throw reuseInvalid;
    }
    _prepared = null;
    _set(busy: true);
    var reserved = false, sent = false;
    final record = ticket.record;
    try {
      await _installationGuard(request);
      final fresh = await inspect(
        request,
        cloudInit: record.cloudInit.isNotEmpty,
      );
      if (fresh.source.digest != record.digest ||
          fresh.source.name != record.sourceName ||
          fresh.source.status['status'] !=
              ticket.inspection.source.status['status'] ||
          !cloneValuesEqual(fresh.disks, record.sourceDisks) ||
          !cloneValuesEqual(fresh.sizes, record.sizes) ||
          !cloneValuesEqual(fresh.selected, ticket.inspection.selected) ||
          !identical(
            ticket.verification,
            _verification(request.source.connectionId),
          )) {
        throw reuseInvalid;
      }
      final records = state.data.records.toList();
      if (records.length >= 50) {
        final index = records.lastIndexWhere((r) => !r.blocks);
        if (index < 0) throw reuseInvalid;
        records.removeAt(index);
      }
      _set(
        data: GuestReuseData(
          presets: state.data.presets,
          records: List.unmodifiable([record, ...records]),
        ),
      );
      reserved = true;
      if (!await _save()) return;
      if (!identical(
        ticket.verification,
        _verification(request.source.connectionId),
      )) {
        throw reuseInvalid;
      }
      sent = true;
      final raw = await _request(
        request.source.connectionId,
        (t, a, s, c, x) =>
            t.cloneGuest(a, s, c, x, request, record.description),
      );
      final task = record.validateTask(raw);
      _replace(record.copy(phase: OperationPhase.accepted, taskId: task));
      await _save();
    } catch (e) {
      if (reserved) {
        final denied =
            e is ConnectionFailure &&
            {
              ConnectionProblem.permission,
              ConnectionProblem.authentication,
            }.contains(e.problem);
        _replace(
          record.copy(
            phase: !sent || denied
                ? OperationPhase.rejected
                : OperationPhase.uncertain,
          ),
        );
        await _save();
      } else {
        rethrow;
      }
    } finally {
      _set(busy: false, failure: state.failure);
      _schedule();
    }
  }

  void _schedule() {
    _timer?.cancel();
    if (!_alive || !_visible || !state.ready || state.busy || _checking) return;
    final live = ref.read(liveConnectionProvider);
    final id = ref.read(companionProvider).activeProfile?.id;
    final pending = state.data.records.where(
      (r) =>
          r.request.source.connectionId == id &&
          {OperationPhase.accepted, OperationPhase.running}.contains(r.phase) &&
          live.connected &&
          live.verification?.activeUrl == r.route &&
          live.verification?.certificate.fingerprint == r.fingerprint,
    );
    if (pending.isNotEmpty) {
      _timer = Timer(const Duration(seconds: 3), () => check(pending.first.id));
    }
  }

  Future<GuestConfiguration> _destination(CloneRecord r) async {
    final config = await ref
        .read(guestManagementProvider.notifier)
        .read(r.request.destination);
    if (config.name != r.request.name ||
        config.config['description'] is! String ||
        (config.config['description'] as String).trim() != r.description ||
        config.template ||
        config.locked ||
        config.status['status'] != 'stopped') {
      throw reuseInvalid;
    }
    final disks = CloneInspection.volumeDisks(
      r.request.source.kind,
      config.config,
    );
    final sizes = CloneInspection.diskSizes(
      r.request.source.kind,
      config.config,
    );
    if (disks.length != r.sourceDisks.length ||
        r.sourceDisks.keys.any(
          (k) =>
              disks[k] == null ||
              disks[k] == r.sourceDisks[k] ||
              sizes[k] == null ||
              sizes[k]! < r.sizes[k]! ||
              (r.request.full &&
                  !disks[k]!.startsWith('${r.request.storage}:')),
        )) {
      throw reuseInvalid;
    }
    for (final key in r.expected.keys.where((k) => !k.startsWith('net'))) {
      if (config.config[key].toString() != r.expected[key].toString()) {
        throw reuseInvalid;
      }
    }
    for (final key in r.expected.keys.where((k) => k.startsWith('net'))) {
      final old = r.expected[key].toString(),
          current = config.config[key].toString();
      String normalize(String net) =>
          (net
                  .split(',')
                  .where((s) => !s.startsWith('hwaddr='))
                  .map(
                    (s) => s.replaceAll(
                      RegExp(r'(?:[a-fA-F0-9]{2}:){5}[a-fA-F0-9]{2}'),
                      '<mac>',
                    ),
                  )
                  .toList()
                ..sort())
              .join(',');
      if (normalize(old) != normalize(current)) throw reuseInvalid;
      final mac = RegExp(
        r'(?:[a-fA-F0-9]{2}:){5}[a-fA-F0-9]{2}',
      ).firstMatch(old)?[0];
      if (mac != null && current.toLowerCase().contains(mac.toLowerCase())) {
        throw reuseInvalid;
      }
    }
    return config;
  }

  static bool _matchesConfiguration(CloneRecord r, GuestConfiguration config) {
    if (config.config['onboot'] != 0 &&
        config.config['onboot'] != false &&
        config.config['onboot'] != null) {
      return false;
    }
    if (config.pending.isNotEmpty) return false;
    for (final e in r.cloudInit.entries) {
      String value(Object? raw) {
        final s = (raw ?? '').toString();
        if (e.key == 'sshkeys') {
          try {
            return Uri.decodeComponent(s).trim();
          } catch (_) {
            return s.trim();
          }
        }
        if (e.key == 'ipconfig0') return (s.split(',')..sort()).join(',');
        return s;
      }

      if (value(config.config[e.key]) != value(e.value)) return false;
    }
    if (r.cloudInit.isNotEmpty &&
        (config.config['cipassword'] != null ||
            (r.cloudInit['nameserver'] == null &&
                config.config['nameserver'] != null) ||
            (r.cloudInit['searchdomain'] == null &&
                config.config['searchdomain'] != null))) {
      return false;
    }
    return true;
  }

  Future<void> check(String id) async {
    if (!_alive || _checking || state.busy || !state.ready) return;
    final record = state.data.records.where((r) => r.id == id).firstOrNull;
    if (record == null || !record.blocks || record.taskId == null) return;
    final v = _verification(record.request.source.connectionId);
    if (v.activeUrl != record.route ||
        v.certificate.fingerprint != record.fingerprint) {
      throw reuseInvalid;
    }
    _checking = true;
    var current = record;
    final generation = _generation;
    try {
      if (current.stage == CloneStage.cloning) {
        final auth = await ref
            .read(liveConnectionProvider.notifier)
            .authenticationForRequest(v);
        if (generation != _generation) return;
        final cancel = CancelToken();
        _cancellations.add(cancel);
        Object? raw;
        try {
          raw = await ref
              .read(proxmoxClientProvider)
              .transport
              .nodeTaskStatus(
                ServerAddress.parse(v.activeUrl),
                auth,
                v.certificate,
                cancel,
                node: record.request.source.node,
                taskId: current.taskId!,
              );
        } finally {
          _cancellations.remove(cancel);
        }
        if (generation != _generation) return;
        if (raw is! Map ||
            raw['upid'] != current.taskId ||
            raw['node'] != record.request.source.node ||
            raw['type'] != current.taskType ||
            raw['id'].toString() != '${record.request.source.id}') {
          throw reuseInvalid;
        }
        if (raw['status'] == 'running' && raw['exitstatus'] == null) {
          _replace(current.copy(phase: OperationPhase.running));
          await _save();
          return;
        }
        if (raw['status'] != 'stopped' ||
            raw['exitstatus'] is! String ||
            (raw['exitstatus'] as String).isEmpty) {
          throw reuseInvalid;
        }
        if (raw['exitstatus'] != 'OK') {
          _replace(current.copy(phase: OperationPhase.failed));
          await _save();
          return;
        }
        await _destination(current);
        current = current.copy(
          stage: CloneStage.awaitingConfiguration,
          phase: OperationPhase.accepted,
        );
        _replace(current);
        if (!await _save()) return;
      }
      var config = await _destination(current);
      if (generation != _generation) return;
      if (current.stage == CloneStage.awaitingConfiguration) {
        if (!config.permissions.contains('VM.Config.Options') ||
            (current.cloudInit.isNotEmpty &&
                (!config.permissions.contains('VM.Config.Cloudinit') ||
                    !CloneInspection.supportsCloudInit(
                      current.request.destination,
                      config.config,
                      true,
                    )))) {
          throw reuseInvalid;
        }
        // This reservation is durable before the second mutation. Restoring
        // configuring/uncertain can only read back, never resend the PUT.
        current = current.copy(
          stage: CloneStage.configuring,
          phase: OperationPhase.uncertain,
        );
        _replace(current);
        if (!await _save()) return;
        if (generation != _generation) return;
        final delete = current.cloudInit.isEmpty
            ? <String>[]
            : ['cipassword', 'nameserver', 'searchdomain']
                  .where(
                    (k) =>
                        !current.cloudInit.containsKey(k) &&
                        config.config[k] != null,
                  )
                  .toList();
        final body = <String, Object?>{
          'digest': config.digest,
          'onboot': 0,
          ...current.cloudInit,
          if (delete.isNotEmpty) 'delete': delete.join(','),
        };
        final raw = await _request(
          record.request.source.connectionId,
          (t, a, s, c, x) =>
              t.configureClone(a, s, c, x, current.request.destination, body),
        );
        if (raw != null) throw reuseInvalid;
        current = current.copy(
          stage: CloneStage.verifying,
          phase: OperationPhase.accepted,
        );
        _replace(current);
        if (!await _save()) return;
        config = await _destination(current);
      }
      if (generation != _generation) return;
      final matched = _matchesConfiguration(current, config);
      _replace(
        current.copy(
          phase: matched ? OperationPhase.succeeded : OperationPhase.uncertain,
        ),
      );
      await _save();
      unawaited(ref.read(liveInventoryProvider.notifier).refresh());
    } catch (_) {
      if (_alive && generation == _generation) {
        _replace(current.copy(phase: OperationPhase.uncertain));
        await _save();
      }
    } finally {
      _checking = false;
      _schedule();
    }
  }

  Future<void> savePreset(CloudInitPreset preset) async {
    _verification(preset.connectionId);
    preset.configuration;
    if (!state.ready || state.busy || _checking) throw reuseInvalid;
    if (state.data.presets.any(
      (p) => p.id == preset.id && p.connectionId != preset.connectionId,
    )) {
      throw reuseInvalid;
    }
    CloudInitPreset.fromJson(preset.toJson());
    if (!state.data.presets.any((p) => p.id == preset.id) &&
        state.data.presets.length >= 30) {
      throw reuseInvalid;
    }
    _set(busy: true);
    _set(
      data: GuestReuseData(
        records: state.data.records,
        presets: List.unmodifiable([
          ...state.data.presets.where((p) => p.id != preset.id),
          preset,
        ]),
      ),
    );
    final saved = await _save();
    _set(busy: false, failure: state.failure);
    if (!saved) throw SecureGuestReuseStore.failure;
  }

  Future<void> deletePreset(String id) async {
    if (!state.ready || state.busy || _checking) return;
    final preset = state.data.presets.where((p) => p.id == id).firstOrNull;
    if (preset == null) return;
    _verification(preset.connectionId);
    _set(
      busy: true,
      data: GuestReuseData(
        records: state.data.records,
        presets: state.data.presets.where((p) => p.id != id).toList(),
      ),
    );
    await _save();
    _set(busy: false, failure: state.failure);
  }

  Future<void> resolve(String id) async {
    if (!state.ready || state.busy || _checking) return;
    final r = state.data.records.where((r) => r.id == id).firstOrNull;
    if (r == null ||
        r.phase != OperationPhase.uncertain ||
        ref.read(companionProvider).activeProfile?.id !=
            r.request.source.connectionId) {
      return;
    }
    _replace(r.copy(phase: OperationPhase.resolved));
    await _save();
  }

  Future<bool> forgetConnection(String id) async {
    if (state.busy || _checking) return false;
    _invalidate();
    if (!state.ready) await restore();
    if (!state.ready) return false;
    _removed.add(id);
    _set(
      data: GuestReuseData(
        records: state.data.records
            .where((r) => r.request.source.connectionId != id)
            .toList(),
        presets: state.data.presets.where((p) => p.connectionId != id).toList(),
      ),
    );
    return _save();
  }
}
