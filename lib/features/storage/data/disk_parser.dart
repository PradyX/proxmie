import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/disk.dart';

/// Reads a node's disk list and one disk's SMART report. Everything is
/// whitelisted: a device path, a health word from a closed vocabulary and
/// bounded attribute rows. Unreadable rows are skipped, never invented.
class DiskParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The node’s disk information is incomplete. These disks stay unknown rather than being shown as absent.',
  );
  static final device = RegExp(r'^/dev/[A-Za-z0-9][A-Za-z0-9._/-]{0,119}$');
  static final _control = RegExp(r'[\x00-\x1f\x7f]');

  static String? text(Object? value, {int maximum = 128}) {
    if (value is! String) return null;
    final trimmed = value.trim();
    if (trimmed.isEmpty ||
        trimmed.length > maximum ||
        _control.hasMatch(trimmed)) {
      return null;
    }
    return trimmed;
  }

  static int? number(Object? value, {int minimum = 0}) {
    final parsed = value is num
        ? value
        : value is String
        ? num.tryParse(value)
        : null;
    if (parsed == null || !parsed.isFinite) return null;
    final rounded = parsed.round();
    return rounded < minimum ? null : rounded;
  }

  static List<NodeDisk> disks(Object? data) {
    if (data is! List || data.length > 512) throw invalid;
    final seen = <String>{};
    final parsed = <NodeDisk>[];
    for (final row in data) {
      if (row is! Map) continue;
      final path = text(row['devpath']);
      if (path == null || !device.hasMatch(path) || !seen.add(path)) continue;
      parsed.add(
        NodeDisk(
          device: path,
          vendor: text(row['vendor']),
          model: text(row['model']),
          serial: text(row['serial'], maximum: 64),
          size: number(row['size'], minimum: 1),
          type: text(row['type'], maximum: 32),
          used: text(row['used'], maximum: 64),
          health: text(row['health'], maximum: 32),
        ),
      );
    }
    parsed.sort((a, b) => a.device.compareTo(b.device));
    return List.unmodifiable(parsed);
  }

  static SmartReport smart(
    Object? data, {
    required String device,
    required DateTime checkedAt,
  }) {
    if (data is! Map || !DiskParser.device.hasMatch(device)) throw invalid;
    final attributes = <SmartAttribute>[];
    final rows = data['attributes'];
    if (rows is List) {
      for (final row in rows.take(64)) {
        if (row is! Map) continue;
        final name = text(row['name']);
        if (name == null) continue;
        attributes.add(
          SmartAttribute(
            id: number(row['id']) ?? 0,
            name: name,
            value: number(row['value']),
            worst: number(row['worst']),
            threshold: number(row['threshold']),
            raw: text(row['raw'], maximum: 64),
            flags: text(row['flags'], maximum: 16),
          ),
        );
      }
    }
    final healthWord = text(data['health'], maximum: 32);
    final health = switch (healthWord?.toUpperCase()) {
      'PASSED' || 'OK' => SmartHealth.passed,
      'FAILED' || 'FAIL' || 'BAD' => SmartHealth.failing,
      _ => SmartHealth.unknown,
    };
    // An answer with neither a health word nor one readable row is not a
    // report. An unfamiliar health word is kept as unreadable, not discarded:
    // the server did answer, and the app does not translate it into a pass.
    if (healthWord == null && attributes.isEmpty) throw invalid;
    return SmartReport(
      device: device,
      checkedAt: checkedAt,
      health: health,
      type: text(data['type'], maximum: 32),
      attributes: List.unmodifiable(attributes),
    );
  }
}
