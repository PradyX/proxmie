// Service icons from the bundled dashboardicons.com catalog.
//
// The catalog is generated into `assets/service_icons.json` by
// `tools/icons/generate_service_icon_catalog.py`. Searching it happens on the
// device, so a typed service name never leaves the phone; only the icon the
// user actually picks is downloaded (and then kept on disk).
import 'dart:convert';

/// Which variant of a service's artwork is stored, and therefore which
/// background it must be drawn on.
///
/// [dark] is artwork drawn for dark surfaces (usually light-colored), [light]
/// is artwork drawn for light surfaces, and [base] is a single file that is
/// drawn on the theme's neutral surface.
enum ServiceIconVariant {
  base,
  dark,
  light;

  /// How the variant is stored in a service link. `base` is the default and
  /// is omitted from stored payloads.
  String get storageName => this == base ? '' : name;

  static ServiceIconVariant fromStorage(Object? value) {
    if (value == 'dark') return dark;
    if (value == 'light') return light;
    return base;
  }
}

/// A slug is used to build a CDN path, so it is checked before it is stored.
final RegExp _validSlug = RegExp(r'^[a-z0-9][a-z0-9._-]{0,59}$');

bool validServiceIconSlug(Object? value) =>
    value is String && _validSlug.hasMatch(value);

/// One icon in the catalog: its file name, search aliases, and (when the
/// project ships more than one) the dark and light artwork files.
class ServiceIconEntry {
  const ServiceIconEntry({
    required this.slug,
    this.aliases = const [],
    this.dark,
    this.light,
  });

  final String slug;
  final List<String> aliases;
  final String? dark;
  final String? light;

  /// A readable name for the picker, derived from the slug.
  String get title => serviceIconTitle(slug);

  /// The file that carries [variant]. A variant the catalog does not declare
  /// falls back to the base file, which is always present.
  String fileSlug(ServiceIconVariant variant) => switch (variant) {
    ServiceIconVariant.base => slug,
    ServiceIconVariant.dark => dark ?? slug,
    ServiceIconVariant.light => light ?? slug,
  };

  /// The variant to store for a surface. Dark surfaces prefer the dark
  /// artwork, then the light artwork (drawn on a light chip) — so an icon is
  /// never placed on a background it was not drawn for.
  ServiceIconVariant preferredVariant({required bool darkSurface}) {
    if (darkSurface) {
      if (dark != null) return ServiceIconVariant.dark;
      if (light != null) return ServiceIconVariant.light;
      return ServiceIconVariant.base;
    }
    if (light != null) return ServiceIconVariant.light;
    if (dark != null) return ServiceIconVariant.dark;
    return ServiceIconVariant.base;
  }

  /// Rebuilds one catalog entry. Entries the app cannot download are dropped
  /// by the catalog parser instead of being guessed around.
  static ServiceIconEntry? fromMap(Object? value) {
    if (value is! Map) return null;
    final slug = value['s'];
    if (!validServiceIconSlug(slug)) return null;
    final aliases = <String>[];
    final rawAliases = value['a'];
    if (rawAliases is List) {
      for (final alias in rawAliases) {
        if (aliases.length == 3) break;
        if (alias is! String) continue;
        final clean = alias.trim();
        if (clean.isEmpty || clean.length > 40) continue;
        aliases.add(clean);
      }
    }
    final dark = value['d'];
    final light = value['l'];
    return ServiceIconEntry(
      slug: slug as String,
      aliases: aliases,
      dark: validServiceIconSlug(dark) ? dark as String : null,
      light: validServiceIconSlug(light) ? light as String : null,
    );
  }
}

/// `home-assistant` → `Home Assistant`. Numbers and short names keep their
/// shape (`1panel`, `1337x`).
String serviceIconTitle(String slug) {
  final parts = slug.split(RegExp(r'[-_]')).where((part) => part.isNotEmpty);
  final words = [
    for (final part in parts) part[0].toUpperCase() + part.substring(1),
  ];
  return words.isEmpty ? slug : words.join(' ');
}

