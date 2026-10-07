import 'dart:io';
import 'dart:convert';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import 'catalog_parser.dart';
import 'catalog_store.dart';
import '../domain/script_catalog.dart';

CatalogStore createCatalogStore() => FileCatalogStore();

/// Public display metadata belongs in app-private files, not the credential
/// Keychain. Atomic replacement leaves the previous file intact on failure.
class FileCatalogStore implements CatalogStore {
  FileCatalogStore({Future<Directory> Function()? directory})
    : _directory = directory ?? getApplicationSupportDirectory;
  final Future<Directory> Function() _directory;
  Future<File> _file() async => File(
    p.join((await _directory()).path, 'community-scripts', 'catalog-v1.json'),
  );

  @override
  Future<String?> read() async {
    final file = await _file();
    if (!await file.exists()) return null;
    if (await file.length() > CatalogParser.maxBytes) {
      throw CatalogParser.changed;
    }
    return file.readAsString();
  }

  @override
  Future<void> write(String value) async {
    if (utf8.encode(value).length > CatalogParser.maxBytes) {
      throw CatalogParser.changed;
    }
    // Validate before touching disk; a torn/invalid response cannot replace a
    // good cache even when the store is used independently of the controller.
    CatalogParser.fromCache(value);
    final target = await _file();
    await target.parent.create(recursive: true);
    final temporary = File('${target.path}.partial');
    try {
      await temporary.writeAsString(value, flush: true);
      await temporary.rename(target.path);
    } catch (_) {
      if (await temporary.exists()) await temporary.delete();
      throw const CatalogFailure(
        'The catalog could not be saved on this device.',
      );
    }
  }
}
