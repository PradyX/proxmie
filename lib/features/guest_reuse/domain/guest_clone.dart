import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';
import 'package:proxmie/features/guest_management/domain/guest_snapshot.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

ConnectionFailure get reuseInvalid =>
    ConnectionFailure(ConnectionProblem.response, t.guestReuse.invalidClone);

/// Proxmox can return nested low-level LXC arrays. Compare values from the
/// independent HTTP reads rather than the identities of the decoded lists.
bool cloneValuesEqual(Object? left, Object? right) {
  if (left is Map && right is Map) {
    return left.length == right.length &&
        left.entries.every(
          (e) =>
              right.containsKey(e.key) &&
              cloneValuesEqual(e.value, right[e.key]),
        );
  }
  if (left is List && right is List) {
    return left.length == right.length &&
        Iterable<int>.generate(
          left.length,
        ).every((i) => cloneValuesEqual(left[i], right[i]));
  }
  return left == right;
}

class CloneRequest {
  const CloneRequest({
    required this.source,
    required this.newId,
    required this.name,
    required this.node,
    required this.full,
    this.storage,
    this.snapshot,
    this.format,
  });
  final GuestTarget source;
  final int newId;
  final String name, node;
  final bool full;
  final String? storage, snapshot, format;
  GuestTarget get destination =>
      GuestTarget(source.connectionId, node, source.kind, newId);
  void validate() {
    if (!source.valid ||
        newId < 100 ||
        newId > 999999999 ||
        newId == source.id ||
        !RegExp(
          r'^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$',
        ).hasMatch(name) ||
        !StorageTarget.validSegment(node) ||
        (full && (storage == null || !StorageTarget.validSegment(storage!))) ||
        (!full && (storage != null || format != null)) ||
        (snapshot != null && !validSnapshotName(snapshot!)) ||
        (format != null &&
            (source.kind != GuestKind.vm ||
                !{'raw', 'qcow2', 'vmdk'}.contains(format)))) {
      throw reuseInvalid;
    }
  }

  Map<String, Object?> payload(String description) {
    validate();
    return Map.unmodifiable({
      'newid': newId,
      source.kind == GuestKind.vm ? 'name' : 'hostname': name,
      'full': full ? 1 : 0,
      'description': description,
      if (node != source.node) 'target': node,
      if (storage != null) 'storage': storage,
      if (snapshot != null) 'snapname': snapshot,
      if (format != null) 'format': format,
    });
  }

  Map<String, Object?> toJson() => {
    'connection': source.connectionId,
    'sourceNode': source.node,
    'kind': source.kind.name,
    'sourceId': source.id,
    'newId': newId,
    'name': name,
    'node': node,
    'full': full,
    'storage': storage,
    'snapshot': snapshot,
    'format': format,
  };
  factory CloneRequest.fromJson(Map data) {
    final r = CloneRequest(
      source: GuestTarget(
        data['connection'] as String,
        data['sourceNode'] as String,
        GuestKind.values.byName(data['kind'] as String),
        data['sourceId'] as int,
      ),
      newId: data['newId'] as int,
      name: data['name'] as String,
      node: data['node'] as String,
      full: data['full'] as bool,
      storage: data['storage'] as String?,
      snapshot: data['snapshot'] as String?,
      format: data['format'] as String?,
    );
    r.validate();
    return r;
  }
}

/// Current source identity is separate from a selected snapshot's settings.
class CloneInspection {
  CloneInspection(this.source, this.selected, this.disks, this.sizes);
  final GuestConfiguration source;
  final Map<String, Object?> selected;
  final Map<String, String> disks;
  final Map<String, int> sizes;
  static bool granted(Map permissions, String path, String name) {
    final row = permissions[path];
    return row is Map &&
        row.containsKey(name) &&
        [0, 1, false, true].contains(row[name]);
  }

