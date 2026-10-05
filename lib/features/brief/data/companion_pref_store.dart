import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Key-value persistence for user preferences that are not secrets (guest
/// pins, configured service links). Values are tiny JSON strings; a corrupt
/// value is preserved and surfaces as empty rather than being overwritten.
abstract interface class CompanionPrefStore {
  Future<String?> load(String key);
  Future<void> save(String key, String value);
}

class SecureCompanionPrefStore implements CompanionPrefStore {
  SecureCompanionPrefStore({FlutterSecureStorage? storage})
    : _storage =
          storage ??
          const FlutterSecureStorage(
            mOptions: MacOsOptions(
              accountName: 'proxmie.connections.v1',
              usesDataProtectionKeychain: false,
            ),
            aOptions: AndroidOptions(
              migrateWithBackup: true,
              resetOnError: false,
            ),
          );
  final FlutterSecureStorage _storage;

  @override
  Future<String?> load(String key) => _storage.read(key: key);

  @override
  Future<void> save(String key, String value) =>
      _storage.write(key: key, value: value);
}

/// A serial list of strings under one pref key, schema-tagged. Corrupt or
/// newer payloads surface as empty; the raw value is left untouched until a
/// user action overwrites it, so nothing is silently destroyed.
class StringListPref {
  const StringListPref({required this.store, required this.key});

  final CompanionPrefStore store;
  final String key;

  Future<List<String>> load() async {
    final raw = await store.load(key);
    if (raw == null || raw.isEmpty) return const [];
    try {
      final decoded = const JsonDecoder().convert(raw);
      if (decoded is! Map || decoded['schemaVersion'] != 1) return const [];
      final values = decoded['values'];
      if (values is! List) return const [];
      return [
        for (final value in values)
          if (value is String && value.length <= 512) value,
      ];
    } on FormatException {
      return const [];
    }
  }

  Future<void> save(Iterable<String> values) => store.save(
    key,
    const JsonEncoder().convert({
      'schemaVersion': 1,
      'values': values.take(200).toList(),
    }),
  );
}
