import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/storage.dart';

/// The cluster's recent task cache is not a complete backup history. Never
/// copy the user field, task logs, or raw error text from these records.
class BackupActivityParser {
  int _invalid = 0;
  DateTime? _date(Object? value) {
    if (value == null) return null;
    final n = value is num
        ? value
        : value is String
        ? num.tryParse(value)
        : null;
    if (n == null ||
        !n.isFinite ||
        n < 0 ||
        n > 253402300799 ||
        n != n.roundToDouble()) {
      _invalid++;
      return null;
    }
    return DateTime.fromMillisecondsSinceEpoch(n.toInt() * 1000, isUtc: true);
  }

  BackupSnapshot parse(
    Object? data, {
    required StorageTarget target,
    required String sourceUrl,
    required DateTime checkedAt,
  }) {
    if (data is! List) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The server did not return valid recent backup activity. Try refreshing the activity list.',
      );
    }
    _invalid = 0;
    var skipped = 0;
    final activities = <BackupActivity>[];
    final seen = <String>{};
    for (final row in data) {
      if (row is! Map) {
        skipped++;
        continue;
      }
      if (row['type'] != 'vzdump') continue;
      final taskId = row['upid'], node = row['node'];
      if (taskId is! String ||
          !taskId.startsWith('UPID:') ||
          taskId.length > 1024 ||
          RegExp(r'[\x00-\x1f\x7f]').hasMatch(taskId) ||
          node is! String ||
          !StorageTarget.validSegment(node) ||
          !seen.add(taskId)) {
        skipped++;
        continue;
      }
      final start = _date(row['starttime']), end = _date(row['endtime']);
      final invalidOrder = start != null && end != null && end.isBefore(start);
      if (invalidOrder) _invalid++;
      final status = row['status'];
      final outcome = invalidOrder
          ? BackupOutcome.unknown
          : switch (status) {
              'OK' when end != null => BackupOutcome.reportedOk,
              'running' || 'RUNNING' =>
                end == null ? BackupOutcome.running : BackupOutcome.unknown,
              'unexpected status' ||
              'unknown' ||
              'UNKNOWN' => BackupOutcome.unknown,
              String()
                  when RegExp(r'^WARNINGS: [0-9]+$').hasMatch(status) &&
                      end != null =>
                BackupOutcome.reportedWarning,
              String() when status.isNotEmpty && end != null =>
                BackupOutcome.reportedError,
              _ => BackupOutcome.unknown,
            };
      final id = row['id'];
      final parsedId = id is int
          ? id
          : id is String
          ? int.tryParse(id)
          : null;
      activities.add(
        BackupActivity(
          taskId: taskId,
          node: node,
          outcome: outcome,
          guestId:
              parsedId != null && parsedId > 0 && parsedId <= 9007199254740991
              ? parsedId
              : null,
          startedAt: start,
          endedAt: invalidOrder ? null : end,
        ),
      );
    }
    activities.sort(
      (a, b) => (b.startedAt?.millisecondsSinceEpoch ?? -1).compareTo(
        a.startedAt?.millisecondsSinceEpoch ?? -1,
      ),
    );
    return BackupSnapshot(
      target: target,
      sourceUrl: sourceUrl,
      checkedAt: checkedAt,
      files: const [],
      activities: List.unmodifiable(activities),
      skippedRows: skipped,
      invalidFields: _invalid,
    );
  }
}
