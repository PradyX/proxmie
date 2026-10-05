import '../domain/journal_entry.dart';

/// A small reviewed rule set, not a keyword-only "error" scan. Rules prefer
/// structured severity and match known evidence shapes; every rule explains
/// itself and none of them ever claims a node is clean. Rules are evaluated
/// against capped, control-stripped messages only.
class JournalRule {
  const JournalRule({
    required this.kind,
    required this.label,
    required this.signature,
    required this.matches,
  });

  final String kind;
  final String label;
  final String signature;
  final bool Function(JournalEntry entry) matches;
}

/// The reviewed starter set from the Phase 12 plan: OOM kills, storage I/O
/// failures, filesystem/ZFS faults and selected repeated service failures.
/// Severity is preferred over keywords: a problem-severity entry from an
/// unreviewed source is surfaced as a generic "severe message" finding rather
/// than dropped, but never given a specific diagnosis it does not evidence.
const journalRules = <JournalRule>[
  JournalRule(
    kind: 'oom',
    label: 'Out-of-memory kill',
    signature: 'oom-kill',
    matches: _oom,
  ),
  JournalRule(
    kind: 'io',
    label: 'Storage I/O error',
    signature: 'io-error',
    matches: _io,
  ),
  JournalRule(
    kind: 'filesystem',
    label: 'Filesystem or ZFS fault',
    signature: 'fs-fault',
    matches: _filesystem,
  ),
  JournalRule(
    kind: 'service',
    label: 'Repeated service failure',
    signature: 'service-failure',
    matches: _serviceFailure,
  ),
];

bool _oom(JournalEntry entry) {
  final text = entry.message.toLowerCase();
  if (entry.kernel || text.contains('oom') || text.contains('out of memory')) {
    return text.contains('oom-kill') ||
        text.contains('oom_kill') ||
        text.contains('killed process') ||
        text.contains('out of memory') ||
        text.contains('memory cgroup out of');
  }
  return false;
}

bool _io(JournalEntry entry) {
  final text = entry.message.toLowerCase();
  return (text.contains('i/o error') ||
          text.contains('blk_update_request') ||
          text.contains('scsi') && text.contains('error') ||
          text.contains('nvme') && text.contains('error') ||
          text.contains('ata') && text.contains('error') ||
          text.contains('medium error') ||
          text.contains('critical target error')) &&
      !text.contains('error count is stale');
}

bool _filesystem(JournalEntry entry) {
  final text = entry.message.toLowerCase();
  return text.contains('zfs') &&
          (text.contains('fault') ||
              text.contains('degraded') ||
              text.contains('checksum') ||
              text.contains('resilver')) ||
      (text.contains('ext4') || text.contains('xfs')) &&
          (text.contains('error') ||
              text.contains('corrupt') ||
              text.contains('abort')) ||
      text.contains('filesystem read-only') ||
      text.contains('remounting filesystem read-only');
}

bool _serviceFailure(JournalEntry entry) {
  final text = entry.message.toLowerCase();
  return text.contains('failed with result') ||
      text.contains('failed to start') ||
      text.contains('failed to reload') ||
      text.contains('entered failed state') ||
      text.contains('main process exited') && text.contains('failure') ||
      text.contains('unit entered failed');
}

/// Classifies one bounded page into findings. Repeats of the same signature
/// are grouped with a count and time range; noise stays low without hiding
/// evidence. A problem-severity entry no rule recognizes becomes one generic
/// finding kind so severe messages are never silently dropped.
List<JournalFinding> classifyJournal(
  Iterable<JournalEntry> entries, {
  int repeatThreshold = 1,
}) {
  final grouped = <String, _Accumulator>{};
  for (final entry in entries) {
    String? kind;
    String? label;
    for (final rule in journalRules) {
      if (rule.matches(entry)) {
        kind = rule.kind;
        label = rule.label;
        break;
      }
    }
    kind ??= entry.severity.isProblem ? 'severe' : null;
    if (kind == null) continue;
    final key = '$kind|${entry.groupingKey}';
    final bucket = grouped.putIfAbsent(
      key,
      () => _Accumulator(
        kind: kind!,
        label: label ?? (kind == 'severe' ? 'Severe message' : kind),
        signature: entry.groupingKey,
      ),
    );
    bucket.add(entry);
  }
  return [
    for (final bucket in grouped.values.where(
      (b) => b.count >= repeatThreshold,
    ))
      bucket.finding(),
  ]..sort((a, b) {
    final byCount = b.count.compareTo(a.count);
    if (byCount != 0) return byCount;
    final aLast = a.last;
    final bLast = b.last;
    if (aLast == null || bLast == null) return aLast == null ? 1 : -1;
    return bLast.compareTo(aLast);
  });
}

class _Accumulator {
  _Accumulator({
    required this.kind,
    required this.label,
    required this.signature,
  });
  final String kind;
  final String label;
  final String signature;
  int count = 0;
  DateTime? first;
  DateTime? last;
  JournalEntry? example;
  void add(JournalEntry entry) {
    count++;
    final at = entry.timestamp;
    if (at != null) {
      if (first == null || at.isBefore(first!)) first = at;
      if (last == null || at.isAfter(last!)) last = at;
    }
    example ??= entry;
  }

  JournalFinding finding() => JournalFinding(
    kind: kind,
    label: label,
    signature: signature,
    count: count,
    first: first,
    last: last,
    example: example!,
  );
}
