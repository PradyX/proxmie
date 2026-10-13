import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';

import 'appearance_preferences.dart';

abstract interface class AppearanceStore {
  Future<AppearancePreferences> load();
  Future<void> save(AppearancePreferences preferences);
}

class AppearanceStoreFailure implements Exception {
  const AppearanceStoreFailure({this.newerVersion = false});
  final bool newerVersion;
}

/// Cosmetic preferences use a separate appearance namespace and never touch
/// connection records or the legacy app_theme_mode setting.
class SecureAppearanceStore implements AppearanceStore {
  SecureAppearanceStore({FlutterSecureStorage? storage, this.storageKey = key})
    : _storage = storage ?? PlatformSecureStorage.appearancePreferences;

  static const key = 'proxmie.appearance.v1';
  final String storageKey;
  final FlutterSecureStorage _storage;

  @override
  Future<AppearancePreferences> load() async {
    final raw = await _storage.read(key: storageKey);
    if (raw == null) return const AppearancePreferences();
    if (raw.length > 8192) throw const AppearanceStoreFailure();
    final decoded = jsonDecode(raw);
    if (decoded is! Map<String, dynamic>) {
      throw const AppearanceStoreFailure();
    }
    final version = decoded['schemaVersion'];
    if (version is int && version > 1) {
      throw const AppearanceStoreFailure(newerVersion: true);
    }
    if (version is! int || version != 1) throw const AppearanceStoreFailure();
    return AppearancePreferences.fromJson(decoded);
  }

  @override
  Future<void> save(AppearancePreferences preferences) async {
    final raw = jsonEncode({'schemaVersion': 1, ...preferences.toJson()});
    await _storage.write(key: storageKey, value: raw);
    if (await _storage.read(key: storageKey) != raw) {
      throw const AppearanceStoreFailure();
    }
  }
}
