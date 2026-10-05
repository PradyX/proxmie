import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/services.dart' show rootBundle;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/service_icon_store.dart';
import '../data/service_icon_store_platform.dart';
import '../domain/service_icon.dart';

/// The bundled catalog as raw JSON. Tests override this instead of reading
/// the asset, so icon behaviour is exercised without touching the app bundle.
final serviceIconCatalogProvider = Provider<Future<String> Function()>(
  (ref) =>
      () => rootBundle.loadString('assets/service_icons.json'),
);

final serviceIconStoreProvider = Provider<ServiceIconStore>(
  (ref) => createServiceIconStore(),
);

class ServiceIconLibrary {
  const ServiceIconLibrary({
    this.catalog,
    this.icons = const {},
    this.ready = false,
    this.degraded = false,
  });

  final ServiceIconCatalog? catalog;

  /// File slug → stored PNG bytes for icons on this device.
  final Map<String, Uint8List> icons;

  /// Whether the stored-icon scan finished.
  final bool ready;

  /// Whether the catalog itself could not be read, so no icon can be picked
  /// or drawn. Tiles keep showing monograms, which is never wrong.
  final bool degraded;

  /// Bytes for a link's stored icon, or null when it is not on this device.
  Uint8List? bytesFor(String? slug, ServiceIconVariant variant) {
    if (slug == null) return null;
    final entry = catalog?[slug];
    if (entry == null) return null;
    return icons[entry.fileSlug(variant)];
  }

  bool isStored(String? slug, ServiceIconVariant variant) =>
      bytesFor(slug, variant) != null;
}

final serviceIconLibraryProvider =
    NotifierProvider<ServiceIconLibraryController, ServiceIconLibrary>(
      ServiceIconLibraryController.new,
    );

/// Owns the catalog and the icons downloaded for it. Loading is lazy and
/// idempotent; a failure leaves the app fully usable with monograms.
class ServiceIconLibraryController extends Notifier<ServiceIconLibrary> {
  bool _loading = false;
  final Set<String> _downloading = {};

  @override
  ServiceIconLibrary build() {
    if (!_loading) {
      _loading = true;
      unawaited(_load());
    }
    return const ServiceIconLibrary();
  }

  Future<void> _load() async {
    String? raw;
    try {
      raw = await ref.read(serviceIconCatalogProvider)();
    } catch (_) {
      raw = null;
    }
    final catalog = raw == null ? null : ServiceIconCatalog.fromJsonString(raw);
    var icons = const <String, Uint8List>{};
    try {
      icons = await ref.read(serviceIconStoreProvider).scan();
    } catch (_) {
      // An unreadable library means "no icons yet", nothing more.
    }
    state = ServiceIconLibrary(
      catalog: catalog,
      icons: icons,
      ready: true,
      degraded: catalog == null,
    );
  }

  List<ServiceIconEntry> search(String query, {int limit = 12}) =>
      state.catalog?.search(query, limit: limit) ?? const [];

  /// The icon whose name is exactly what the user typed, if any.
  ServiceIconEntry? exactMatch(String query) =>
      state.catalog?.exactMatch(query);

  /// Downloads and stores [entry]'s artwork for [variant]. Returns whether the
  /// icon is available afterwards. Downloads are never repeated for an icon
  /// that is already stored, and a failure is not retried automatically.
  Future<bool> acquire(
    ServiceIconEntry entry,
    ServiceIconVariant variant,
  ) async {
    final catalog = state.catalog;
    if (catalog == null) return false;
    final fileSlug = entry.fileSlug(variant);
    if (state.icons.containsKey(fileSlug)) return true;
    if (!_downloading.add(fileSlug)) return false;
    try {
      final bytes = await ref
          .read(serviceIconStoreProvider)
          .download(fileSlug, ref: catalog.ref);
      if (bytes == null) return false;
      state = ServiceIconLibrary(
        catalog: catalog,
        icons: {...state.icons, fileSlug: bytes},
        ready: state.ready,
      );
      return true;
    } finally {
      _downloading.remove(fileSlug);
    }
  }
}