  static CloneInspection parse(
    CloneRequest request,
    Object? raw, {
    bool cloudInit = false,
  }) {
    request.validate();
    if (raw is! Map ||
        raw['selected'] is! Map ||
        raw['feature'] is! Map ||
        raw['permissions'] is! Map ||
        raw['stores'] is! Map ||
        raw['nodes'] is! List ||
        raw['freeId'].toString() != '${request.newId}') {
      throw reuseInvalid;
    }
    final source = GuestConfiguration.parse(
      request.source,
      raw['configuration'],
    );
    final selected = Map<String, Object?>.from(raw['selected'] as Map);
    final feature = raw['feature'] as Map;
    final permissions = raw['permissions'] as Map;
    if (source.locked ||
        (!request.full && !source.template) ||
        (request.source.kind == GuestKind.container &&
            source.status['status'] == 'running' &&
            request.snapshot == null)) {
      throw ConnectionFailure(
        ConnectionProblem.unsupported,
        t.guestReuse.unsupportedSource,
      );
    }
    if (![1, true].contains(feature['hasFeature'])) {
      throw ConnectionFailure(
        ConnectionProblem.unsupported,
        t.guestReuse.unsupportedCopy,
      );
    }
    if (selected['snapstate'] != null ||
        !(raw['nodes'] as List).any(
          (r) =>
              r is Map &&
              r['node'] == request.source.node &&
              r['status'] == 'online',
        ) ||
        !(raw['nodes'] as List).any(
          (r) =>
              r is Map && r['node'] == request.node && r['status'] == 'online',
        )) {
      throw reuseInvalid;
    }
    if (!granted(
          (raw['configuration'] as Map)['permissions'] as Map,
          '/vms/${request.source.id}',
          'VM.Clone',
        ) ||
        !granted(permissions, '/vms/${request.newId}', 'VM.Allocate') ||
        !granted(permissions, '/vms/${request.newId}', 'VM.Config.Options') ||
        !granted(permissions, '/vms/${request.newId}', 'VM.Audit') ||
        (cloudInit &&
            !granted(
              permissions,
              '/vms/${request.newId}',
              'VM.Config.Cloudinit',
            ))) {
      throw ConnectionFailure(
        ConnectionProblem.permission,
        t.guestReuse.clonePermission,
      );
    }
    final disks = volumeDisks(request.source.kind, selected);
    final sizes = diskSizes(request.source.kind, selected);
    if (disks.isEmpty || disks.keys.any((k) => sizes[k] == null)) {
      throw reuseInvalid;
    }
    if (cloudInit &&
        !supportsCloudInit(request.source, selected, source.template)) {
      throw ConnectionFailure(
        ConnectionProblem.unsupported,
        t.guestReuse.unsupportedPreset,
      );
    }
    final storageIds = <String>{
      for (final volume in disks.values) volume.split(':').first,
    };
    // VM cloud-init drives and ISO references are also checked for visibility,
    // permissions and sharing when the destination is another node.
    for (final e in selected.entries) {
      if (e.value is String &&
          RegExp(r'^(?:scsi|ide|sata|virtio)\d+$').hasMatch(e.key)) {
        final vol = (e.value as String).split(',').first;
        if (vol != 'none' && vol != 'cdrom' && vol.contains(':')) {
          storageIds.add(vol.split(':').first);
        }
      }
      if (RegExp(r'^net\d+$').hasMatch(e.key)) {
        final bridge = RegExp(
          r'(?:^|,)bridge=([^,]+)',
        ).firstMatch(e.value.toString())?[1];
        if (bridge == null ||
            !StorageTarget.validSegment(bridge) ||
            !granted(
              permissions,
              '/sdn/zones/localnetwork/$bridge',
              'SDN.Use',
            )) {
          throw ConnectionFailure(
            ConnectionProblem.permission,
            t.guestReuse.bridgePermission,
          );
        }
      }
    }
    if (request.storage != null) storageIds.add(request.storage!);
    final stores = raw['stores'] as Map;
    final requiredBytes = sizes.values.fold<int>(0, (a, b) => a + b);
    for (final id in storageIds) {
      final store = stores[id];
      if (store is! Map ||
          store['config'] is! Map ||
          store['sourceStatus'] is! Map ||
          store['targetStatus'] is! Map) {
        throw reuseInvalid;
      }
      final config = store['config'] as Map;
      final from = store['sourceStatus'] as Map;
      final to = store['targetStatus'] as Map;
      if (![1, true].contains(from['active']) ||
          ![1, true].contains(to['active']) ||
          ![1, true].contains(from['enabled']) ||
          ![1, true].contains(to['enabled']) ||
          (request.node != request.source.node &&
              ![1, true].contains(config['shared']))) {
        throw ConnectionFailure(
          ConnectionProblem.unsupported,
          t.guestReuse.sharedStorageRequired,
        );
      }
      final usedForDisks = request.full
          ? id == request.storage
          : disks.values.any((v) => v.startsWith('$id:'));
      if (usedForDisks) {
        final content = (to['content'] ?? config['content']).toString().split(
          ',',
        );
        final free = num.tryParse(to['avail'].toString());
        if (!content.contains(
              request.source.kind == GuestKind.vm ? 'images' : 'rootdir',
            ) ||
            free == null ||
            !free.isFinite ||
            free < (request.full ? requiredBytes : 1048576) ||
            !granted(permissions, '/storage/$id', 'Datastore.AllocateSpace')) {
          throw ConnectionFailure(
            ConnectionProblem.permission,
            t.guestReuse.capacityRequired,
          );
        }
      }
    }
    return CloneInspection(
      source,
      Map.unmodifiable(selected),
      Map.unmodifiable(disks),
      Map.unmodifiable(sizes),
    );
  }

