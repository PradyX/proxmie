import '../../companion/domain/companion_models.dart';

/// The status dimension of the guest list filter, shared by the live chips and
/// saved presets so both always speak the same vocabulary.
enum GuestStateFilter {
  all('All'),
  running('Running'),
  stopped('Stopped'),
  templates('Templates'),
  unknown('Unknown');

  const GuestStateFilter(this.label);

  final String label;
}

/// A named preset of the guest list's type + status filters. The preset stores
/// exactly the two filter dimensions the list exposes — never search text,
/// which is transient and would claim to mean more than it does.
class SavedGuestFilter {
  const SavedGuestFilter({
    required this.id,
    required this.name,
    this.kind,
    this.state = GuestStateFilter.all,
  });

  final String id;
  final String name;

  /// null means every type.
  final GuestKind? kind;

  final GuestStateFilter state;

  Map<String, Object?> toMap() => {
    'id': id,
    'name': name,
    'kind': kind?.name,
    'state': state.name,
  };

  /// Validates and rebuilds from stored JSON, keeping the stored id.
  static SavedGuestFilter? fromMap(Object? value) {
    if (value is! Map) return null;
    final id = value['id'];
    if (id is! String || id.isEmpty || id.length > 40) return null;
    final parsed = parse(
      name: value['name'],
      kindName: value['kind'],
      stateName: value['state'],
    );
    if (parsed == null) return null;
    return SavedGuestFilter(
      id: id,
      name: parsed.name,
      kind: parsed.kind,
      state: parsed.state,
    );
  }

  /// Validates exactly what the user named. Unknown kinds or states are
  /// rejected rather than silently widened to "all".
  static SavedGuestFilter? parse({
    required Object? name,
    Object? kindName,
    Object? stateName,
  }) {
    if (name is! String) return null;
    final clean = name.replaceAll(_control, ' ').trim();
    if (clean.isEmpty || clean.length > 40) return null;
    GuestKind? kind;
    if (kindName != null) {
      if (kindName is! String) return null;
      kind = _byName(GuestKind.values, kindName);
      if (kind == null) return null;
    }
    var state = GuestStateFilter.all;
    if (stateName != null) {
      if (stateName is! String) return null;
      final match = _byName(GuestStateFilter.values, stateName);
      if (match == null) return null;
      state = match;
    }
    return SavedGuestFilter(
      id: _newId(),
      name: clean,
      kind: kind,
      state: state,
    );
  }

  static T? _byName<T extends Enum>(List<T> values, String name) {
    for (final value in values) {
      if (value.name == name) return value;
    }
    return null;
  }

  static final _control = RegExp(r'[\x00-\x1f\x7f]');
  static int _sequence = 0;

  static String _newId() {
    final stamp = DateTime.now().microsecondsSinceEpoch.toRadixString(36);
    return '$stamp-${_sequence++}';
  }
}
