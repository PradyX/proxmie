import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';
import 'package:proxmie/storage/secure_storage.dart';

abstract interface class ThemeModeStore {
  Future<ThemeMode> load();
  Future<void> save(ThemeMode mode);
}

class SecureThemeModeStore implements ThemeModeStore {
  SecureThemeModeStore({
    FlutterSecureStorage? storage,
    this.storageKey = key,
    this.readLegacyMode = true,
  }) : _storage = storage ?? PlatformSecureStorage.appearancePreferences;

  static const key = 'proxmie.theme-mode.v1';
  final FlutterSecureStorage _storage;
  final String storageKey;
  final bool readLegacyMode;

  ThemeMode _mode(Object? value) => ThemeMode.values.firstWhere(
    (mode) => mode.name == value,
    orElse: () => ThemeMode.system,
  );

  Map<String, dynamic> _decode(String raw) {
    if (raw.length > 8192) {
      throw const FormatException('Invalid theme preferences');
    }
    final value = jsonDecode(raw);
    if (value is! Map<String, dynamic> ||
        value['schemaVersion'] is! int ||
        value['schemaVersion'] != 1) {
      throw const FormatException('Unsupported theme preferences');
    }
    return value;
  }

  @override
  Future<ThemeMode> load() async {
    final raw = await _storage.read(key: storageKey);
    if (raw != null) return _mode(_decode(raw)['mode']);
    if (!readLegacyMode) return ThemeMode.system;
    // Read-only migration preserves an existing choice. Never delete or
    // rewrite the original appearance service or any other app's records.
    try {
      return _mode(
        (await SecureStorage.instance.read('app_theme_mode'))?['mode'],
      );
    } catch (_) {
      return ThemeMode.system;
    }
  }

  @override
  Future<void> save(ThemeMode mode) async {
    final existing = await _storage.read(key: storageKey);
    if (existing != null) _decode(existing);
    final raw = jsonEncode({'schemaVersion': 1, 'mode': mode.name});
    await _storage.write(key: storageKey, value: raw);
    if (await _storage.read(key: storageKey) != raw) {
      throw const FormatException('Theme preference could not be verified');
    }
  }
}
