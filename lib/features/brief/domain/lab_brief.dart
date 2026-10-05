/// The Phase 13 daily brief: every entry is assembled from evidence the app
/// already collected, carries its provenance, and links to the screen where
/// that evidence lives. Nothing here runs a new read, and no entry ever
/// claims a clean bill of health its source cannot prove.
library;

import 'package:proxmie/features/storage/domain/observed_backup.dart';

import '../../inventory/domain/live_inventory.dart';
import 'visit_marker.dart';

/// One journal source as the brief needs it: an account only. Findings are
/// pre-grouped by the journal feature; the brief never re-parses log text.
class BriefJournalSource {
  const BriefJournalSource({
    required this.node,
    required this.monitored,
    required this.findings,
    this.permissionChecked = false,
    this.checkedAt,
  });

  final String node;

  /// True only when a bounded read answered for this node.
  final bool monitored;

  /// Grouped finding count from the node's last bounded read.
  final int findings;

  final bool permissionChecked;

  final DateTime? checkedAt;
}

enum BriefKind { changes, backup, attention, journal }

/// One brief line. [why] is the full "Why am I seeing this?" explanation;
/// [route] is where the evidence lives, so the brief saves navigation.
class BriefEntry {
  const BriefEntry({
    required this.kind,
    required this.headline,
    required this.detail,
    required this.why,
    this.route,
    this.lastKnown = false,
    this.checkedAt,
  });

  final BriefKind kind;
  final String headline;
  final String detail;

  /// Provenance explanation shown verbatim behind "Why am I seeing this?".
  final String why;

  /// In-app deep link to the evidence; null means evidence spans the app.
  final String? route;

  /// True when the source was not fresh at brief time.
  final bool lastKnown;

  final DateTime? checkedAt;
}

class LabBrief {
  const LabBrief({required this.generatedAt, required this.entries});

  final DateTime generatedAt;
  final List<BriefEntry> entries;

  bool get isEmpty => entries.isEmpty;
}

