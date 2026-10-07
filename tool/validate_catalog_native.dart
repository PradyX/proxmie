// flutter run --debug -d <device> -t tool/validate_catalog_native.dart
// Fetch the real public catalog and exercise isolated native file/Keychain
// persistence. This tool never reads a saved Proxmox credential or contacts a
// Proxmox node, and cleans only its own validation directory and preference.
import 'dart:convert';
import 'dart:io';

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_cache_io.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_repository.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/data/catalog_repository.dart';
import 'package:proxmie/features/scripts/data/catalog_store_io.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    const MaterialApp(
      home: Scaffold(
        body: Center(child: Text('Validating the public script catalog…')),
      ),
    ),
  );
  final repository = PublicCatalogRepository();
  PublicCatalogIconRepository? icons;
  PublicCatalogIconRepository? offlineIcons;
  const prefKey = 'proxmie.validation.scripts.favorites.v1';
  Directory? directory;
  var passed = false;
  var entries = 0, categories = 0;
  try {
    directory = Directory(
      p.join(
        (await getApplicationSupportDirectory()).path,
        'catalog-validation',
      ),
    );
    final store = FileCatalogStore(directory: () async => directory!);
    final response = await repository.fetch(cancellation: CancelToken());
    final catalog = CatalogParser.fromPage(
      response.html!,
      DateTime.now(),
      etag: response.etag,
      lastModified: response.lastModified,
    );
    entries = catalog.scripts.length;
    categories = catalog.categories.length;
    if (catalog.entry('adguard') == null || catalog.entry('haos-vm') == null) {
      throw const FormatException();
    }
    final raw = jsonEncode(catalog.toJson());
    await store.write(raw);
    // Independently instantiated reader: production filesystem path and schema.
    final restored = CatalogParser.fromCache(
      (await FileCatalogStore(directory: () async => directory!).read())!,
    );
    if (restored.scripts.length != entries ||
        restored.entry('adguard')?.source != catalog.entry('adguard')?.source ||
        raw.contains('install_command')) {
      throw const FormatException();
    }
    try {
      await store.write('{"schemaVersion":99}');
    } catch (_) {
      /* Expected; verify preserved bytes next. */
    }
    if (await store.read() != raw) throw const FormatException();
    final iconUri = catalog.entry('adguard')?.icon;
    if (iconUri == null) throw const FormatException();
    final iconCache = FileCatalogIconCache(directory: () async => directory!);
    icons = PublicCatalogIconRepository(cache: iconCache);
    final artwork = await icons.load(iconUri);
    if (artwork == null || !PublicCatalogIconRepository.validRaster(artwork)) {
      throw const FormatException();
    }
    // An independently instantiated reader with HTTP disabled proves that
    // the native artwork cache survives the repository's lifetime.
    final disabledHttp = Dio()..close(force: true);
    offlineIcons = PublicCatalogIconRepository(
      cache: FileCatalogIconCache(directory: () async => directory!),
      dio: disabledHttp,
    );
    final restoredArtwork = await offlineIcons.load(iconUri);
    if (restoredArtwork == null ||
        base64Encode(restoredArtwork) != base64Encode(artwork)) {
      throw const FormatException();
    }
    final preferences = _ValidationPreferences(prefKey);
    final favorites = ScriptFavoritesController(preferences);
    var savedSlugs = const <String>{};
    favorites.addListener((value) => savedSlugs = value.slugs);
    await favorites.load();
    if (!savedSlugs.contains('adguard')) {
      await favorites.toggle('adguard');
    }
    favorites.dispose();
    final reopened = ScriptFavoritesController(preferences);
    reopened.addListener((value) => savedSlugs = value.slugs);
    await reopened.load();
    if (!savedSlugs.contains('adguard')) {
      throw const FormatException();
    }
    reopened.dispose();
    passed = true;
  } catch (_) {
    // Only fixed, safe failure text; no raw transport or platform exceptions.
    passed = false;
  } finally {
    repository.close();
    icons?.close();
    offlineIcons?.close();
    try {
      await PlatformSecureStorage.connectionRecords.delete(key: prefKey);
      if (directory != null && await directory.exists()) {
        await directory.delete(recursive: true);
      }
    } catch (_) {
      passed = false;
    }
  }
  debugPrint(
    'PROXMIE_CATALOG_VALIDATION ${jsonEncode({'platform': Platform.operatingSystem, 'passed': passed, 'entries': entries, 'categories': categories, 'lastGoodPreserved': passed, 'favoritesRestored': passed, 'iconFetchedAndRestoredOffline': passed, 'isolatedRecordsRemoved': passed, 'serverContacted': false})}',
  );
  runApp(
    MaterialApp(
      home: Scaffold(
        body: Center(
          child: Text(
            passed
                ? 'Catalog validation passed: $entries scripts, $categories categories.'
                : 'Catalog validation failed. Review the safe validation receipt.',
          ),
        ),
      ),
    ),
  );
}

class _ValidationPreferences implements CompanionPrefStore {
  const _ValidationPreferences(this.key);
  final String key;
  @override
  Future<String?> load(String _) =>
      PlatformSecureStorage.connectionRecords.read(key: key);
  @override
  Future<void> save(String _, String value) =>
      PlatformSecureStorage.connectionRecords.write(key: key, value: value);
}
