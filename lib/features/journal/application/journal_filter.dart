import '../domain/journal_entry.dart';

/// What the viewer keeps visible. Everything here is client-side over an
/// already-bounded page; the API contract for server-side filtering on the
/// deployed build is not assumed.
enum JournalSourceFilter { all, kernel, services }

enum JournalSeverityFilter {
  all('All severities'),
  problems('Problems only'),
  warningsAndUp('Warning and above'),
  errorsAndUp('Error and above');

  const JournalSeverityFilter(this.label);
  final String label;

  bool matches(JournalSeverity severity) => switch (this) {
    JournalSeverityFilter.all => true,
    JournalSeverityFilter.problems => severity.isProblem,
    // Higher severity is a LOWER enum index (emergency=0 … debug=7,
    // unknown=8). Unknown never passes a severity band.
    JournalSeverityFilter.warningsAndUp =>
      severity != JournalSeverity.unknown &&
          severity.index <= JournalSeverity.warning.index,
    JournalSeverityFilter.errorsAndUp =>
      severity != JournalSeverity.unknown &&
          severity.index <= JournalSeverity.error.index,
  };
}

class JournalViewFilter {
  const JournalViewFilter({
    this.severity = JournalSeverityFilter.all,
    this.source = JournalSourceFilter.all,
    this.search = '',
  });

  final JournalSeverityFilter severity;
  final JournalSourceFilter source;

  /// Case-insensitive substring over the capped message and source label.
  /// Kept as the user typed it in state; matching lowercases a copy.
  final String search;

  bool get _hasSearch => search.trim().isNotEmpty;

  JournalViewFilter withSearch(String value) =>
      JournalViewFilter(severity: severity, source: source, search: value);

  JournalViewFilter copyWithClearSearch() =>
      JournalViewFilter(severity: severity, source: source);

  JournalViewFilter withSeverity(JournalSeverityFilter value) =>
      JournalViewFilter(severity: value, source: source, search: search);

  JournalViewFilter withSource(JournalSourceFilter value) =>
      JournalViewFilter(severity: severity, source: value, search: search);

  bool matches(JournalEntry entry) {
    if (!severity.matches(entry.severity)) return false;
    switch (source) {
      case JournalSourceFilter.all:
        break;
      case JournalSourceFilter.kernel:
        if (!entry.kernel) return false;
      case JournalSourceFilter.services:
        if (entry.kernel) return false;
    }
    if (!_hasSearch) return true;
    final needle = search.trim().toLowerCase();
    final sourceLabel = entry.kernel
        ? 'kernel'
        : entry.unit ?? entry.identifier ?? '';
    return entry.message.toLowerCase().contains(needle) ||
        sourceLabel.toLowerCase().contains(needle);
  }

  List<JournalEntry> apply(Iterable<JournalEntry> entries) =>
      entries.where(matches).toList(growable: false);
}
