import 'dart:io';
import 'dart:typed_data';

import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import 'catalog_icon_cache.dart';

CatalogIconCache createCatalogIconCache() => FileCatalogIconCache();

/// Disposable public artwork, separate from the catalog and user preferences.
class FileCatalogIconCache implements CatalogIconCache {
  FileCatalogIconCache({Future<Directory> Function()? directory})
    : _directory = directory ?? getApplicationSupportDirectory;
  final Future<Directory> Function() _directory;
  Future<void> _writes = Future.value();
  Future<File> _file(Uri uri) async => File(
    p.join(
      (await _directory()).path,
      'community-scripts',
      'icons-v1',
      '${CatalogIconCache.key(uri)}.icon',
    ),
  );

  @override
  Future<Uint8List?> read(Uri uri) async {
    final file = await _file(uri);
    if (!await file.exists()) return null;
    final stat = await file.stat();
    if (stat.size > CatalogIconCache.maxBytes ||
        DateTime.now().difference(stat.modified) > CatalogIconCache.lifetime) {
      return null;
    }
    return file.readAsBytes();
  }

  @override
  Future<void> write(Uri uri, Uint8List bytes) {
    final next = _writes.then((_) => _write(uri, bytes));
    _writes = next.catchError((Object _) {});
    return next;
  }

  Future<void> _write(Uri uri, Uint8List bytes) async {
    if (bytes.isEmpty || bytes.length > CatalogIconCache.maxBytes) return;
    final target = await _file(uri);
    await target.parent.create(recursive: true);
    final partial = File('${target.path}.partial');
    try {
      await partial.writeAsBytes(bytes, flush: true);
      await partial.rename(target.path);
    } finally {
      if (await partial.exists()) await partial.delete();
    }
    final files = <(File, DateTime)>[];
    await for (final entry in target.parent.list(followLinks: false)) {
      if (entry is File &&
          RegExp(r'^[a-f0-9]{64}\.icon$').hasMatch(p.basename(entry.path))) {
        files.add((entry, (await entry.stat()).modified));
      }
    }
    files.sort((a, b) => a.$2.compareTo(b.$2));
    for (
      var index = 0;
      index < files.length - CatalogIconCache.maxFiles;
      index++
    ) {
      await files[index].$1.delete();
    }
  }
}
