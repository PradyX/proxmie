import 'guest_configuration.dart';

bool validSnapshotName(String name) =>
    name != 'current' &&
    name != 'vzdump' &&
    RegExp(r'^[A-Za-z][A-Za-z0-9_-]{0,39}$').hasMatch(name);

class GuestSnapshot {
  const GuestSnapshot(
    this.name,
    this.description,
    this.createdAt,
    this.ready,
    this.includesMemory,
  );
  final String name, description;
  final DateTime? createdAt;
  final bool ready, includesMemory;
}

class GuestSnapshots {
  const GuestSnapshots(this.entries, this.canCreate);
  final List<GuestSnapshot> entries;
  final bool canCreate;
  factory GuestSnapshots.parse(Object? data) {
    if (data is! Map || data['snapshots'] is! List || data['feature'] is! Map) {
      throw managementInvalid;
    }
    final entries = <GuestSnapshot>[];
    final seen = <String>{};
    for (final row in data['snapshots'] as List) {
      if (row is! Map || row['name'] is! String) throw managementInvalid;
      final name = row['name'] as String;
      if (name == 'current') continue;
      if (!validSnapshotName(name) || !seen.add(name)) throw managementInvalid;
      final description = row['description'] ?? '';
      if (description is! String ||
          description.length > 4096 ||
          RegExp(r'[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]').hasMatch(description)) {
        throw managementInvalid;
      }
      final time = row['snaptime'];
      entries.add(
        GuestSnapshot(
          name,
          description,
          time is num && time.isFinite && time > 0 && time < 253402300799
              ? DateTime.fromMillisecondsSinceEpoch(
                  (time * 1000).round(),
                  isUtc: true,
                )
              : null,
          row['snapstate'] == null,
          row['vmstate'] == 1 || row['vmstate'] == true,
        ),
      );
    }
    entries.sort((a, b) => b.name.compareTo(a.name));
    final feature = data['feature'] as Map;
    return GuestSnapshots(
      List.unmodifiable(entries),
      feature['hasFeature'] == 1 || feature['hasFeature'] == true,
    );
  }
}
