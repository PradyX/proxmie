/// Node journal display model for Phase 12. Everything here is a bounded,
/// display-only projection of one read: no credentials, no raw exports and no
/// claim that the node has no errors when access is missing.
library;

/// Closed severity vocabulary from syslog priority. A missing or unreadable
/// priority stays unknown rather than guessed.
enum JournalSeverity {
  emergency('Emergency'),
  alert('Alert'),
  critical('Critical'),
  error('Error'),
  warning('Warning'),
  notice('Notice'),
  informational('Info'),
  debug('Debug'),
  unknown('Unknown');

  const JournalSeverity(this.label);
  final String label;

  static JournalSeverity fromPriority(Object? value) {
    final number = value is int
        ? value
        : value is String
        ? int.tryParse(value)
        : null;
    if (number == null || number < 0 || number > 7) {
      return JournalSeverity.unknown;
    }
    return JournalSeverity.values[number];
  }

  /// Coarse review band used by filters. Unknown never masquerades as clean.
  bool get isProblem => index <= JournalSeverity.error.index;
}

/// What a whitelisted entry carries. The message is capped; control
/// characters are stripped by the parser before this object exists.
class JournalEntry {
  const JournalEntry({
    required this.timestamp,
    required this.cursor,
    required this.message,
    required this.severity,
    this.identifier,
    this.unit,
    this.pid,
    this.kernel = false,
    this.bootId,
  });

  /// Epoch milliseconds of the entry; null when the source could not be read.
  final DateTime? timestamp;

  /// Opaque upstream cursor used for bounded catch-up. Never interpreted.
  final String? cursor;

  /// Capped, control-stripped message text. Not a full log line export.
  final String message;

  final JournalSeverity severity;

  /// Syslog identifier (for example `pved` or `sshd`), capped.
  final String? identifier;

  /// Systemd unit without the `.service` suffix, when the source exposed one.
  final String? unit;

  final int? pid;

  /// Kernel-journal observation flag. The kernel stream is not a complete
  /// live dmesg ring buffer and is never presented as one.
  final bool kernel;

  /// Boot identity when the source exposed it; null is honest unknown.
  final String? bootId;

  /// Stable grouping signature: same source and same normalized message
  /// template belong together, regardless of timestamps or PIDs.
  String get groupingKey =>
      '${kernel ? 'kernel' : unit ?? identifier ?? 'unknown'}|'
      '${_normalize(message)}';

  static String _normalize(String message) {
    final replaced = message
        .replaceAll(RegExp(r'\d+'), '#')
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();
    return replaced.length > 160 ? replaced.substring(0, 160) : replaced;
  }
}

/// One reviewed finding derived from a bounded read. Rules never claim the
/// node is clean; an empty findings list only means nothing matched here.
class JournalFinding {
  const JournalFinding({
    required this.kind,
    required this.label,
    required this.signature,
    required this.count,
    required this.first,
    required this.last,
    required this.example,
  });

  final String kind;
  final String label;
  final String signature;
  final int count;
  final DateTime? first;
  final DateTime? last;

  /// One representative capped message; the only text surfaced by default.
  final JournalEntry example;
}

/// Cursor of the newest entry in a list, for resumption. Upstream sends
/// newest-first, so the newest entry is the first cursor-bearing one; a
/// plain last-row walk would resume from the oldest line and re-read.
String? newestCursor(Iterable<JournalEntry> entries) {
  for (final entry in entries) {
    if (entry.cursor != null) return entry.cursor;
  }
  return null;
}

/// Bounded query parameters; every bound is enforced before transport.
class JournalQuery {
  const JournalQuery({this.lastLines = 400, this.since, this.startCursor});

  static const maxLines = 1000;

  final int lastLines;
  final DateTime? since;

  /// Opaque upstream cursor; only ever echoed back to the same node.
  final String? startCursor;

  Map<String, String> toQueryParameters() {
    final parameters = <String, String>{};
    final lines = lastLines.clamp(1, maxLines);
    parameters['lastentries'] = '$lines';
    if (since != null) {
      parameters['since'] = '${since!.millisecondsSinceEpoch ~/ 1000}';
    }
    if (startCursor != null && startCursor!.isNotEmpty) {
      parameters['startcursor'] = startCursor!;
    }
    return parameters;
  }
}

/// Result of one bounded read. `monitored == false` must render as
/// "not monitored", never as zero errors.
class JournalPage {
  const JournalPage({
    required this.entries,
    required this.monitored,
    required this.partial,
    this.oldest,
    this.newest,
    this.lastCursor,
    this.skipped = 0,
  });

  const JournalPage.unmonitored()
    : this(entries: const [], monitored: false, partial: true);

  final List<JournalEntry> entries;

  /// True only when the endpoint answered for this node and user.
  final bool monitored;

  /// True when the read hit a bound, skipped records or lacked boot identity.
  final bool partial;

  final DateTime? oldest;
  final DateTime? newest;
  final String? lastCursor;

  /// Count of records that failed whitelisting; never their content.
  final int skipped;
}
