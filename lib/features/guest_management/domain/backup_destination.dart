import 'guest_configuration.dart';

class BackupDestination {
  const BackupDestination(this.storage, this.availableBytes, this.permitted);
  final String storage;
  final int? availableBytes;
  final bool permitted;
  factory BackupDestination.parse(String storage, Object? data) {
    if (data is! Map || data['status'] is! Map || data['permissions'] is! Map) {
      throw managementInvalid;
    }
    final status = data['status'] as Map;
    final raw = (data['permissions'] as Map)['/storage/$storage'];
    final content = status['content'];
    final active = status['active'] == 1 || status['active'] == true;
    final enabled = status['enabled'] == 1 || status['enabled'] == true;
    final free = status['avail'];
    final bytes =
        free is num && free.isFinite && free >= 0 && free <= 9007199254740991
        ? free.toInt()
        : null;
    return BackupDestination(
      storage,
      bytes,
      active &&
          enabled &&
          content is String &&
          content.split(',').contains('backup') &&
          raw is Map &&
          raw.containsKey('Datastore.AllocateSpace') &&
          (bytes == null || bytes > 0),
    );
  }
}
