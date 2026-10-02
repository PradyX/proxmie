import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import '../domain/live_connection.dart';

abstract interface class ConnectionStore {
  Future<SavedConnection?> load();
  Future<ApiToken> tokenFor(SavedConnection profile);
  Future<void> save(SavedConnection profile, ApiToken token);
  Future<void> saveMetadata(SavedConnection profile);
  Future<void> remove(String id);
}

/// Isolated from the existing appearance store. The macOS login Keychain can
/// be used with the project's local signing setup; no plaintext fallback exists.
class SecureConnectionStore implements ConnectionStore {
  SecureConnectionStore({FlutterSecureStorage? storage})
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
  static const catalogKey = 'proxmie.connection.catalog';
  static String tokenKey(String id) => 'proxmie.connection.token.v1.$id';
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() action) {
    final result = _tail.then((_) => action());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static SavedConnection decode(String raw) {
    try {
      final json = jsonDecode(raw) as Map<String, dynamic>;
      if (json['schemaVersion'] != 1) {
        throw const ConnectionFailure(
          ConnectionProblem.storage,
          'This saved connection uses an unsupported format. Its data has been preserved.',
        );
      }
      return SavedConnection.fromJson(
        Map<String, dynamic>.from(json['profile'] as Map),
      );
    } on ConnectionFailure {
      rethrow;
    } catch (_) {
      throw const ConnectionFailure(
        ConnectionProblem.storage,
        'The saved connection could not be read. Its data has been preserved.',
      );
    }
  }

  String _encode(SavedConnection profile) =>
      jsonEncode({'schemaVersion': 1, 'profile': profile.toJson()});
  static const _storageFailure = ConnectionFailure(
    ConnectionProblem.storage,
    'I couldn’t access secure storage. The connection has not been confirmed as saved. Check Keychain access and retry.',
  );

  @override
  Future<SavedConnection?> load() => _serial(() async {
    try {
      final raw = await _storage.read(key: catalogKey);
      return raw == null ? null : decode(raw);
    } on ConnectionFailure {
      rethrow;
    } catch (_) {
      throw _storageFailure;
    }
  });
  @override
  Future<ApiToken> tokenFor(SavedConnection profile) => _serial(() async {
    try {
      final secret = await _storage.read(key: tokenKey(profile.id));
      if (secret == null) {
        throw const ConnectionFailure(
          ConnectionProblem.authentication,
          'The saved token is unavailable. Edit this connection to enter it again.',
        );
      }
      return ApiToken(profile.tokenId, secret);
    } on ConnectionFailure {
      rethrow;
    } catch (_) {
      throw _storageFailure;
    }
  });
  Future<void> _writeVerified(String key, String value) async {
    await _storage.write(key: key, value: value);
    if (await _storage.read(key: key) != value) throw _storageFailure;
  }

  @override
  Future<void> save(
    SavedConnection profile,
    ApiToken token,
  ) => _serial(() async {
    String? oldMetadata;
    String? oldSecret;
    var captured = false;
    try {
      oldMetadata = await _storage.read(key: catalogKey);
      if (oldMetadata != null && decode(oldMetadata).id != profile.id) {
        throw const ConnectionFailure(
          ConnectionProblem.storage,
          'One real server is supported for now. Edit or remove the saved connection first.',
        );
      }
      oldSecret = await _storage.read(key: tokenKey(profile.id));
      captured = true;
      await _writeVerified(tokenKey(profile.id), token.secretForStorage);
      await _writeVerified(catalogKey, _encode(profile));
    } catch (_) {
      if (captured) {
        try {
          if (oldSecret == null) {
            await _storage.delete(key: tokenKey(profile.id));
          } else {
            await _writeVerified(tokenKey(profile.id), oldSecret);
          }
          if (oldMetadata == null) {
            await _storage.delete(key: catalogKey);
          } else {
            await _writeVerified(catalogKey, oldMetadata);
          }
        } catch (_) {
          throw const ConnectionFailure(
            ConnectionProblem.storage,
            'Saving failed and secure storage needs review. Retry loading before reconnecting.',
          );
        }
      }
      throw _storageFailure;
    }
  });
  @override
  Future<void> saveMetadata(SavedConnection profile) => _serial(() async {
    try {
      final raw = await _storage.read(key: catalogKey);
      if (raw == null || decode(raw).id != profile.id) throw _storageFailure;
      await _writeVerified(catalogKey, _encode(profile));
    } catch (_) {
      throw _storageFailure;
    }
  });
  @override
  Future<void> remove(String id) => _serial(() async {
    var reconnectDisabled = false;
    try {
      final raw = await _storage.read(key: catalogKey);
      if (raw != null) {
        final saved = decode(raw);
        if (saved.id != id) throw _storageFailure;
        // Persist removal intent before either deletion. If deletion fails,
        // restoring this remaining profile must not reconnect automatically.
        if (saved.autoConnect) {
          await _writeVerified(
            catalogKey,
            _encode(saved.copyWith(autoConnect: false)),
          );
        }
      }
      reconnectDisabled = true;
      await _storage.delete(key: tokenKey(id));
      if (await _storage.read(key: tokenKey(id)) != null) throw _storageFailure;
      await _storage.delete(key: catalogKey);
      if (await _storage.read(key: catalogKey) != null) throw _storageFailure;
    } catch (_) {
      throw ConnectionFailure(
        ConnectionProblem.storage,
        reconnectDisabled
            ? 'Removal could not be completed. The connection will stay disconnected; retry removing its saved data.'
            : 'I couldn’t save the removal change. This session is disconnected, but automatic reconnection may still be enabled. Check Keychain access and retry.',
      );
    }
  });
}
