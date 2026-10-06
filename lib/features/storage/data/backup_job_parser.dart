import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../domain/backup_job.dart';

/// Whitelists the documented job fields. Unknown or root-only settings are
/// recorded as facts rather than silently reset, so a later edit can preserve
/// them and an unsupported job stays visible with editing unavailable.
class BackupJobParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The server returned incomplete backup-job information. Re-read the job before changing anything.',
  );

  /// Root-only or otherwise unverifiable settings that keep a job read-only.
  static const rootOnlyFields = ['script'];
  static const preservedFields = [
    'tmpdir',
    'dumpdir',
    'prune-backups',
    'mailnotification',
    'notify',
    'comment',
    'bwlimit',
    'ionice',
    'lockwait',
    'fleecing',
    'notes-template',
    'protected',
    'performance',
    'pbs-change-detection-mode',
    'id',
    'type',
  ];

  static String? _text(Object? value, {int max = 256}) {
    if (value is! String ||
        value.isEmpty ||
        value.length > max ||
        RegExp(r'[\x00-\x1f\x7f]').hasMatch(value)) {
      return null;
    }
    return value;
  }

  static int? _integer(Object? value, {int max = 9007199254740991}) {
    if (value == null) return null;
    final number = value is num ? value : num.tryParse(value.toString());
    if (number == null ||
        !number.isFinite ||
        number < 0 ||
        number > max ||
        number != number.roundToDouble()) {
      return null;
    }
    return number.toInt();
  }

  static bool? _boolean(Object? value) {
    if (value == null) return null;
    if (value == true || value == 1) return true;
    if (value == false || value == 0) return false;
    return null;
  }

  static List<int> _ids(Object? value) {
    final raw = value is String
        ? value.split(',')
        : value is List
        ? value
        : const [];
    final ids = <int>[];
    for (final entry in raw) {
      final id = _integer(entry, max: 999999999);
      if (id != null && id >= 100 && !ids.contains(id)) ids.add(id);
    }
    ids.sort();
    return List.unmodifiable(ids);
  }

  /// `prune-backups` is a property string. An unrecognized key means the
  /// editor shows retention but refuses to rewrite it.
  static ({JobRetention retention, bool unsupported}) retention(Object? value) {
    if (value == null) {
      return (retention: const JobRetention(), unsupported: false);
    }
    if (value is! String || value.length > 512) {
      return (retention: const JobRetention(), unsupported: true);
    }
    var keepAll = false;
    var unsupported = false;
    int? last, daily, weekly, monthly, yearly;
    for (final part in value.split(',')) {
      final trimmed = part.trim();
      if (trimmed.isEmpty) continue;
      final split = trimmed.split('=');
      if (split.length != 2) {
        unsupported = true;
        continue;
      }
      final key = split[0].trim();
      final number = _integer(split[1].trim(), max: 10000);
      switch (key) {
        case 'keep-all':
          if (number == 1) {
            keepAll = true;
          } else {
            unsupported = true;
          }
        case 'keep-last':
          last = number;
        case 'keep-daily':
          daily = number;
        case 'keep-weekly':
          weekly = number;
        case 'keep-monthly':
          monthly = number;
        case 'keep-yearly':
          yearly = number;
        default:
          unsupported = true;
      }
      if (number == null && key != 'keep-all') unsupported = true;
    }
    return (
      retention: JobRetention(
        keepLast: last,
        keepDaily: daily,
        keepWeekly: weekly,
        keepMonthly: monthly,
        keepYearly: yearly,
        keepAll: keepAll,
      ),
      unsupported: unsupported,
    );
  }

  static BackupJob parse(
    Object? data, {
    required String id,
    required String? fallbackSchedule,
  }) {
    if (data is! Map) throw invalid;
    if (data['id'] != null && data['id'] != id) throw invalid;
    final schedule = _text(data['schedule'], max: 128) ?? fallbackSchedule;
    if (schedule == null) throw invalid;
    final storage = _text(data['storage'], max: 256);
    if (storage == null || !StorageTarget.validSegment(storage)) throw invalid;
    final node = _text(data['node'], max: 64);
    final all = _boolean(data['all']) ?? false;
    final pool = _text(data['pool'], max: 256);
    final vmids = _ids(data['vmid']);
    final excludes = _ids(data['exclude']);
    final selection = all
        ? JobSelection.all
        : pool != null && vmids.isEmpty
        ? JobSelection.pool
        : JobSelection.explicit;
    final retentionValue = retention(data['prune-backups']);
    final nextRun = _integer(data['next-run'], max: 7258118400);
    final nextRunTimezone = _text(data['timezone'], max: 64);
    return BackupJob(
      id: id,
      enabled: _boolean(data['enabled']) ?? true,
      schedule: schedule,
      storage: storage,
      selection: selection,
      node: node,
      nextRun: nextRun == null
          ? null
          : DateTime.fromMillisecondsSinceEpoch(nextRun * 1000, isUtc: true),
      nextRunTimezone: nextRunTimezone,
      vmids: vmids,
      excludes: excludes,
      pool: pool,
      mode: _text(data['mode'], max: 32),
      compression: _text(data['compress'], max: 32),
      comment: _text(data['comment'], max: 512),
      notificationMode: _text(data['notification-mode'], max: 32),
      repeatMissed: _boolean(data['repeat-missed']),
      retention: retentionValue.retention,
      all: all,
      rootOnlyScript: rootOnlyFields.any(
        (field) => data[field] != null && data[field] != '',
      ),
      retentionUnsupported: retentionValue.unsupported,
    );
  }

  /// The list endpoint returns every job's full configuration.
  static List<BackupJob> jobs(Object? data) {
    if (data is! List) throw invalid;
    final jobs = <BackupJob>[];
    final seen = <String>{};
    for (final row in data) {
      if (row is! Map) continue;
      final id = _text(row['id'], max: 128);
      if (id == null ||
          !RegExp(r'^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$').hasMatch(id) ||
          !seen.add(id)) {
        continue;
      }
      try {
        jobs.add(parse(row, id: id, fallbackSchedule: null));
      } catch (_) {
        continue;
      }
    }
    jobs.sort((a, b) => a.id.compareTo(b.id));
    return List.unmodifiable(jobs);
  }

  /// `GET /cluster/backup/{id}/included_volumes` resolves the real guests and
  /// disks. A bounded, read-only answer: exclusions stay visible.
  static ({List<int> guests, List<String> volumes, List<String> excluded})
  includedVolumes(Object? data) {
    if (data is! Map) throw invalid;
    final guests = _ids(data['vmids'] ?? data['guests']);
    final volumes = <String>[];
    final raw = data['volumes'] ?? data['disks'];
    if (raw is List) {
      for (final entry in raw) {
        final text = _text(entry, max: 512);
        if (text != null && volumes.length < 512) volumes.add(text);
      }
    }
    final excluded = <String>[];
    final rawExcluded = data['excluded'] ?? data['exclude'];
    if (rawExcluded is List) {
      for (final entry in rawExcluded) {
        final text = _text(entry, max: 512);
        if (text != null && excluded.length < 512) excluded.add(text);
      }
    }
    return (
      guests: List.unmodifiable(guests),
      volumes: List.unmodifiable(volumes),
      excluded: List.unmodifiable(excluded),
    );
  }

  /// A readable explanation is shown beside the untouched expression.
  static String explain(String schedule) {
    final trimmed = schedule.trim();
    if (trimmed.isEmpty) return 'No schedule expression';
    final match = RegExp(
      r'^(?:(mon|tue|wed|thu|fri|sat|sun)(?:\.\.(mon|tue|wed|thu|fri|sat|sun))?\s+)?(\d{1,2}):(\d{2})$',
    ).firstMatch(trimmed.toLowerCase());
    if (match == null) {
      return 'Custom Proxmox calendar expression, kept exactly as stored';
    }
    const names = {
      'mon': 'Mon',
      'tue': 'Tue',
      'wed': 'Wed',
      'thu': 'Thu',
      'fri': 'Fri',
      'sat': 'Sat',
      'sun': 'Sun',
    };
    final from = match.group(1);
    final to = match.group(2);
    final hour = match.group(3)!.padLeft(2, '0');
    final minute = match.group(4)!.padLeft(2, '0');
    if (from == null) return 'Every day at $hour:$minute';
    final days = to == null ? names[from]! : '${names[from]}–${names[to]}';
    return 'Every $days at $hour:$minute';
  }
}
