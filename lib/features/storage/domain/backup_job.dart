/// How a job decides which guests it covers. These are three different facts
/// and are never flattened into a fixed ID list.
enum JobSelection { explicit, all, pool }

/// A server-owned schedule, read-only in this increment.
class BackupJob {
  const BackupJob({
    required this.id,
    required this.enabled,
    required this.schedule,
    required this.storage,
    required this.selection,
    this.node,
    this.nextRun,
    this.nextRunTimezone,
    this.vmids = const [],
    this.excludes = const [],
    this.pool,
    this.mode,
    this.compression,
    this.comment,
    this.notificationMode,
    this.repeatMissed,
    this.retention = const JobRetention(),
    this.all = false,
    this.rootOnlyScript = false,
    this.retentionUnsupported = false,
  });
  final String id;
  final bool enabled;

  /// The raw Proxmox calendar expression, preserved exactly.
  final String schedule;
  final String storage;
  final JobSelection selection;

  /// `null` means all nodes in the current upstream contract.
  final String? node;

  /// The server's computed next run. Kept exactly as returned, including its
  /// timezone offset; never recomputed from device time.
  final DateTime? nextRun;
  final String? nextRunTimezone;
  final List<int> vmids, excludes;
  final String? pool, mode, compression, comment, notificationMode;
  final bool? repeatMissed;
  final JobRetention retention;
  final bool all;

  /// A root-only `script` makes the real effect unverifiable here.
  final bool rootOnlyScript;

  /// An unrecognized `prune-backups` form: retention is shown, not edited.
  final bool retentionUnsupported;

  bool get editBlocked => rootOnlyScript;
  List<int> get coveredIds => selection == JobSelection.explicit
      ? vmids.where((id) => !excludes.contains(id)).toList()
      : const [];
  bool covers(int vmid) => switch (selection) {
    JobSelection.explicit => vmids.contains(vmid) && !excludes.contains(vmid),
    JobSelection.all => !excludes.contains(vmid),
    JobSelection.pool => false,
  };
}

class JobRetention {
  const JobRetention({
    this.keepLast,
    this.keepDaily,
    this.keepWeekly,
    this.keepMonthly,
    this.keepYearly,
    this.keepAll = false,
  });
  final int? keepLast, keepDaily, keepWeekly, keepMonthly, keepYearly;
  final bool keepAll;
  bool get set =>
      keepAll ||
      [
        keepLast,
        keepDaily,
        keepWeekly,
        keepMonthly,
        keepYearly,
      ].any((v) => v != null);
  String get label => keepAll
      ? 'Keep all'
      : set
      ? [
          if (keepLast != null) 'last $keepLast',
          if (keepDaily != null) 'daily $keepDaily',
          if (keepWeekly != null) 'weekly $keepWeekly',
          if (keepMonthly != null) 'monthly $keepMonthly',
          if (keepYearly != null) 'yearly $keepYearly',
        ].join(', ')
      : 'Storage default (no job override)';
  String encode() => keepAll
      ? 'keep-all=1'
      : [
          if (keepLast != null) 'keep-last=$keepLast',
          if (keepDaily != null) 'keep-daily=$keepDaily',
          if (keepWeekly != null) 'keep-weekly=$keepWeekly',
          if (keepMonthly != null) 'keep-monthly=$keepMonthly',
          if (keepYearly != null) 'keep-yearly=$keepYearly',
        ].join(',');
  @override
  bool operator ==(Object other) =>
      other is JobRetention &&
      other.keepLast == keepLast &&
      other.keepDaily == keepDaily &&
      other.keepWeekly == keepWeekly &&
      other.keepMonthly == keepMonthly &&
      other.keepYearly == keepYearly &&
      other.keepAll == keepAll;
  @override
  int get hashCode => Object.hash(
    keepLast,
    keepDaily,
    keepWeekly,
    keepMonthly,
    keepYearly,
    keepAll,
  );
}

/// A read-only view of a guest's scheduled coverage. A job including a guest
/// is not proof that a backup exists, and stored archives are not proof of
/// restorability.
class JobCoverage {
  const JobCoverage({
    required this.jobId,
    required this.enabled,
    required this.schedule,
    required this.storage,
    required this.reason,
  });
  final String jobId;
  final bool enabled;
  final String schedule, storage, reason;
}
