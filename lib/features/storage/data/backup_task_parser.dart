import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/observed_backup.dart';

/// Whitelists identity, scope, timestamps and a closed result vocabulary.
/// Never retains usernames, exit text or logs.
class BackupTaskParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'Backup task evidence is incomplete. Its outcome and history coverage remain unknown.',
  );
  static DateTime date(Object? v) {
    final n = v is num
        ? v
        : v is String
        ? num.tryParse(v)
        : null;
    if (n == null ||
        !n.isFinite ||
        n != n.roundToDouble() ||
        n < 946684800 ||
        n > 7258118400) {
      throw invalid;
    }
    return DateTime.fromMillisecondsSinceEpoch(n.toInt() * 1000, isUtc: true);
  }

  static ({String node, int? guestId, DateTime start}) identity(Object? v) {
    if (v is! String ||
        v.length > 1024 ||
        RegExp(r'[\x00-\x20\x7f/]').hasMatch(v)) {
      throw invalid;
    }
    final p = v.split(':');
    if (p.length != 9 ||
        p[0] != 'UPID' ||
        !RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$').hasMatch(p[1]) ||
        !p
            .sublist(2, 5)
            .every((s) => RegExp(r'^[a-fA-F0-9]{8,9}$').hasMatch(s)) ||
        p[5] != 'vzdump' ||
        p[7].isEmpty ||
        p[8].isNotEmpty ||
        (p[6].isNotEmpty && !RegExp(r'^[1-9][0-9]{0,8}$').hasMatch(p[6]))) {
      throw invalid;
    }
    return (
      node: p[1],
      guestId: p[6].isEmpty ? null : int.parse(p[6]),
      start: date(int.parse(p[4], radix: 16)),
    );
  }

  static ObservedBackupResult terminal(Object? status) {
    if (status == 'OK') return ObservedBackupResult.succeeded;
    if (status is! String ||
        status.isEmpty ||
        status == 'unexpected status' ||
        {
          'unknown',
          'UNKNOWN',
          'running',
          'RUNNING',
          'stopped',
        }.contains(status)) {
      return ObservedBackupResult.unknown;
    }
    if (RegExp(r'^WARNINGS: [0-9]+$').hasMatch(status)) {
      return ObservedBackupResult.warning;
    }
    return ObservedBackupResult.failed;
  }

  static BackupTaskPage page(Object? data, String node) {
    if (data is! List || data.length > 50) throw invalid;
    var partial = false;
    final tasks = <ObservedBackup>[];
    final seen = <String>{};
    for (final row in data) {
      try {
        if (row is! Map || row['type'] != 'vzdump') throw invalid;
        final task = row['upid'];
        final id = identity(task);
        if (id.node != node ||
            row['node'] != node ||
            row['id'].toString() != (id.guestId?.toString() ?? '') ||
            date(row['starttime']) != id.start ||
            !seen.add(task as String)) {
          throw invalid;
        }
        final end = row['endtime'] == null ? null : date(row['endtime']);
        if (end != null && end.isBefore(id.start)) throw invalid;
        final running =
            {'RUNNING', 'running'}.contains(row['status']) && end == null;
        tasks.add(
          ObservedBackup(
            taskId: task,
            node: node,
            startedAt: id.start,
            guestId: id.guestId,
            endedAt: end,
            result: running
                ? ObservedBackupResult.running
                : end != null
                ? terminal(row['status'])
                : ObservedBackupResult.unknown,
          ),
        );
      } catch (_) {
        partial = true;
      }
    }
    return BackupTaskPage(
      List.unmodifiable(tasks),
      data.length,
      partial: partial,
    );
  }

  static ObservedBackup status(Object? data, ObservedBackup listed) {
    if (data is! Map ||
        data['upid'] != listed.taskId ||
        data['node'] != listed.node ||
        data['type'] != 'vzdump' ||
        data['id'].toString() != (listed.guestId?.toString() ?? '') ||
        date(data['starttime']) != listed.startedAt) {
      throw invalid;
    }
    final running = data['status'] == 'running' && data['exitstatus'] == null;
    if (!running && data['status'] != 'stopped') throw invalid;
    final result = running
        ? ObservedBackupResult.running
        : terminal(data['exitstatus']);
    // Exact status has no documented endtime. Retain a matching list timestamp
    // only after both sources agree that it is terminal.
    return ObservedBackup(
      taskId: listed.taskId,
      node: listed.node,
      startedAt: listed.startedAt,
      guestId: listed.guestId,
      endedAt: running ? null : listed.endedAt,
      result: result,
      verified: true,
    );
  }
}