/// Assembles the brief from collected evidence only. The backup window is a
/// day; missing evidence inside it is unknown, never proof of none. Journal
/// coverage is exactly what the user has read on node screens — nodes that
/// were never read are "not monitored", never "zero errors".
LabBrief buildLabBrief({
  String? connectionName,
  LiveInventory? inventory,
  bool inventoryFresh = false,
  List<ObservedBackup> backupTasks = const [],
  List<BackupCoverage> backupCoverage = const [],
  DateTime? backupCheckedAt,
  bool backupFresh = false,
  List<BriefJournalSource> journalSources = const [],
  VisitSnapshot? previousVisit,
  VisitSnapshot? currentVisit,
  required DateTime now,
}) {
  final entries = <BriefEntry>[];

  // What changed since the last visit: only deltas both snapshots actually
  // measured are described, and a quiet comparison stays silent.
  if (previousVisit != null && currentVisit != null) {
    final changes = describeVisitChanges(previousVisit, currentVisit);
    if (changes.isNotEmpty) {
      entries.add(
        BriefEntry(
          kind: BriefKind.changes,
          headline: 'Since your last visit (${_time(previousVisit.checkedAt)})',
          detail: changes.join(' · '),
          why:
              'Compares only what this app observed when you last opened Home '
              '(${_time(previousVisit.checkedAt)}) with what it observes now. '
              'Anything the app could not see at either visit is not part of '
              'this line, and none of it is a claim that nothing else '
              'happened in between.',
          lastKnown: true,
          checkedAt: previousVisit.checkedAt,
        ),
      );
    }
  }

  // Backup evidence: the newest finished or running task in the last day.
  if (backupCheckedAt != null) {
    final windowStart = now.subtract(const Duration(hours: 24));
    final recent =
        backupTasks
            .where((task) => task.startedAt.isAfter(windowStart))
            .toList()
          ..sort((a, b) => b.startedAt.compareTo(a.startedAt));
    final partialCoverage = backupCoverage.any((c) => !c.complete);
    const route = '/home/storage';
    if (recent.isEmpty) {
      entries.add(
        BriefEntry(
          kind: BriefKind.backup,
          headline: 'No backup evidence in the last day',
          detail:
              'Coverage for this window is unknown. Missing evidence is '
              'not evidence of absence.',
          why:
              'Assembled from backup task evidence the app already read on '
              '${_time(backupCheckedAt)} with a bounded 24-hour window. The '
              'window holds what the server exposed to this sign-in; a missing '
              'result is unknown, not proof of none.',
          route: route,
          lastKnown: !backupFresh || partialCoverage,
          checkedAt: backupCheckedAt,
        ),
      );
    } else {
      final latest = recent.first;
      final rawDuration = latest.durationSeconds;
      // A malformed task can never render as a negative duration.
      final duration = rawDuration != null && rawDuration >= 0
          ? rawDuration
          : null;
      final suffix = switch (latest.result) {
        ObservedBackupResult.running => 'Backup running',
        ObservedBackupResult.succeeded => 'Backup finished OK',
        ObservedBackupResult.warning => 'Backup finished with warnings',
        ObservedBackupResult.failed => 'Backup failed',
        ObservedBackupResult.unknown => 'Backup outcome unknown',
      };
      final extras = [
        'node ${latest.node}',
        if (duration != null) _duration(duration),
        if (partialCoverage) 'coverage partial',
      ].join(' · ');
      entries.add(
        BriefEntry(
          kind: BriefKind.backup,
          headline: suffix,
          detail: extras.isEmpty ? 'From the server’s task evidence' : extras,
          why:
              'The newest backup task in the last 24 hours of the evidence '
              'the app already read on ${_time(backupCheckedAt)}. Older tasks, '
              'nodes without coverage, or tasks this sign-in cannot see are '
              'not part of this line.',
          route: route,
          lastKnown: !backupFresh || partialCoverage,
          checkedAt: backupCheckedAt,
        ),
      );
      final failed = recent
          .where(
            (task) =>
                task.result == ObservedBackupResult.failed ||
                task.result == ObservedBackupResult.warning,
          )
          .length;
      if (failed > 1) {
        entries.add(
          BriefEntry(
            kind: BriefKind.backup,
            headline:
                '$failed more backup tasks ended with warnings or failures',
            detail: 'All within the last day · open storage for the list',
            why:
                'Counted from the same bounded evidence window as the line '
                'above; grouped so repeated outcomes stay low-noise.',
            route: route,
            lastKnown: !backupFresh || partialCoverage,
            checkedAt: backupCheckedAt,
          ),
        );
      }
    }
  }

  // Inventory attention: nodes not confirmed online and flagged guests.
  if (inventory != null) {
    final offline = inventory.nodes
        .where((node) => node.status != NodeStatus.online)
        .length;
    final flagged =
        inventory.guests
            .where(
              (guest) =>
                  !guest.template &&
                  guest.status == GuestStatus.running &&
                  guest.metrics.memoryFraction != null &&
                  guest.metrics.memoryFraction! >= 0.85,
            )
            .toList()
          ..sort(
            (a, b) => (b.metrics.memoryFraction ?? 0).compareTo(
              a.metrics.memoryFraction ?? 0,
            ),
          );
    final checkedAt = inventory.checkedAt;
    final lastKnown = !inventoryFresh;
    if (offline > 0 || flagged.isNotEmpty) {
      final parts = [
        if (offline > 0)
          '$offline ${offline == 1 ? 'node' : 'nodes'} not online',
        if (flagged.isNotEmpty)
          '${flagged.length} ${flagged.length == 1 ? 'guest' : 'guests'} at high '
              'memory',
      ];
      entries.add(
        BriefEntry(
          kind: BriefKind.attention,
          headline: parts.join(' · '),
          detail: flagged.isEmpty
              ? 'Open Nodes to inspect the affected hosts'
              : 'Highest: ${flagged.first.name} · open Guests for the list',
          why:
              'From the inventory the app read on ${_time(checkedAt)}. '
              'Memory flags at 85% or above are a heads-up, not a diagnosis; '
              'a node that is simply not visible to this sign-in is not '
              'counted as offline.',
          route: flagged.isEmpty ? '/nodes' : '/guests',
          lastKnown: lastKnown,
          checkedAt: checkedAt,
        ),
      );
    } else if (inventoryFresh) {
      entries.add(
        BriefEntry(
          kind: BriefKind.attention,
          headline: 'All visible nodes online, no flagged guests',
          detail:
              '${inventory.running} running · ${inventory.stopped} stopped · '
              'from the latest read',
          why:
              'From the latest inventory read on ${_time(checkedAt)}. This '
              'describes what the server reported to this sign-in; memory '
              'flags apply at 85% or above and are a heads-up, not a '
              'diagnosis. Guests or nodes outside its permissions are not '
              'part of it.',
          route: '/nodes',
          lastKnown: lastKnown,
          checkedAt: checkedAt,
        ),
      );
    }
  }

  // Journal findings: an account over what the user has actually read.
  final monitored = journalSources.where((source) => source.monitored).toList();
  if (monitored.isEmpty) {
    final configured = journalSources.any((source) => source.permissionChecked);
    entries.add(
      BriefEntry(
        kind: BriefKind.journal,
        headline: 'Node journals are not monitored yet',
        detail: configured
            ? 'Open a node’s View journal card to run a bounded read'
            : 'Open a node and use View journal to start a bounded read',
        why:
            'Journal findings only exist for nodes whose bounded read you '
            'triggered from node screens. Nodes you have not read are not '
            'monitored — that is never a report of zero errors.',
        route: '/nodes',
        lastKnown: true,
      ),
    );
  } else {
    final total = monitored.fold<int>(
      0,
      (sum, source) => sum + source.findings,
    );
    final newestChecked = monitored.fold<DateTime?>(null, (newest, source) {
      final at = source.checkedAt;
      if (at == null) return newest;
      return newest == null || at.isAfter(newest) ? at : newest;
    });
    final stale =
        newestChecked == null ||
        now.difference(newestChecked) > const Duration(minutes: 30);
    entries.add(
      BriefEntry(
        kind: BriefKind.journal,
        headline: total == 0
            ? 'No reviewed journal findings on ${monitored.length} '
                  '${monitored.length == 1 ? 'node' : 'nodes'}'
            : '$total journal ${total == 1 ? 'finding' : 'findings'} on '
                  '${monitored.length} ${monitored.length == 1 ? 'node' : 'nodes'}',
        detail: 'Bounded recent reads · open a node’s journal for details',
        why:
            'Accounts come from the bounded journal reads shown on node '
            'screens. Nodes without a read are not monitored; findings group '
            'repeated messages and none of this claims the logs contain '
            'nothing else.',
        route: '/nodes',
        lastKnown: stale,
        checkedAt: newestChecked,
      ),
    );
  }

  return LabBrief(generatedAt: now, entries: entries);
}

String _time(DateTime at) {
  final local = at.toLocal();
  final hour = local.hour.toString().padLeft(2, '0');
  final minute = local.minute.toString().padLeft(2, '0');
  return '$hour:$minute';
}

String _duration(int seconds) {
  if (seconds < 60) return '${seconds}s';
  final minutes = seconds ~/ 60;
  final rest = seconds % 60;
  return '${minutes}m${rest.toString().padLeft(2, '0')}s';
}
