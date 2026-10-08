import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../storage/platform_secure_storage.dart';
import '../../companion/domain/server_address.dart';
import '../../connections/domain/live_connection.dart';
import '../domain/installation.dart';

final installationStoreProvider = Provider<InstallationStore>(
  (ref) => SecureInstallationStore(),
);

abstract interface class InstallationStore {
  Future<List<InstallationRecord>> load();
  Future<void> save(List<InstallationRecord> records);
}

class SecureInstallationStore implements InstallationStore {
  SecureInstallationStore({FlutterSecureStorage? storage})
    : _storage = storage ?? PlatformSecureStorage.connectionRecords;
  final FlutterSecureStorage _storage;
  static const key = 'proxmie.scripts.installations.v1';
  static const failure = ConnectionFailure(
    ConnectionProblem.storage,
    'The installation records could not be verified in secure storage. Existing records were preserved. Installation is disabled until storage recovers.',
  );
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) => work());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static String encode(List<InstallationRecord> records) => jsonEncode({
    'schemaVersion': 1,
    'records': records
        .map(
          (r) => {
            'id': r.id,
            'connectionId': r.connectionId,
            'fingerprint': r.fingerprint,
            'routes': r.routes,
            'adapterSlug': r.adapterSlug,
            'runnerDigest': r.runnerDigest,
            'settings': r.settings.toJson(),
            'submittedAt': r.submittedAt.toUtc().toIso8601String(),
            'phase': r.phase.name,
            'step': r.step,
          },
        )
        .toList(),
  });
  static List<InstallationRecord> decode(String raw) {
    try {
      if (raw.length > 256 * 1024) throw failure;
      final data = jsonDecode(raw) as Map;
      final rows = data['records'] as List;
      if (data['schemaVersion'] != 1 || rows.length > 50) throw failure;
      final ids = <String>{};
      return List.unmodifiable(
        rows.map((row) {
          final r = InstallationRecord(
            id: row['id'] as String,
            connectionId: row['connectionId'] as String,
            fingerprint: row['fingerprint'] as String,
            routes: List<String>.from(row['routes'] as List),
            adapterSlug: row['adapterSlug'] as String,
            runnerDigest: row['runnerDigest'] as String,
            settings: InstallationSettings.fromJson(
              Map<String, dynamic>.from(row['settings'] as Map),
            ),
            submittedAt: DateTime.parse(row['submittedAt'] as String),
            phase: InstallationPhase.values.byName(row['phase'] as String),
            step: row['step'] as String,
          );
          if (!RegExp(r'^install-[a-f0-9]{32}$').hasMatch(r.id) ||
              !ids.add(r.id) ||
              !RegExp(r'^server-[a-f0-9]{32}$').hasMatch(r.connectionId) ||
              !RegExp(r'^[a-f0-9]{64}$').hasMatch(r.fingerprint) ||
              !RegExp(r'^[a-f0-9]{64}$').hasMatch(r.runnerDigest) ||
              !RegExp(r'^[a-z0-9-]{1,64}$').hasMatch(r.adapterSlug) ||
              !steps.contains(r.step) ||
              r.routes.isEmpty ||
              r.routes.length > 2 ||
              !r.routes.every(
                (s) => ServerAddress.parse(s).uri.scheme == 'https',
              )) {
            throw failure;
          }
          return r.phase == InstallationPhase.reserved ||
                  r.phase == InstallationPhase.running
              ? r.withStatus(InstallationPhase.uncertain, 'interrupted')
              : r;
        }),
      );
    } catch (_) {
      throw failure;
    }
  }

  static const steps = {
    'reserved',
    'preparing',
    'creating',
    'starting',
    'installing',
    'verifying',
    'stopping',
    'complete',
    'interrupted',
    'unverified',
  };
  @override
  Future<List<InstallationRecord>> load() => _serial(() async {
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? [] : decode(raw);
    } catch (_) {
      throw failure;
    }
  });
  @override
  Future<void> save(List<InstallationRecord> records) => _serial(() async {
    try {
      final raw = encode(records);
      decode(raw);
      await _storage.write(key: key, value: raw);
      if (await _storage.read(key: key) != raw) throw failure;
    } catch (_) {
      throw failure;
    }
  });
}
