import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/storage.dart';

/// Whitelists metadata from the backup-only storage content read.
class BackupParser {
  int _invalid = 0;
  String? _text(Object? value) =>
      value is String &&
          value.isNotEmpty &&
          value.length <= 1024 &&
          !RegExp(r'[\x00-\x1f\x7f]').hasMatch(value)
      ? value
      : null;
  int? _integer(Object? value, {int maximum = 9007199254740991}) {
    if (value == null) return null;
    final n = value is num
        ? value
        : value is String
        ? num.tryParse(value)
        : null;
    if (n == null ||
        !n.isFinite ||
        n < 0 ||
        n > maximum ||
        n != n.roundToDouble()) {
      _invalid++;
      return null;
    }
    return n.toInt();
  }

  bool? _boolean(Object? value) {
    if (value == null) return null;
    if (value == true || value == 1) return true;
    if (value == false || value == 0) return false;
    _invalid++;
    return null;
  }

  BackupSnapshot parse(
    Object? data, {
    required StorageTarget target,
    required String sourceUrl,
    required DateTime checkedAt,
  }) {
    if (data is! List || !target.valid) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The server did not return a valid backup list. Try refreshing this storage.',
      );
    }
    _invalid = 0;
    var skipped = 0;
    final files = <BackupFile>[];
    final seen = <String>{};
    for (final row in data) {
      if (row is! Map) {
        skipped++;
        continue;
      }
      final volume = _text(row['volid']);
      if (volume == null ||
          !volume.startsWith('${target.storage}:') ||
          volume.length == target.storage.length + 1 ||
          !seen.add(volume) ||
          (row['content'] != null && row['content'] != 'backup')) {
        skipped++;
        continue;
      }
      // Unknown timestamps stay unknown; never infer them from a filename.
      final seconds = _integer(row['ctime'], maximum: 253402300799);
      final guestId = _integer(row['vmid']);
      if (guestId == 0) _invalid++;
      final format = _text(row['format']);
      if (row['format'] != null && format == null) _invalid++;
      files.add(
        BackupFile(
          volumeId: volume,
          guestId: guestId == 0 ? null : guestId,
          createdAt: seconds == null
              ? null
              : DateTime.fromMillisecondsSinceEpoch(
                  seconds * 1000,
                  isUtc: true,
                ),
          size: _integer(row['size']),
          approximateSize: _integer(row['approximate-size']),
          format: format,
          protected: _boolean(row['protected']),
        ),
      );
    }
    files.sort((a, b) {
      final date = (b.createdAt?.millisecondsSinceEpoch ?? -1).compareTo(
        a.createdAt?.millisecondsSinceEpoch ?? -1,
      );
      return date != 0 ? date : a.volumeId.compareTo(b.volumeId);
    });
    return BackupSnapshot(
      target: target,
      sourceUrl: sourceUrl,
      checkedAt: checkedAt,
      files: List.unmodifiable(files),
      skippedRows: skipped,
      invalidFields: _invalid,
    );
  }
}
