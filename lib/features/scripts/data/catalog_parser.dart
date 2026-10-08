import 'dart:convert';

import '../domain/script_catalog.dart';

abstract final class CatalogParser {
  static const maxBytes = 3 * 1024 * 1024;
  static const maxEntries = 2500;
  static final _slug = RegExp(r'^[a-z0-9][a-z0-9_-]{0,99}$');
  static final _id = RegExp(r'^[a-zA-Z0-9_-]{1,100}$');
  static const changed = CatalogFailure(
    'The upstream catalog format changed or was incomplete. Your last usable catalog was kept.',
  );

  /// The public page embeds React Flight data as JSON string literals. Decode
  /// those literals without evaluating JavaScript or assuming a module id.
  /// Parse only the initData JSON object, ignoring unrelated Flight records.
  static ScriptCatalog fromPage(
    String html,
    DateTime at, {
    String? etag,
    String? lastModified,
  }) {
    if (utf8.encode(html).length > maxBytes) throw changed;
    final chunks = RegExp(
      r'self\.__next_f\.push\(\[1,("(?:[^"\\]|\\.)*")\]\)',
    ).allMatches(html);
    final flight = StringBuffer();
    for (final chunk in chunks) {
      final literal = jsonDecode(chunk.group(1)!);
      if (literal is String) flight.write(literal);
    }
    final data = flight.toString();
    final marker = RegExp(r'"initData"\s*:\s*\{').firstMatch(data);
    if (marker == null) throw changed;
    final start = marker.end - 1;
    final end = _objectEnd(data, start);
    final Object? decoded;
    try {
      decoded = jsonDecode(data.substring(start, end));
    } on FormatException {
      throw changed;
    }
    if (decoded is! Map) throw changed;
    return _catalog(
      decoded,
      at,
      cache: false,
      etag: safeValidator(etag),
      lastModified: safeValidator(lastModified),
    );
  }

  static int _objectEnd(String text, int start) {
    var depth = 0, quoted = false, escaped = false;
    for (var i = start; i < text.length; i++) {
      final c = text[i];
      if (quoted) {
        if (escaped) {
          escaped = false;
        } else if (c == '\\') {
          escaped = true;
        } else if (c == '"') {
          quoted = false;
        }
      } else if (c == '"') {
        quoted = true;
      } else if (c == '{') {
        depth++;
      } else if (c == '}' && --depth == 0) {
        return i + 1;
      }
    }
    throw changed;
  }

  static ScriptCatalog fromCache(String raw) {
    if (utf8.encode(raw).length > maxBytes) throw changed;
    final Object? data;
    try {
      data = jsonDecode(raw);
    } on FormatException {
      throw changed;
    }
    if (data is! Map ||
        data['schemaVersion'] != ScriptCatalog.schemaVersion ||
        data['source'] != ScriptCatalog.source.toString()) {
      throw changed;
    }
    final at = DateTime.tryParse(
      data['fetchedAt'] is String ? data['fetchedAt'] : '',
    );
    if (at == null) throw changed;
    return _catalog(
      data,
      at,
      cache: true,
      etag: safeValidator(data['etag']),
      lastModified: safeValidator(data['lastModified']),
    );
  }

