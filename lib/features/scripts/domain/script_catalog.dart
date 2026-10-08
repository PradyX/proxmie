enum ScriptTarget {
  createLxc('Create LXC'),
  createVm('Create VM'),
  guestAddon('Guest addon'),
  host('Host management'),
  unknown('Unknown target');

  const ScriptTarget(this.label);
  final String label;
}

enum UpstreamScriptStatus {
  listed('Listed upstream'),
  development('Development'),
  disabled('Disabled upstream'),
  deleted('Removed upstream'),
  unknown('Unknown status');

  const UpstreamScriptStatus(this.label);
  final String label;
}

class ScriptCategory {
  const ScriptCategory({required this.id, required this.name, this.order = 0});
  final String id, name;
  final int order;
  Map<String, Object?> toJson() => {
    'id': id,
    'name': name,
    'sort_order': order,
  };
}

/// Public metadata and constrained source provenance. Executable commands are
/// rebuilt separately from the validated source; scraped shell text is ignored.
class CommunityScript {
  CommunityScript({
    required this.id,
    required this.slug,
    required this.name,
    required this.description,
    required this.target,
    required this.status,
    required List<String> categories,
    required List<String> platforms,
    required List<String> executesOn,
    required List<String> architectures,
    this.source,
    this.icon,
    this.updated,
    this.privileged,
    this.updateable,
    this.preferDebian = false,
  }) : categories = List.unmodifiable(categories),
       platforms = List.unmodifiable(platforms),
       executesOn = List.unmodifiable(executesOn),
       architectures = List.unmodifiable(architectures);

  final String id, slug, name, description;
  final ScriptTarget target;
  final UpstreamScriptStatus status;
  final List<String> categories, platforms, executesOn, architectures;
  final Uri? source, icon;
  final DateTime? updated;
  final bool? privileged, updateable;
  final bool preferDebian;

  Uri get catalogUrl => Uri.https('community-scripts.org', '/scripts/$slug');

  /// execute_in identifies host families more accurately than platforms for
  /// PBS/PDM/PMG entries currently mislabeled "pve" by the public catalog.
  String get platformLabel {
    final otherHosts = executesOn.where(
      (p) => {'pbs', 'pdm', 'pmg'}.contains(p),
    );
    if (otherHosts.isNotEmpty && !executesOn.contains('pve')) {
      return otherHosts.map((p) => p.toUpperCase()).join(' / ');
    }
    if (platforms.isEmpty) return 'Platform unknown';
    return platforms
        .map(
          (p) => p == 'pve'
              ? 'Proxmox VE'
              : p == 'incus'
              ? 'Incus'
              : p.toUpperCase(),
        )
        .join(' / ');
  }

  String get integrationReason {
    if (status == UpstreamScriptStatus.deleted ||
        status == UpstreamScriptStatus.disabled) {
      return 'This script is unavailable upstream.';
    }
    if (status == UpstreamScriptStatus.development) {
      return 'This upstream development script has no verified Proxmie adapter.';
    }
    if (platformLabel == 'PBS' ||
        platformLabel == 'PDM' ||
        platformLabel == 'PMG' ||
        (platforms.isNotEmpty && !platforms.contains('pve'))) {
      return '$platformLabel installation is not supported by Proxmie.';
    }
    if (source == null || target == ScriptTarget.unknown) {
      return 'The script source or target could not be verified from the catalog.';
    }
    return switch (target) {
      ScriptTarget.host =>
        'Host changes need a separately reviewed node adapter and recovery checks.',
      ScriptTarget.guestAddon =>
        'Changing an existing guest needs a verified addon adapter and exact guest review.',
      _ =>
        'This entry has no reviewed Proxmie installation adapter. Browse its source and upstream requirements; catalog updates do not approve executable code.',
    };
  }

  Map<String, Object?> toJson() => {
    'id': id,
    'slug': slug,
    'name': name,
    'description': description,
    'target': target.name,
    'status': status.name,
    'categories': categories,
    'platforms': platforms,
    'execute_in': executesOn,
    'architectures': architectures,
    'source': source?.toString(),
    'icon': icon?.toString(),
    'updated': updated?.toUtc().toIso8601String(),
    'privileged': privileged,
    'updateable': updateable,
    if (preferDebian) 'preferDebian': true,
  };
}

class ScriptCatalog {
  ScriptCatalog({
    required List<ScriptCategory> categories,
    required List<CommunityScript> scripts,
    required this.fetchedAt,
    this.etag,
    this.lastModified,
  }) : categories = List.unmodifiable(categories),
       scripts = List.unmodifiable(scripts);

  static const schemaVersion = 1;
  static final source = Uri.https('community-scripts.org', '/categories', {
    'category': 'host-management',
  });
  final List<ScriptCategory> categories;
  final List<CommunityScript> scripts;
  final DateTime fetchedAt;
  final String? etag, lastModified;

  CommunityScript? entry(String slug) {
    for (final script in scripts) {
      if (script.slug == slug) return script;
    }
    return null;
  }

  ScriptCatalog checkedAt(DateTime at, {String? etag, String? lastModified}) =>
      ScriptCatalog(
        categories: categories,
        scripts: scripts,
        fetchedAt: at,
        etag: etag ?? this.etag,
        lastModified: lastModified ?? this.lastModified,
      );

  Map<String, Object?> toJson() => {
    'schemaVersion': schemaVersion,
    'source': source.toString(),
    'fetchedAt': fetchedAt.toUtc().toIso8601String(),
    'etag': etag,
    'lastModified': lastModified,
    'categories': categories.map((c) => c.toJson()).toList(),
    'scripts': scripts.map((s) => s.toJson()).toList(),
  };

  List<CommunityScript> filter({
    String query = '',
    String? category,
    ScriptTarget? target,
    bool favoritesOnly = false,
    Set<String> favorites = const {},
  }) {
    final terms = query
        .toLowerCase()
        .trim()
        .split(RegExp(r'\s+'))
        .where((s) => s.isNotEmpty);
    return scripts.where((script) {
      if (category != null && !script.categories.contains(category)) {
        return false;
      }
      if (target != null && script.target != target) return false;
      if (favoritesOnly && !favorites.contains(script.slug)) return false;
      final searchable =
          '${script.name} ${script.slug} ${script.description} ${script.platformLabel}'
              .toLowerCase();
      return terms.every(searchable.contains);
    }).toList();
  }
}

class CatalogFailure implements Exception {
  const CatalogFailure(this.message, {this.retryAfter});
  final String message;
  final Duration? retryAfter;
  @override
  String toString() => message;
}
