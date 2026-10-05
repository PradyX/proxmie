import 'package:proxmie/features/storage/domain/observed_backup.dart';

import '../../inventory/domain/live_inventory.dart';

/// What the app observed when Home was last opened. Only evidence the app
/// actually collected is stored; a missing metric stays missing.
class VisitSnapshot {
  const VisitSnapshot({
    required this.checkedAt,
    required this.running,
    required this.stopped,
    required this.offlineNodes,
    this.backupOutcome,
    this.backupAt,
    this.monitoredNodes = 0,
    this.journalFindings = 0,
  });

  /// When this snapshot was captured — the "last visit" moment.
  final DateTime checkedAt;

  final int running;
  final int stopped;
  final int offlineNodes;

  /// The newest observed backup result at capture time, or null when the app
  /// had no backup evidence then. Null is unknown, never "no backups".
  final String? backupOutcome;
  final DateTime? backupAt;

  final int monitoredNodes;
  final int journalFindings;

  static VisitSnapshot fromEvidence({
    required DateTime checkedAt,
    required LiveInventory? inventory,
    required List<ObservedBackup> backupTasks,
    required int monitoredNodes,
    required int journalFindings,
  }) {
    ObservedBackup? newest;
    for (final task in backupTasks) {
      if (newest == null || task.startedAt.isAfter(newest.startedAt)) {
        newest = task;
      }
    }
    return VisitSnapshot(
      checkedAt: checkedAt,
      running: inventory?.running ?? 0,
      stopped: inventory?.stopped ?? 0,
      offlineNodes: inventory == null
          ? 0
          : inventory.nodes.where((n) => n.status != NodeStatus.online).length,
      backupOutcome: newest?.result.name,
      backupAt: newest?.startedAt,
      monitoredNodes: monitoredNodes,
      journalFindings: journalFindings,
    );
  }

  Map<String, Object?> toMap() => {
    'checkedAt': checkedAt.toUtc().toIso8601String(),
    'running': running,
    'stopped': stopped,
    'offlineNodes': offlineNodes,
    'backupOutcome': backupOutcome,
    'backupAt': backupAt?.toUtc().toIso8601String(),
    'monitoredNodes': monitoredNodes,
    'journalFindings': journalFindings,
  };

  /// Validates and rebuilds from stored JSON. A snapshot that cannot be read
  /// whole is discarded rather than half-guessed.
  static VisitSnapshot? fromMap(Object? value) {
    if (value is! Map) return null;
    final checkedAt = _date(value['checkedAt']);
    final running = _count(value['running']);
    final stopped = _count(value['stopped']);
    final offlineNodes = _count(value['offlineNodes']);
    if (checkedAt == null ||
        running == null ||
        stopped == null ||
        offlineNodes == null) {
      return null;
    }
    final outcome = value['backupOutcome'];
    if (outcome != null &&
        (outcome is! String ||
            !ObservedBackupResult.values.any((r) => r.name == outcome))) {
      return null;
    }
    final at = value['backupAt'];
    final backupAt = at == null ? null : _date(at);
    if (at != null && backupAt == null) return null;
    final monitoredNodes = _count(value['monitoredNodes']) ?? 0;
    final journalFindings = _count(value['journalFindings']) ?? 0;
    return VisitSnapshot(
      checkedAt: checkedAt,
      running: running,
      stopped: stopped,
      offlineNodes: offlineNodes,
      backupOutcome: outcome as String?,
      backupAt: backupAt,
      monitoredNodes: monitoredNodes,
      journalFindings: journalFindings,
    );
  }

  static DateTime? _date(Object? value) =>
      value is String ? DateTime.tryParse(value)?.toLocal() : null;

  static int? _count(Object? value) =>
      value is int && value >= 0 ? value : null;
}

/// Plain-language change lines between two visits. Only deltas the two
/// snapshots actually measured are described; everything else is silence.
List<String> describeVisitChanges(
  VisitSnapshot previous,
  VisitSnapshot current,
) {
  final lines = <String>[];

  void delta(
    int before,
    int after,
    String upOne,
    String upMany,
    String downOne,
    String downMany,
  ) {
    final change = after - before;
    if (change > 0) {
      lines.add(change == 1 ? upOne : '$change $upMany');
    } else if (change < 0) {
      final magnitude = -change;
      lines.add(magnitude == 1 ? downOne : '$magnitude $downMany');
    }
  }

  // Counts, not events: a guest that started shows as one more running and
  // one fewer stopped, never as two separate stories.
  delta(
    previous.running,
    current.running,
    '1 more guest running',
    'more guests running',
    '1 fewer guest running',
    'fewer guests running',
  );
  delta(
    previous.stopped,
    current.stopped,
    '1 more guest stopped',
    'more guests stopped',
    '1 fewer guest stopped',
    'fewer guests stopped',
  );
  delta(
    previous.offlineNodes,
    current.offlineNodes,
    '1 more node is not online',
    'more nodes are not online',
    '1 node is back online',
    'nodes are back online',
  );

  final previousBackupAt = previous.backupAt;
  final currentBackupAt = current.backupAt;
  if (current.backupOutcome == null && previous.backupOutcome != null) {
    lines.add('Backup evidence is no longer visible');
  } else if (previousBackupAt == null && currentBackupAt != null) {
    lines.add('First backup evidence appeared (${_outcome(current)})');
  } else if (previousBackupAt != null &&
      currentBackupAt != null &&
      currentBackupAt.isAfter(previousBackupAt)) {
    lines.add('New backup: ${_outcome(current)}');
  }

  final monitoredChange = current.monitoredNodes - previous.monitoredNodes;
  final monitoredLabel = current.monitoredNodes == 1
      ? '1 node'
      : '${current.monitoredNodes} nodes';
  if (monitoredChange > 0) {
    lines.add('Node journals now monitored on $monitoredLabel');
  } else if (monitoredChange < 0) {
    lines.add('Journal monitoring is back to $monitoredLabel');
  }
  final findingsChange = current.journalFindings - previous.journalFindings;
  if (findingsChange == 1) {
    lines.add('1 new journal finding');
  } else if (findingsChange > 1) {
    lines.add('$findingsChange new journal findings');
  }

  return lines.take(4).toList();
}

String _outcome(VisitSnapshot snapshot) => switch (snapshot.backupOutcome) {
  'running' => 'running',
  'succeeded' => 'finished OK',
  'warning' => 'finished with warnings',
  'failed' => 'failed',
  _ => 'outcome unknown',
};
