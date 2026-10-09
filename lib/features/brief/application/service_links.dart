import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../connections/application/live_connection_controller.dart';
import '../data/companion_pref_store.dart' show StringListPref;
import '../domain/service_address.dart';
import '../domain/service_icon.dart';
import 'guest_pins.dart' show companionPrefProvider;
import 'service_icons.dart' show serviceIconLibraryProvider;

/// A user-configured link to one of their own services (Heimdall, Jellyfin,
/// …). The URL is opened exactly as configured — no scanning when opening, no
/// assumed ports, no path rewriting. An icon is optional and only stored once
/// its artwork is on this device.
class ServiceLink {
  const ServiceLink({
    required this.id,
    required this.label,
    required this.url,
    this.icon,
    this.iconVariant = ServiceIconVariant.base,
  });

  final String id;
  final String label;
  final String url;

  /// Catalog slug of the chosen service icon, or null for a monogram tile.
  final String? icon;
  final ServiceIconVariant iconVariant;

  Map<String, Object?> toMap() => {
    'id': id,
    'label': label,
    'url': url,
    if (icon != null) 'icon': icon,
    if (icon != null && iconVariant != ServiceIconVariant.base)
      'iconVariant': iconVariant.storageName,
  };

  /// Validates and rebuilds from stored JSON, keeping the stored id. An icon
  /// that cannot be used is dropped on its own; the link is kept.
  static ServiceLink? fromMap(Object? value) {
    if (value is! Map) return null;
    final id = value['id'];
    if (id is! String || id.isEmpty || id.length > 40) return null;
    final parsed = parse(
      label: value['label'],
      url: value['url'],
      icon: value['icon'],
      iconVariant: value['iconVariant'],
    );
    if (parsed == null) return null;
    return ServiceLink(
      id: id,
      label: parsed.label,
      url: parsed.url,
      icon: parsed.icon,
      iconVariant: parsed.iconVariant,
    );
  }

  /// Validates exactly what the user typed. http is allowed: many lab
  /// services run plain http on the LAN — the port must be in the URL.
  static ServiceLink? parse({
    required Object? label,
    required Object? url,
    Object? icon,
    Object? iconVariant,
  }) {
    if (label is! String || url is! String) return null;
    final cleanLabel = label.replaceAll(_control, ' ').trim();
    if (cleanLabel.isEmpty || cleanLabel.length > 60) return null;
    // A raw space in a URL is a typo, not a host; require it encoded.
    if (url.length > 500 || _control.hasMatch(url) || url.contains(' ')) {
      return null;
    }
    final uri = Uri.tryParse(url);
    if (uri == null ||
        (uri.scheme != 'https' && uri.scheme != 'http') ||
        uri.host.isEmpty ||
        !dialableServiceHost(uri)) {
      return null;
    }
    final slug = validServiceIconSlug(icon) ? icon as String : null;
    return ServiceLink(
      id: _newId(),
      label: cleanLabel,
      url: url,
      icon: slug,
      iconVariant: slug == null
          ? ServiceIconVariant.base
          : ServiceIconVariant.fromStorage(iconVariant),
    );
  }

  static final _control = RegExp(r'[\x00-\x1f\x7f]');
  static int _sequence = 0;
  static String _newId() {
    final stamp = DateTime.now().microsecondsSinceEpoch.toRadixString(36);
    return '$stamp-${_sequence++}';
  }
}

final serviceLinksProvider =
    NotifierProvider<ServiceLinksController, List<ServiceLink>>(
      ServiceLinksController.new,
    );

/// Service links for the active connection. Nothing is reported until this
/// connection's stored list has loaded.
class ServiceLinksController extends Notifier<List<ServiceLink>> {
  static const _prefix = 'proxmie.service.links.v1.';
  String? _loadedFor;
  bool _loading = false;
  int _commits = 0;
  List<ServiceLink> _reported = const [];

  @override
  List<ServiceLink> build() {
    final identity = ref.watch(liveConnectionProvider).saved?.id;
    if (identity == null) {
      _loadedFor = null;
      _reported = const [];
      return const [];
    }
    if (_loadedFor == identity) return _reported;
    if (!_loading) {
      _loading = true;
      unawaited(_load(identity));
    }
    return const [];
  }

