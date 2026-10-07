import 'storage.dart';

/// One node whose physical disks are being read. A disk belongs to a host, not
/// to a storage mount: one mount can span several devices.
class DiskTarget {
  const DiskTarget(this.connectionId, this.node);
  final String connectionId, node;
  bool get valid => StorageTarget.validSegment(node);
  @override
  bool operator ==(Object other) =>
      other is DiskTarget &&
      connectionId == other.connectionId &&
      node == other.node;
  @override
  int get hashCode => Object.hash(connectionId, node);
}

/// One physical disk as the node itself reports it. Nothing here is derived
/// from the app's own guesses: a missing field stays missing.
class NodeDisk {
  const NodeDisk({
    required this.device,
    this.vendor,
    this.model,
    this.serial,
    this.size,
    this.type,
    this.used,
    this.health,
  });
  final String device;
  final String? vendor, model, serial, type, used, health;
  final int? size;

  /// A short line for a picker: the device, then what the server said it is.
  String get label => [
    device,
    if (model != null && model!.isNotEmpty) model!,
    if (used != null && used!.isNotEmpty) 'used by $used',
  ].join(' · ');
}

/// One SMART row. Values are the drive's own numbers, kept as reported.
class SmartAttribute {
  const SmartAttribute({
    required this.id,
    required this.name,
    this.value,
    this.worst,
    this.threshold,
    this.raw,
    this.flags,
  });
  final int id;
  final String name;
  final int? value, worst, threshold;
  final String? raw, flags;
}

enum SmartHealth { passed, failing, unknown }

/// One disk's SMART report, read on demand for one device at a time.
class SmartReport {
  const SmartReport({
    required this.device,
    required this.checkedAt,
    required this.health,
    this.type,
    this.attributes = const [],
  });
  final String device;
  final DateTime checkedAt;
  final SmartHealth health;
  final String? type;
  final List<SmartAttribute> attributes;
  String? get healthText => switch (health) {
    SmartHealth.passed => 'PASSED',
    SmartHealth.failing => 'FAILED',
    SmartHealth.unknown => null,
  };
}