  static ScriptCatalog _catalog(
    Map data,
    DateTime at, {
    required bool cache,
    String? etag,
    String? lastModified,
  }) {
    final rawCategories = data['categories'], rawScripts = data['scripts'];
    if (rawCategories is! List ||
        rawCategories.isEmpty ||
        rawCategories.length > 100 ||
        rawScripts is! List ||
        rawScripts.isEmpty ||
        rawScripts.length > maxEntries) {
      throw changed;
    }
    final categories = <String, ScriptCategory>{};
    for (final raw in rawCategories) {
      if (raw is! Map ||
          !_validId(raw['id']) ||
          _text(raw['name'], 200).isEmpty) {
        throw changed;
      }
      final id = raw['id'] as String;
      categories[id] = ScriptCategory(
        id: id,
        name: _text(raw['name'], 200),
        order: raw['sort_order'] is int ? raw['sort_order'] : 0,
      );
    }
    final scripts = <String, CommunityScript>{};
    final ids = <String, String>{};
    for (final raw in rawScripts) {
      if (raw is! Map ||
          !_validId(raw['id']) ||
          !validSlug(raw['slug']) ||
          _text(raw['name'], 200).isEmpty) {
        throw changed;
      }
      final slug = raw['slug'] as String, id = raw['id'] as String;
      final categoryIds = _strings(raw['categories']);
      if (raw['categories'] != null && raw['categories'] is! List ||
          categoryIds.any((c) => !categories.containsKey(c))) {
        throw changed;
      }
      if (categoryIds.isEmpty) {
        const uncategorized = 'proxmie-uncategorized';
        categories.putIfAbsent(
          uncategorized,
          () => const ScriptCategory(
            id: uncategorized,
            name: 'Uncategorized',
            order: 1000,
          ),
        );
        categoryIds.add(uncategorized);
      }
      final expand = raw['expand'];
      final type = expand is Map ? expand['type'] : null;
      final typeName = type is Map ? type['type'] : null;
      final target = cache
          ? _targetName(raw['target'])
          : switch (typeName) {
              'lxc' => ScriptTarget.createLxc,
              'vm' => ScriptTarget.createVm,
              'addon' => ScriptTarget.guestAddon,
              'pve' => ScriptTarget.host,
              _ => ScriptTarget.unknown,
            };
      final status = cache
          ? _statusName(raw['status'])
          : raw['is_deleted'] == true
          ? UpstreamScriptStatus.deleted
          : raw['is_disabled'] == true
          ? UpstreamScriptStatus.disabled
          : raw['is_dev'] == true
          ? UpstreamScriptStatus.development
          : raw['is_dev'] == false &&
                raw['is_disabled'] == false &&
                raw['is_deleted'] == false
          ? UpstreamScriptStatus.listed
          : UpstreamScriptStatus.unknown;
      final source = cache
          ? sourceUrl(raw['source'])
          : _sourceFromCommand(raw['install_command']);
      final previous = scripts[slug];
      if (ids.containsKey(id) && ids[id] != slug) throw changed;
      ids[id] = slug;
      if (previous != null &&
          (previous.id != id ||
              previous.target != target ||
              previous.source != source ||
              previous.status != status)) {
        throw changed;
      }
      scripts[slug] = CommunityScript(
        id: id,
        slug: slug,
        name: _text(raw['name'], 200),
        description: _text(raw['description'], 12000),
        target: target,
        status: status,
        categories: {...?previous?.categories, ...categoryIds}.toList(),
        platforms: _strings(raw['platforms']),
        executesOn: _strings(raw['execute_in']),
        architectures: _strings(raw['architectures']),
        source: source,
        icon: iconUrl(cache ? raw['icon'] : raw['logo']),
        updated: DateTime.tryParse(
          (cache ? raw['updated'] : raw['script_updated']) is String
              ? (cache ? raw['updated'] : raw['script_updated'])
              : '',
        ),
        privileged: raw['privileged'] is bool ? raw['privileged'] : null,
        updateable: raw['updateable'] is bool ? raw['updateable'] : null,
        preferDebian: cache
            ? raw['preferDebian'] == true
            : raw['install_command'] is String &&
                  (raw['install_command'] as String).startsWith(
                    "var_os='debian' bash -c",
                  ),
      );
    }
    final sortedCategories = categories.values.toList()
      ..sort((a, b) => a.order.compareTo(b.order));
    final sortedScripts = scripts.values.toList()
      ..sort((a, b) => a.name.toLowerCase().compareTo(b.name.toLowerCase()));
    return ScriptCatalog(
      categories: sortedCategories,
      scripts: sortedScripts,
      fetchedAt: at,
      etag: etag,
      lastModified: lastModified,
    );
  }