/// The bundled icon catalog, loaded once per session. Searchable fields are
/// normalized once here, so searching while a name is typed stays instant
/// even with a few thousand icons.
class ServiceIconCatalog {
  ServiceIconCatalog({required this.ref, required List<ServiceIconEntry> icons})
    : icons = List.unmodifiable(icons),
      _bySlug = {for (final icon in icons) icon.slug: icon},
      _index = [for (final icon in icons) _IndexedIcon(icon)];

  /// The pinned dashboard-icons revision every stored icon is downloaded from.
  final String ref;
  final List<ServiceIconEntry> icons;
  final Map<String, ServiceIconEntry> _bySlug;
  final List<_IndexedIcon> _index;

  ServiceIconEntry? operator [](String slug) => _bySlug[slug];

  int get length => icons.length;

  static ServiceIconCatalog? fromJsonString(String raw) {
    final Object? decoded;
    try {
      decoded = const JsonDecoder().convert(raw);
    } on FormatException {
      return null;
    }
    if (decoded is! Map || decoded['schemaVersion'] != 1) return null;
    final ref = decoded['ref'];
    if (ref is! String || !RegExp(r'^[a-f0-9]{40}$').hasMatch(ref)) return null;
    final rawIcons = decoded['icons'];
    if (rawIcons is! List) return null;
    final icons = <ServiceIconEntry>[];
    for (final value in rawIcons) {
      final icon = ServiceIconEntry.fromMap(value);
      if (icon != null) icons.add(icon);
    }
    if (icons.isEmpty) return null;
    return ServiceIconCatalog(ref: ref, icons: icons);
  }

  /// Ranks catalog entries against what the user typed. Lower scores are
  /// better: 0 is an exact name, 1 a whole-field prefix, 2 a word prefix and
  /// 3 a substring. Ties prefer the shorter slug, which is the canonical one
  /// (`plex` before `plex-requests`).
  List<ServiceIconEntry> search(String query, {int limit = 12}) {
    final needle = _normalize(query);
    if (needle.isEmpty) return const [];
    final scored = <(int, String, ServiceIconEntry)>[];
    for (final indexed in _index) {
      final score = _score(indexed.fields, needle);
      if (score == null) continue;
      scored.add((score, indexed.icon.slug, indexed.icon));
    }
    scored.sort((a, b) {
      if (a.$1 != b.$1) return a.$1.compareTo(b.$1);
      if (a.$2.length != b.$2.length) return a.$2.length.compareTo(b.$2.length);
      return a.$2.compareTo(b.$2);
    });
    return [for (final match in scored.take(limit)) match.$3];
  }

  /// The icon whose name is exactly what the user typed, if any. This is
  /// what lets a service load its icon while the name is still being typed.
  ServiceIconEntry? exactMatch(String query) {
    final needle = _normalize(query);
    if (needle.length < 3) return null;
    for (final indexed in _index) {
      if (_score(indexed.fields, needle) == 0) return indexed.icon;
    }
    return null;
  }

  static int? _score(List<String> fields, String needle) {
    var best = 4;
    for (final field in fields) {
      if (field.isEmpty) continue;
      if (field == needle) return 0;
      if (field.startsWith(needle)) {
        // A prefix that ends on a word boundary is stronger than one that
        // stops inside a word: "home ass" beats "homeass".
        best = best > 1 ? 1 : best;
      } else if (field
          .split(' ')
          .any((word) => word.startsWith(needle) && needle.length >= 3)) {
        best = best > 2 ? 2 : best;
      } else if (field.contains(needle) && needle.length >= 3) {
        best = best > 3 ? 3 : best;
      }
    }
    return best == 4 ? null : best;
  }

  static String _normalize(String value) =>
      value.toLowerCase().replaceAll(RegExp(r'[^a-z0-9]+'), ' ').trim();
}

class _IndexedIcon {
  _IndexedIcon(this.icon)
    : fields = [
        ServiceIconCatalog._normalize(icon.slug),
        ServiceIconCatalog._normalize(icon.title),
        for (final alias in icon.aliases) ServiceIconCatalog._normalize(alias),
      ];

  final ServiceIconEntry icon;
  final List<String> fields;
}
