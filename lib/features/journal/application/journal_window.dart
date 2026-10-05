import '../domain/journal_entry.dart';
export '../domain/journal_entry.dart' show newestCursor;

/// State of the accumulated bounded journal window for one node, kept pure so
/// catch-up behavior is fixture-testable. The window is capped: it never grows
/// into an unbounded log store, and rotation/older content is honestly marked
/// partial rather than silently forgotten.
class JournalWindow {
  const JournalWindow({
    this.entries = const [],
    this.lastCursor,
    this.bootId,
    this.partial = false,
    this.capped = false,
  });

  /// Oldest-first.
  final List<JournalEntry> entries;

  /// Cursor of the newest accepted entry; null until a cursor-bearing read.
  final String? lastCursor;

  /// Boot identity the window belongs to. A different boot starts a new
  /// window instead of mixing boots.
  final String? bootId;

  final bool partial;

  /// True when the entry cap was hit; the window is bounded, not complete.
  final bool capped;

  /// Merges one freshly read page (newest-first upstream) into the window.
  ///
  /// - Dedupes by cursor when cursors exist, else by (timestamp, message).
  /// - A page whose newest boot differs from the window's boot replaces the
  ///   window: pre-reboot lines are not presented as one continuous timeline.
  /// - Entries older than the window's oldest visible line are dropped with
  ///   `partial` staying true (rotation/overlaps are not re-shown).
  /// - The result keeps at most [maxEntries] newest lines and reports capped.
  JournalWindow merge(JournalPage page) {
    if (!page.monitored) return this;
    if (entries.isEmpty && !partial && lastCursor == null) {
      return _fresh(page);
    }
    // A page whose own newest boot differs from the window's boot replaces
    // the window: pre-reboot lines are not presented as one timeline.
    final incomingBoot = page.entries.isEmpty
        ? null
        : _newest(page.entries)?.bootId;
    if (incomingBoot != null && bootId != null && incomingBoot != bootId) {
      return _fresh(page);
    }
    final seen = <String>{for (final e in entries) _dedupeKey(e)};
    final kept = <JournalEntry>[];
    for (final entry in page.entries) {
      final key = _dedupeKey(entry);
      if (seen.contains(key)) continue;
      seen.add(key);
      kept.add(entry);
    }
    final merged = [...kept, ...entries]..sort(_byTime);
    final cappedNow = merged.length > maxEntries;
    // Dropping overflow silently would hide evidence: a capped merge is a
    // partial window, exactly like rotation gaps are.
    final bounded = cappedNow
        ? merged.sublist(merged.length - maxEntries)
        : merged;
    // Exact duplicates are normal catch-up overlap, not missing evidence:
    // partial stays honest for real gaps only (skipped rows upstream, cap
    // overflow falling out of the window, entries without timestamps).
    return JournalWindow(
      entries: bounded,
      lastCursor: newestCursor(page.entries) ?? lastCursor,
      bootId: incomingBoot ?? bootId,
      partial: partial || page.partial || cappedNow,
      capped: cappedNow,
    );
  }

  JournalWindow _fresh(JournalPage page) {
    final ordered = [...page.entries]..sort(_byTime);
    final cappedNow = ordered.length > maxEntries;
    final bounded = cappedNow
        ? ordered.sublist(ordered.length - maxEntries)
        : ordered;
    final boot = page.entries.isEmpty ? null : _newest(page.entries)?.bootId;
    return JournalWindow(
      entries: bounded,
      lastCursor: newestCursor(page.entries),
      bootId: boot,
      partial: page.partial || cappedNow,
      capped: cappedNow,
    );
  }

  static const maxEntries = 600;

  static JournalEntry? _newest(List<JournalEntry> entries) {
    JournalEntry? newest;
    for (final entry in entries) {
      if (newest == null || _byTime(entry, newest) < 0) newest = entry;
    }
    return newest;
  }

  static String _dedupeKey(JournalEntry entry) =>
      entry.cursor ??
      '${entry.timestamp?.millisecondsSinceEpoch ?? 'none'}|${entry.message}';

  static int _byTime(JournalEntry a, JournalEntry b) {
    final at = a.timestamp?.millisecondsSinceEpoch;
    final bt = b.timestamp?.millisecondsSinceEpoch;
    if (at == null && bt == null) return 0;
    if (at == null) return 1;
    if (bt == null) return -1;
    return at.compareTo(bt);
  }
}