  static Map<String, String> volumeDisks(
    GuestKind kind,
    Map<String, Object?> config,
  ) {
    final result = <String, String>{};
    for (final e in config.entries) {
      if (!(kind == GuestKind.vm
              ? RegExp(r'^(scsi|virtio|sata|ide|efidisk|tpmstate)\d+$')
              : RegExp(r'^(rootfs|mp\d+)$'))
          .hasMatch(e.key)) {
        continue;
      }
      if (e.value is! String) throw reuseInvalid;
      final value = e.value as String;
      if (value.contains('media=cdrom') || value.contains('cloudinit')) {
        continue;
      }
      final volume = value.split(',').first;
      if (!volume.contains(':') ||
          !StorageTarget.validSegment(volume.split(':').first)) {
        throw ConnectionFailure(
          ConnectionProblem.unsupported,
          t.guestReuse.unsupportedDisk,
        );
      }
      result[e.key] = volume;
    }
    return result;
  }

  static Map<String, int> diskSizes(
    GuestKind kind,
    Map<String, Object?> config,
  ) {
    final disks = volumeDisks(kind, config);
    final result = <String, int>{};
    for (final key in disks.keys) {
      final match = RegExp(
        r'(?:^|,)size=(\d+(?:\.\d+)?)([KMGT])(?:,|$)',
      ).firstMatch(config[key].toString());
      if (match == null) continue;
      final size =
          double.parse(match[1]!) *
          {
            'K': 1024,
            'M': 1048576,
            'G': 1073741824,
            'T': 1099511627776,
          }[match[2]]!;
      if (!size.isFinite || size <= 0 || size > 9007199254740991) {
        throw reuseInvalid;
      }
      result[key] = size.ceil();
    }
    return result;
  }

  static bool supportsCloudInit(
    GuestTarget target,
    Map<String, Object?> config,
    bool template,
  ) =>
      target.kind == GuestKind.vm &&
      template &&
      config['ostype'] == 'l26' &&
      (config['cicustom'] == null || config['cicustom'] == '') &&
      config['net0'] is String &&
      !config.keys.any(
        (k) => RegExp(r'^(net|ipconfig)[1-9]\d*$').hasMatch(k),
      ) &&
      config.entries.any(
        (e) =>
            RegExp(r'^(ide|scsi|sata)\d+$').hasMatch(e.key) &&
            e.value.toString().contains('cloudinit'),
      );
}

enum CloneStage { cloning, awaitingConfiguration, configuring, verifying }

class CloneRecord {
  const CloneRecord({
    required this.id,
    required this.request,
    required this.sourceName,
    required this.description,
    required this.digest,
    required this.fingerprint,
    required this.route,
    required this.submittedAt,
    required this.phase,
    required this.stage,
    required this.sourceDisks,
    required this.sizes,
    required this.expected,
    this.cloudInit = const {},
    this.taskId,
  });
  final String id, sourceName, description, digest, fingerprint, route;
  final CloneRequest request;
  final DateTime submittedAt;
  final OperationPhase phase;
  final CloneStage stage;
  final Map<String, String> sourceDisks;
  final Map<String, int> sizes;
  final Map<String, Object?> expected;
  final Map<String, String> cloudInit;
  final String? taskId;
  bool get blocks => {
    OperationPhase.submitting,
    OperationPhase.accepted,
    OperationPhase.running,
    OperationPhase.uncertain,
  }.contains(phase);
  CloneRecord copy({
    OperationPhase? phase,
    CloneStage? stage,
    String? taskId,
  }) => CloneRecord(
    id: id,
    request: request,
    sourceName: sourceName,
    description: description,
    digest: digest,
    fingerprint: fingerprint,
    route: route,
    submittedAt: submittedAt,
    phase: phase ?? this.phase,
    stage: stage ?? this.stage,
    sourceDisks: sourceDisks,
    sizes: sizes,
    expected: expected,
    cloudInit: cloudInit,
    taskId: taskId ?? this.taskId,
  );
  String get taskType =>
      request.source.kind == GuestKind.vm ? 'qmclone' : 'vzclone';
  String validateTask(Object? raw) {
    if (raw is! String ||
        raw.length > 1024 ||
        RegExp(r'[\x00-\x20\x7f/]').hasMatch(raw)) {
      throw reuseInvalid;
    }
    final p = raw.split(':');
    // Proxmox's clone worker UPID identifies the SOURCE, not the new ID.
    if (p.length != 9 ||
        p[0] != 'UPID' ||
        p[1] != request.source.node ||
        p[5] != taskType ||
        p[6] != '${request.source.id}' ||
        p[7].isEmpty ||
        p[8].isNotEmpty ||
        !p
            .sublist(2, 5)
            .every((s) => RegExp(r'^[a-fA-F0-9]{8,16}$').hasMatch(s))) {
      throw reuseInvalid;
    }
    return raw;
  }
}

class PreparedClone {
  const PreparedClone(
    this.record,
    this.inspection,
    this.verification,
    this.createdAt,
  );
  final CloneRecord record;
  final CloneInspection inspection;
  final ConnectionVerification verification;
  final DateTime createdAt;
}
