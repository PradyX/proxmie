import 'dart:convert';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/journal_entry.dart';

/// Parses one node journal read. Everything is whitelisted: entries that fail
/// bounds are counted and skipped, never surfaced. The upstream response is a
/// JSON array streamed by mini-journalreader (plain text lines by default).
class JournalParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The node journal could not be read as a bounded list. Its content stays '
    'unknown rather than guessed.',
  );

  static const maxMessage = 2000;

  static final _control = RegExp(r'[\x00-\x1f\x7f]');

  static JournalPage parse(Object? data, {required bool monitored}) {
    if (!monitored) return const JournalPage.unmonitored();
    // The endpoint may answer with an array of lines, or a JSON string
    // containing an array (streamed framing). Anything else stays unknown.
    final List<Object?> rows;
    if (data is List) {
      rows = data;
    } else if (data is String) {
      final trimmed = data.trim();
      if (trimmed.length > 4_000_000) throw invalid;
      final decoded = _tryDecode(trimmed);
      if (decoded == null) throw invalid;
      rows = decoded;
    } else {
      throw invalid;
    }
    if (rows.length > JournalQuery.maxLines) throw invalid;
    var skipped = 0;
    final entries = <JournalEntry>[];
    String? lastCursor;
    DateTime? oldest;
    DateTime? newest;
    for (final row in rows) {
      final entry = _entry(row);
      if (entry == null) {
        skipped++;
        continue;
      }
      lastCursor = entry.cursor ?? lastCursor;
      final at = entry.timestamp;
      if (at != null) {
        if (oldest == null || at.isBefore(oldest)) oldest = at;
        if (newest == null || at.isAfter(newest)) newest = at;
      }
      entries.add(entry);
    }
    return JournalPage(
      entries: entries,
      monitored: true,
      partial: skipped > 0 || entries.any((e) => e.timestamp == null),
      oldest: oldest,
      newest: newest,
      lastCursor: lastCursor,
      skipped: skipped,
    );
  }

  static List<Object?>? _tryDecode(String text) {
    try {
      final decoded = const JsonDecoder().convert(text);
      return decoded is List ? decoded : null;
    } on FormatException {
      return null;
    }
  }

  /// Accepts text lines (`{"n":1,"t":"Oct 05 10:00:00 host msg"}`), the
  /// structured shape (`{"timestamp":...,"priority":...,"message":...}`) and
  /// plain strings. Unknown shapes are skipped, not guessed.
  static JournalEntry? _entry(Object? row) {
    if (row is String) {
      final message = _message(row);
      return message == null
          ? null
          : JournalEntry(
              timestamp: null,
              cursor: null,
              message: message,
              severity: JournalSeverity.unknown,
              kernel: _lineLooksKernel(message),
            );
    }
    if (row is! Map) return null;
    final text = row['t'] ?? row['message'] ?? row['msg'];
    final message = text is String ? _message(text) : null;
    if (message == null) return null;
    final cursorValue = row['cursor'];
    final cursor = cursorValue is String && cursorValue.length <= 256
        ? cursorValue
        : null;
    final identifierValue =
        row['ident'] ?? row['identifier'] ?? row['syslog_identifier'];
    final unitValue = row['unit'] ?? row['_SYSTEMD_UNIT'] ?? row['unit_name'];
    return JournalEntry(
      timestamp: _timestamp(row),
      cursor: cursor,
      message: message,
      severity: JournalSeverity.fromPriority(row['priority'] ?? row['prio']),
      identifier: _short(identifierValue, 80),
      unit: _short(unitValue, 120),
      pid: _pid(row['pid']),
      kernel:
          row['kernel'] == true ||
          (identifierValue is String && identifierValue == 'kernel') ||
          (identifierValue == null && _lineLooksKernel(message)),
      bootId: _short(row['boot'] ?? row['boot_id'], 64),
    );
  }

  /// Text-line framing on the deployed API carries no separate identifier
  /// field, so kernel origin is observed from the conventional `kernel:`
  /// prefix journal text lines use. It is an observation, not a guarantee:
  /// these entries are labeled kernel journal observations, never a live
  /// dmesg ring buffer.
  static final _kernelPrefix = RegExp(
    r'^(?:[A-Z][a-z]{2} +\d{1,2} +\d{2}:\d{2}:\d{2} )?\S* ?kernel: ',
  );
  static bool _lineLooksKernel(String message) =>
      _kernelPrefix.hasMatch(message);

  static DateTime? _timestamp(Map row) {
    final raw = row['timestamp'] ?? row['time'];
    final number = raw is num
        ? raw.toDouble()
        : raw is String
        ? double.tryParse(raw)
        : null;
    if (number == null ||
        !number.isFinite ||
        number < 946684800 ||
        number > 7258118400) {
      return null;
    }
    final seconds = number.toInt();
    final milliseconds = ((number - seconds) * 1000).round();
    return DateTime.fromMillisecondsSinceEpoch(
      seconds * 1000 + milliseconds,
      isUtc: true,
    );
  }

  static String? _message(Object? value) {
    if (value is! String || value.isEmpty) return null;
    // Clean first, then cap: a long line is truncated evidence, not dropped
    // evidence. Only shapes with no readable text at all are skipped.
    final clean = value.replaceAll(_control, ' ').trim();
    if (clean.isEmpty) return null;
    return clean.length > maxMessage ? clean.substring(0, maxMessage) : clean;
  }

  static String? _short(Object? value, int limit) {
    if (value is! String || value.isEmpty || value.length > limit) return null;
    final clean = value.replaceAll(_control, ' ').trim();
    return clean.isEmpty ? null : clean;
  }

  static int? _pid(Object? value) {
    final number = value is int ? value : int.tryParse('$value');
    if (number == null || number < 1 || number > 4194304) return null;
    return number;
  }
}
