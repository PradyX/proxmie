import 'dart:typed_data';

import 'catalog_icon_cache.dart';

CatalogIconCache createCatalogIconCache() => _SessionCache();

class _SessionCache implements CatalogIconCache {
  @override
  Future<Uint8List?> read(Uri uri) async => null;
  @override
  Future<void> write(Uri uri, Uint8List bytes) async {}
}