  /// The single commit path for reported state; keep build()'s copy in sync.
  void _commit(List<ServiceLink> links, String connectionId) {
    _commits++;
    _reported = links;
    _loadedFor = connectionId;
    state = links;
  }

  Future<void> _load(String connectionId) async {
    final commitsBefore = _commits;
    try {
      final values = await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).load();
      if (ref.read(liveConnectionProvider).saved?.id != connectionId) return;
      // A user action that committed while this read was in flight wins;
      // the older stored value must not clobber it.
      if (_commits != commitsBefore) return;
      final links = <ServiceLink>[];
      for (final value in values) {
        try {
          final decoded = jsonDecode(value) as Object?;
          final link = ServiceLink.fromMap(decoded);
          if (link != null) links.add(link);
        } on FormatException {
          continue;
        }
      }
      _commit(links, connectionId);
    } catch (_) {
      // Access or decode failed: start from an empty list rather than
      // guessing. The raw stored value is left untouched for later recovery.
      if (ref.read(liveConnectionProvider).saved?.id == connectionId &&
          _commits == commitsBefore) {
        _commit(const [], connectionId);
      }
    } finally {
      _loading = false;
    }
  }

  Future<void> add({
    required String label,
    required String url,
    String? icon,
    ServiceIconVariant iconVariant = ServiceIconVariant.base,
  }) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    final link = ServiceLink.parse(
      label: label,
      url: url,
      icon: icon,
      iconVariant: iconVariant,
    );
    if (link == null) return;
    await _saveAndCommit(connectionId, [..._reported, _withStoredIcon(link)]);
  }

  /// Changes an existing link in place, keeping its stored id and position:
  /// editing a service is never the same as removing and adding it again.
  Future<void> update({
    required String id,
    required String label,
    required String url,
    String? icon,
    ServiceIconVariant iconVariant = ServiceIconVariant.base,
  }) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    final index = _reported.indexWhere((link) => link.id == id);
    if (index == -1) return;
    final parsed = ServiceLink.parse(
      label: label,
      url: url,
      icon: icon,
      iconVariant: iconVariant,
    );
    if (parsed == null) return;
    final links = [..._reported];
    links[index] = _withStoredIcon(
      ServiceLink(
        id: id,
        label: parsed.label,
        url: parsed.url,
        icon: parsed.icon,
        iconVariant: parsed.iconVariant,
      ),
    );
    await _saveAndCommit(connectionId, links);
  }

  /// Moves a link to [index]. The stored order is the order the dashboard
  /// shows, so nothing else has to remember it.
  Future<void> move(String id, int index) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    final from = _reported.indexWhere((link) => link.id == id);
    if (connectionId == null || from == -1) return;
    final target = index.clamp(0, _reported.length - 1);
    if (target == from) return;
    final links = [..._reported];
    links.insert(target, links.removeAt(from));
    await _saveAndCommit(connectionId, links);
  }

  /// A link never claims artwork this device cannot draw: an icon is kept only
  /// while its bytes are stored. The link itself is saved either way.
  ServiceLink _withStoredIcon(ServiceLink link) {
    if (link.icon == null ||
        ref
            .read(serviceIconLibraryProvider)
            .isStored(link.icon, link.iconVariant)) {
      return link;
    }
    return ServiceLink(id: link.id, label: link.label, url: link.url);
  }

  Future<void> remove(String id) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    await _saveAndCommit(
      connectionId,
      _reported.where((link) => link.id != id).toList(),
    );
  }

  Future<void> _saveAndCommit(
    String connectionId,
    List<ServiceLink> links,
  ) async {
    _commit(links, connectionId);
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).save([for (final link in links) jsonEncode(link.toMap())]);
    } catch (_) {
      // In-memory list stays; persistence retries on the next change.
    }
  }

  /// Opens the exact configured URL in the system browser. No scanning, no
  /// port assumptions, no fallback candidate. Returns false when the system
  /// has no handler; nothing is retried. Removing a link leaves its downloaded
  /// icon in the local library, where another link may reuse it.
  Future<bool> open(ServiceLink link) async {
    final uri = Uri.tryParse(link.url);
    if (uri == null || (uri.scheme != 'https' && uri.scheme != 'http')) {
      return false;
    }
    return launchUrl(uri, mode: LaunchMode.externalApplication);
  }
}
