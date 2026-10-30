import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../domain/provisioning.dart';

/// Whitelists discovery and creation-task responses. Unknown rows are skipped
/// and counted; nothing is silently defaulted.
class ProvisioningParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The server returned incomplete creation information. Re-read the server details before continuing.',
  );
  static const invalidTask = ConnectionFailure(
    ConnectionProblem.response,
    'The creation task could not be read. Check the VM or LXC in Proxmox; Proxmie will not resend the request.',
  );

  static String? _text(Object? value, {int max = 256}) {
    if (value is! String ||
        value.isEmpty ||
        value.length > max ||
        RegExp(r'[\x00-\x1f\x7f]').hasMatch(value)) {
      return null;
    }
    return value;
  }

  static int? _integer(
    Object? value, {
    bool positive = false,
    int max = 9007199254740991,
  }) {
    if (value == null) return null;
    final number = value is num ? value : num.tryParse(value.toString());
    if (number == null ||
        !number.isFinite ||
        number < (positive ? 1 : 0) ||
        number > max ||
        number != number.roundToDouble()) {
      return null;
    }
    return number.toInt();
  }

  static final _segment = RegExp(r'^[A-Za-z0-9][A-Za-z0-9_.-]*$');

  /// `GET /cluster/nextid` returns a small string or number.
  static int nextId(Object? data) {
    final id = _integer(data, positive: true, max: 999999999);
    if (id == null || id < 100) throw invalid;
    return id;
  }

  /// `GET /nodes/{node}/network`.
  static List<NodeLink> networks(Object? data, {required String node}) {
    if (data is! List) throw invalid;
    final links = <NodeLink>[];
    final seen = <String>{};
    for (final row in data) {
      if (row is! Map) continue;
      final iface = _text(row['iface']);
      final type = _text(row['type']);
      if (iface == null ||
          type == null ||
          !_segment.hasMatch(iface) ||
          !{
            'bridge',
            'vnet',
            'bond',
            'eth',
            'OVSBridge',
            'OVSIntPort',
            'OVSBond',
          }.contains(type) ||
          !seen.add(iface)) {
        continue;
      }
      final active = row['active'] == 1 || row['active'] == true;
      if (!{'bridge', 'vnet'}.contains(type)) continue;
      links.add(NodeLink(iface: iface, type: type, active: active));
    }
    links.sort((a, b) => a.iface.compareTo(b.iface));
    return List.unmodifiable(links);
  }

  /// `GET /nodes/{node}/storage/{storage}/content?content=vztmpl|iso`.
  static List<MediaVolume> media(
    Object? data, {
    required String node,
    required String storage,
    required String content,
  }) {
    if (data is! List || !{'vztmpl', 'iso'}.contains(content)) throw invalid;
    final volumes = <MediaVolume>[];
    final seen = <String>{};
    for (final row in data) {
      if (row is! Map) continue;
      final volid = _text(row['volid'], max: 1024);
      if (volid == null ||
          !volid.startsWith('$storage:') ||
          volid.length == storage.length + 1 ||
          !seen.add(volid) ||
          (row['content'] != null && row['content'] != content)) {
        continue;
      }
      volumes.add(
        MediaVolume(
          volid: volid,
          node: node,
          storage: storage,
          content: content,
          size: _integer(row['size']),
          format: _text(row['format']),
        ),
      );
    }
    volumes.sort((a, b) => a.label.compareTo(b.label));
    return List.unmodifiable(volumes);
  }

  /// One create UPID. LXC uses `vzcreate`, a VM uses `qmcreate`.
  static String createTaskId(
    Object? value, {
    required String node,
    required ProvisionKind kind,
    required int vmid,
  }) {
    if (value is! String ||
        value.length > 1024 ||
        RegExp(r'[\x00-\x20\x7f]').hasMatch(value)) {
      throw invalidTask;
    }
    final parts = value.split(':');
    final type = kind == ProvisionKind.vm ? 'qmcreate' : 'vzcreate';
    if (parts.length != 9 ||
        parts[0] != 'UPID' ||
        parts[1] != node ||
        parts[5] != type ||
        parts[6] != '$vmid' ||
        parts[7].isEmpty ||
        parts[8].isNotEmpty ||
        !parts
            .sublist(2, 5)
            .every((v) => RegExp(r'^[A-Fa-f0-9]{8,16}$').hasMatch(v))) {
      throw invalidTask;
    }
    return value;
  }

  /// A create task is terminal only when the server reports a matching
  /// stopped status with a definite exit status.
  static OperationPhase taskStatus(Object? value, ProvisionRecord record) {
    if (value is! Map ||
        value['upid'] != record.taskId ||
        value['node'] != record.node ||
        value['id'].toString() != '${record.vmid}' ||
        value['type'] !=
            (record.kind == ProvisionKind.vm ? 'qmcreate' : 'vzcreate')) {
      throw invalidTask;
    }
    return switch (value['status']) {
      'running' when value['exitstatus'] == null => OperationPhase.running,
      'stopped' when value['exitstatus'] == 'OK' => OperationPhase.succeeded,
      'stopped'
          when value['exitstatus'] is String &&
              (value['exitstatus'] as String).isNotEmpty =>
        OperationPhase.failed,
      _ => throw invalidTask,
    };
  }

  /// Serializes a reviewed draft into the bounded POST body. Every field is
  /// checked here as well as at the transport boundary.
  static Map<String, Object?> lxcPayload({
    required int vmid,
    required String hostname,
    required String template,
    required String storage,
    required int rootfsGiB,
    required int cores,
    required int memoryMiB,
    required int swapMiB,
    required String bridge,
    required String ipv4,
    String? gateway,
    String? nameserver,
    String? rootPassword,
    String? sshKeys,
  }) {
    final name = hostname.trim();
    if (!_validGuestId(vmid) ||
        !_validHostname(name) ||
        !_validVolumeId(template) ||
        !StorageTarget.validSegment(storage) ||
        rootfsGiB < 1 ||
        rootfsGiB > 4096 ||
        cores < 1 ||
        cores > 128 ||
        memoryMiB < 16 ||
        memoryMiB > 1048576 ||
        !_validBridge(bridge)) {
      throw invalid;
    }
    final network = ['name=eth0', 'bridge=$bridge', ipv4];
    if (gateway != null && gateway.trim().isNotEmpty) {
      network.add('gw=${gateway.trim()}');
    }
    return {
      'vmid': vmid,
      'hostname': name,
      'ostemplate': template,
      'storage': storage,
      'rootfs': '$storage:$rootfsGiB',
      'cores': cores,
      'memory': memoryMiB,
      'swap': swapMiB,
      'net0': network.join(','),
      if (nameserver != null && nameserver.trim().isNotEmpty)
        'nameserver': nameserver.trim(),
      if (rootPassword != null && rootPassword.isNotEmpty)
        'password': rootPassword,
      if (sshKeys != null && sshKeys.trim().isNotEmpty)
        'ssh-public-keys': sshKeys.trim(),
      // Explicit, non-negotiable first-wizard defaults.
      'unprivileged': 1,
      'start': 0,
      'onboot': 0,
    };
  }

  static Map<String, Object?> vmPayload({
    required int vmid,
    required String name,
    required String iso,
    required String storage,
    required int diskGiB,
    required int cores,
    required int memoryMiB,
    required String bridge,
    required String osType,
  }) {
    final trimmed = name.trim();
    if (!_validGuestId(vmid) ||
        !_validHostname(trimmed) ||
        iso.isEmpty ||
        iso.length > 1024 ||
        RegExp(r'[\x00-\x1f\x7f]').hasMatch(iso) ||
        !StorageTarget.validSegment(storage) ||
        diskGiB < 1 ||
        diskGiB > 4096 ||
        cores < 1 ||
        cores > 128 ||
        memoryMiB < 128 ||
        memoryMiB > 1048576 ||
        !_validBridge(bridge) ||
        !{'l26', 'l24', 'other'}.contains(osType)) {
      throw invalid;
    }
    return {
      'vmid': vmid,
      'name': trimmed,
      'scsi0': '$storage:$diskGiB,format=raw',
      'ide2': '$iso,media=cdrom',
      'scsihw': 'virtio-scsi-pci',
      'cores': cores,
      'memory': memoryMiB,
      'net0': 'virtio,bridge=$bridge',
      'ostype': osType,
      'bios': 'seabios',
      'boot': 'order=scsi0;ide2',
      'start': 0,
      'onboot': 0,
    };
  }

  /// A `storage:path` volume id. The exact chosen volume is revalidated
  /// against a fresh discovery read immediately before submission.
  static bool _validVolumeId(String value) =>
      value.length <= 1024 &&
      value.contains(':') &&
      !value.endsWith(':') &&
      !RegExp(r'[\x00-\x1f\x7f]').hasMatch(value);

  static bool _validGuestId(int id) => id >= 100 && id <= 999999999;
  static bool _validHostname(String value) =>
      value.isNotEmpty &&
      value.length <= 63 &&
      RegExp(r'^[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?$').hasMatch(value);
  static bool _validBridge(String value) =>
      value.isNotEmpty && value.length <= 64 && _segment.hasMatch(value);
}
