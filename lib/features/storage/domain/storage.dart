enum StorageStatus { available, unavailable, unknown }

/// A configured storage as seen on one node. Shared mounts are not summed.
class StorageMount {
  const StorageMount({
    required this.target,
    required this.status,
    this.backend,
    this.content = const {},
    this.shared,
    this.used,
    this.total,
  });
  final StorageTarget target;
  final StorageStatus status;
  final String? backend;
  final Set<String> content;
  final bool? shared;
  final int? used, total;
  bool get supportsBackups => content.contains('backup');
  double? get fraction => used != null && total != null ? used! / total! : null;
  int? get free =>
      used != null && total != null && used! <= total! ? total! - used! : null;
}

class StorageTarget {
  const StorageTarget(this.connectionId, this.node, this.storage);
  final String connectionId, node, storage;
  String get route => '/home/storage/$node/$storage';
  bool get valid => validSegment(node) && validSegment(storage);
  static bool validSegment(String value) =>
      value.length <= 256 &&
      RegExp(r'^[A-Za-z0-9][A-Za-z0-9_.-]*$').hasMatch(value);
  @override
  bool operator ==(Object other) =>
      other is StorageTarget &&
      connectionId == other.connectionId &&
      node == other.node &&
      storage == other.storage;
  @override
  int get hashCode => Object.hash(connectionId, node, storage);
}

class BackupFile {
  const BackupFile({
    required this.volumeId,
    this.guestId,
    this.createdAt,
    this.size,
    this.approximateSize,
    this.format,
    this.protected,
  });
  final String volumeId;
  final int? guestId, size, approximateSize;
  final DateTime? createdAt;
  final String? format;
  final bool? protected;
  String get name => volumeId.substring(volumeId.indexOf(':') + 1);
}

class BackupSnapshot {
  const BackupSnapshot({
    required this.target,
    required this.sourceUrl,
    required this.checkedAt,
    required this.files,
    this.activities = const [],
    this.skippedRows = 0,
    this.invalidFields = 0,
  });
  final StorageTarget target;
  final String sourceUrl;
  final DateTime checkedAt;
  final List<BackupFile> files;

  /// Recent server-wide records, separate from the selected mount's files.
  final List<BackupActivity> activities;
  final int skippedRows, invalidFields;
  bool get partial => skippedRows > 0 || invalidFields > 0;
}

enum BackupOutcome {
  reportedOk,
  reportedWarning,
  reportedError,
  running,
  unknown,
}

class BackupActivity {
  const BackupActivity({
    required this.taskId,
    required this.node,
    required this.outcome,
    this.guestId,
    this.startedAt,
    this.endedAt,
  });
  final String taskId, node;
  final BackupOutcome outcome;
  final int? guestId;
  final DateTime? startedAt, endedAt;
}
