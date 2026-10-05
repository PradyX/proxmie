/// A user-authored maintenance window: device-local, explicit about its
/// expiry, and honest about what it is — a note, not a server-side state.
class MaintenanceStep {
  const MaintenanceStep({
    required this.id,
    required this.text,
    this.done = false,
  });

  final String id;
  final String text;
  final bool done;

  MaintenanceStep copyWith({bool? done}) =>
      MaintenanceStep(id: id, text: text, done: done ?? this.done);

  Map<String, Object?> toMap() => {'id': id, 'text': text, 'done': done};

  static MaintenanceStep? fromMap(Object? value) {
    if (value is! Map) return null;
    final id = value['id'];
    if (id is! String || id.isEmpty || id.length > 40) return null;
    final text = value['text'];
    if (text is! String) return null;
    final clean = text.replaceAll(_control, ' ').trim();
    if (clean.isEmpty || clean.length > 120) return null;
    return MaintenanceStep(id: id, text: clean, done: value['done'] == true);
  }

  static MaintenanceStep? parse(Object? text) {
    if (text is! String) return null;
    final clean = text.replaceAll(_control, ' ').trim();
    if (clean.isEmpty || clean.length > 120) return null;
    return MaintenanceStep(id: _newId(), text: clean);
  }

  static final _control = RegExp(r'[\x00-\x1f\x7f]');
  static int _sequence = 0;

  static String _newId() {
    final stamp = DateTime.now().microsecondsSinceEpoch.toRadixString(36);
    return '$stamp-${_sequence++}';
  }
}

enum MaintenanceStatus { scheduled, active, expired }

class MaintenanceWindow {
  const MaintenanceWindow({
    required this.id,
    required this.title,
    this.note,
    this.startsAt,
    required this.expiresAt,
    this.steps = const [],
  });

  final String id;
  final String title;
  final String? note;

  /// null means the window is active immediately.
  final DateTime? startsAt;

  /// The moment the window stops applying. Expiry is a fact, not a promise.
  final DateTime expiresAt;

  final List<MaintenanceStep> steps;

  /// The window is expired at exactly [expiresAt]; a scheduled window is one
  /// whose start is still ahead, and everything else in between is active.
  MaintenanceStatus statusAt(DateTime now) {
    if (!now.isBefore(expiresAt)) return MaintenanceStatus.expired;
    final start = startsAt;
    if (start != null && now.isBefore(start)) {
      return MaintenanceStatus.scheduled;
    }
    return MaintenanceStatus.active;
  }

  int get doneSteps => steps.where((step) => step.done).length;

  MaintenanceWindow copyWith({List<MaintenanceStep>? steps}) =>
      MaintenanceWindow(
        id: id,
        title: title,
        note: note,
        startsAt: startsAt,
        expiresAt: expiresAt,
        steps: steps ?? this.steps,
      );

  Map<String, Object?> toMap() => {
    'id': id,
    'title': title,
    'note': note,
    'startsAt': startsAt?.toUtc().toIso8601String(),
    'expiresAt': expiresAt.toUtc().toIso8601String(),
    'steps': [for (final step in steps) step.toMap()],
  };

  /// Validates and rebuilds from stored JSON, keeping the stored id. Expired
  /// windows load normally — they stay visible and say so.
  static MaintenanceWindow? fromMap(Object? value) {
    if (value is! Map) return null;
    final id = value['id'];
    if (id is! String || id.isEmpty || id.length > 40) return null;
    final title = _cleanText(value['title'], max: 80);
    if (title == null) return null;
    final expires = _parseDate(value['expiresAt']);
    if (expires == null) return null;
    final starts = value['startsAt'] == null
        ? null
        : _parseDate(value['startsAt']);
    if (value['startsAt'] != null && starts == null) return null;
    final noteValue = value['note'];
    String? note;
    if (noteValue != null) {
      note = _cleanText(noteValue, max: 400);
      if (note == null) return null;
    }
    final rawSteps = value['steps'];
    final steps = <MaintenanceStep>[];
    if (rawSteps != null) {
      if (rawSteps is! List || rawSteps.length > maxSteps) return null;
      for (final raw in rawSteps) {
        final step = MaintenanceStep.fromMap(raw);
        if (step == null) return null;
        steps.add(step);
      }
    }
    return MaintenanceWindow(
      id: id,
      title: title,
      note: note,
      startsAt: starts,
      expiresAt: expires,
      steps: steps,
    );
  }

  static const maxSteps = 10;

  /// Validates exactly what the user typed. [now] gates the expiry: a window
  /// that has already expired cannot be created, but existing ones stay.
  static MaintenanceWindow? parse({
    required Object? title,
    Object? note,
    Object? startsAt,
    required Object? expiresAt,
    required DateTime now,
    List<Object?> steps = const [],
  }) {
    final cleanTitle = _cleanText(title, max: 80);
    if (cleanTitle == null) return null;
    if (expiresAt is! DateTime || !expiresAt.isAfter(now)) return null;
    DateTime? cleanStart;
    if (startsAt != null) {
      if (startsAt is! DateTime || !startsAt.isBefore(expiresAt)) return null;
      cleanStart = startsAt;
    }
    String? cleanNote;
    if (note != null) {
      cleanNote = _cleanText(note, max: 400);
      if (cleanNote == null) return null;
    }
    final cleanSteps = <MaintenanceStep>[];
    for (final raw in steps) {
      if (raw is! String || raw.trim().isEmpty) continue;
      final step = MaintenanceStep.parse(raw);
      if (step == null) return null;
      cleanSteps.add(step);
      if (cleanSteps.length > maxSteps) return null;
    }
    return MaintenanceWindow(
      id: _newId(),
      title: cleanTitle,
      note: cleanNote,
      startsAt: cleanStart,
      expiresAt: expiresAt,
      steps: cleanSteps,
    );
  }

  static String? _cleanText(Object? value, {required int max}) {
    if (value is! String) return null;
    final clean = value.replaceAll(_control, ' ').trim();
    if (clean.isEmpty || clean.length > max) return null;
    return clean;
  }

  static DateTime? _parseDate(Object? value) =>
      value is String ? DateTime.tryParse(value)?.toLocal() : null;

  static final _control = RegExp(r'[\x00-\x1f\x7f]');
  static int _sequence = 0;

  static String _newId() {
    final stamp = DateTime.now().microsecondsSinceEpoch.toRadixString(36);
    return '$stamp-${_sequence++}';
  }
}