  static ScriptTarget _targetName(Object? raw) =>
      ScriptTarget.values.where((t) => t.name == raw).firstOrNull ??
      ScriptTarget.unknown;
  static UpstreamScriptStatus _statusName(Object? raw) =>
      UpstreamScriptStatus.values.where((t) => t.name == raw).firstOrNull ??
      UpstreamScriptStatus.unknown;
  static bool validSlug(Object? value) =>
      value is String && _slug.hasMatch(value);
  static bool _validId(Object? value) => value is String && _id.hasMatch(value);
  static List<String> _strings(Object? value) => value is List
      ? value
            .whereType<String>()
            .where((v) => _id.hasMatch(v))
            .take(100)
            .toSet()
            .toList()
      : [];

  static String _text(Object? raw, int limit) {
    if (raw is! String || raw.startsWith(RegExp(r'\$[0-9a-f]+$'))) return '';
    final cleaned = raw
        .replaceAll(
          RegExp(r'<(script|style)\b[^>]*>[\s\S]*?</\1>', caseSensitive: false),
          '',
        )
        .replaceAll(RegExp(r'<[^>]*>'), ' ')
        .replaceAll('&amp;', '&')
        .replaceAll('&lt;', '<')
        .replaceAll('&gt;', '>')
        .replaceAll('&quot;', '"')
        .replaceAll('&#39;', "'")
        .replaceAll('&nbsp;', ' ')
        .replaceAll(RegExp(r'[\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069]'), ' ')
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();
    return cleaned.length <= limit
        ? cleaned
        : '${cleaned.substring(0, limit)}…';
  }

  static String? safeValidator(Object? raw) =>
      raw is String &&
          raw.isNotEmpty &&
          raw.length <= 512 &&
          !RegExp(r'[\x00-\x1f\x7f]').hasMatch(raw)
      ? raw
      : null;

  /// Extract only a constrained source link. Never keep, interpret or execute
  /// any other part of install_command, including environment assignments.
  static Uri? _sourceFromCommand(Object? raw) {
    if (raw is! String || raw.length > 4096) return null;
    final urls =
        RegExp(r'https://raw\.githubusercontent\.com/[A-Za-z0-9/._-]+\.sh')
            .allMatches(raw)
            .map((m) => sourceUrl(m.group(0)))
            .whereType<Uri>()
            .toSet();
    return urls.length == 1 ? urls.single : null;
  }

  static Uri? sourceUrl(Object? raw) {
    final uri = _https(raw);
    if (uri == null) return null;
    const path =
        r'/community-scripts/(ProxmoxVE|DevScripts|Incus)/(main|[a-f0-9]{40})/(ct|vm|install|tools(?:/[a-z]+)?|misc|turnkey)/[a-zA-Z0-9_.-]+\.sh';
    if (uri.host == 'github.com') {
      final rawPath = uri.path.replaceFirst('/blob/', '/');
      return RegExp('^$path\$').hasMatch(rawPath) && uri.path.contains('/blob/')
          ? uri
          : null;
    }
    if (uri.host != 'raw.githubusercontent.com' ||
        !RegExp('^$path\$').hasMatch(uri.path)) {
      return null;
    }
    final parts = uri.pathSegments;
    return Uri.https(
      'github.com',
      '/${parts.take(2).join('/')}/blob/${parts.skip(2).join('/')}',
    );
  }

  static Uri? iconUrl(Object? raw) {
    final uri = _https(raw);
    if (uri == null) return null;
    if (uri.host == 'cdn.jsdelivr.net' &&
        RegExp(
          r'^/gh/selfhst/icons(?:@(main|[a-f0-9]{40}))?/(webp|png)/[a-zA-Z0-9_.-]+\.(webp|png)$',
        ).hasMatch(uri.path)) {
      return uri;
    }
    return null;
  }

  static Uri? _https(Object? raw) {
    if (raw is! String ||
        raw.length > 512 ||
        RegExp(r'/\.{1,2}(?:/|$)').hasMatch(raw)) {
      return null;
    }
    final uri = Uri.tryParse(raw);
    if (uri == null ||
        uri.scheme != 'https' ||
        uri.userInfo.isNotEmpty ||
        uri.hasQuery ||
        uri.hasFragment ||
        uri.port != 443 ||
        uri.pathSegments.any((p) => p == '..' || p == '.')) {
      return null;
    }
    return uri;
  }
}
