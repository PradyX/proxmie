import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import '../domain/live_connection.dart';

abstract interface class ConnectionStore {
  Future<SavedConnection?> load();
  Future<ConnectionCredential> credentialFor(SavedConnection profile);
  Future<void> save(SavedConnection profile, ConnectionCredential credential);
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
  static String passwordKey(String id) => 'proxmie.connection.password.v1.$id';
  static String _credentialKey(SavedConnection profile) =>
      profile.authenticationMethod == AuthenticationMethod.apiToken
      ? tokenKey(profile.id)
      : passwordKey(profile.id);
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() action) {
    final result = _tail.then((_) => action());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static SavedConnection decode(String raw) {
    try {
      final json = jsonDecode(raw) as Map<String, dynamic>;
      if (json['schemaVersion'] != 1 && json['schemaVersion'] != 2) {
        throw const ConnectionFailure(
          ConnectionProblem.storage,
          'This saved connection uses an unsupported format. Its data has been preserved.',
        );
      }
      final profile = Map<String, dynamic>.from(json['profile'] as Map);
      if (json['schemaVersion'] == 1) {
        // Legacy records remain token-only; do not reinterpret injected fields.
        profile.remove('authenticationMethod');
        profile.remove('username');
      } else if (!profile.containsKey('authenticationMethod')) {
        throw const FormatException();
      }
      return SavedConnection.fromJson(profile);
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
      jsonEncode({'schemaVersion': 2, 'profile': profile.toJson()});
  static const _storageFailure = ConnectionFailure(
    ConnectionProblem.storage,
    'I couldn’t access secure storage. The connection has not been confirmed as saved. Check device secure-storage access and retry.',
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
  Future<ConnectionCredential> credentialFor(
    SavedConnection profile,
  ) => _serial(() async {
    try {
      final secret = await _storage.read(key: _credentialKey(profile));
      if (secret == null) {
        throw const ConnectionFailure(
          ConnectionProblem.authentication,
          'The saved credentials are unavailable. Edit this connection to enter it again.',
        );
      }
      return profile.authenticationMethod == AuthenticationMethod.apiToken
          ? ApiToken(profile.tokenId, secret)
          : PasswordCredential(profile.username, secret);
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
    ConnectionCredential credential,
  ) => _serial(() async {
    String? oldMetadata;
    final oldSecrets = <String, String?>{};
    var captured = false;
    try {
      if (credential.method != profile.authenticationMethod ||
          credential.id != profile.credentialId) {
        throw _storageFailure;
      }
      // Validate caller metadata before writing anything.
      SavedConnection.fromJson(profile.toJson());
      oldMetadata = await _storage.read(key: catalogKey);
      if (oldMetadata != null && decode(oldMetadata).id != profile.id) {
        throw _storageFailure;
      }
      for (final key in [tokenKey(profile.id), passwordKey(profile.id)]) {
        oldSecrets[key] = await _storage.read(key: key);
      }
      captured = true;
      await _writeVerified(
        _credentialKey(profile),
        credential.secretForStorage,
      );
      await _writeVerified(catalogKey, _encode(profile));
      // Retire the previous method only after the replacement is durably saved.
      for (final key in oldSecrets.keys.where(
        (key) => key != _credentialKey(profile),
      )) {
        await _deleteVerified(key);
      }
    } catch (_) {
      if (captured) {
        try {
          for (final entry in oldSecrets.entries) {
            if (entry.value == null) {
              await _deleteVerified(entry.key);
            } else {
              await _writeVerified(entry.key, entry.value!);
            }
          }
          if (oldMetadata == null) {
            await _deleteVerified(catalogKey);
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

  Future<void> _deleteVerified(String key) async {
    // The login-Keychain plugin can reject deletion of an absent item.
    // Read first so optional credential kinds and interrupted retries are no-ops.
    if (await _storage.read(key: key) == null) return;
    await _storage.delete(key: key);
    if (await _storage.read(key: key) != null) throw _storageFailure;
  }

  @override
  Future<void> saveMetadata(SavedConnection profile) => _serial(() async {
    try {
      final raw = await _storage.read(key: catalogKey);
      if (raw == null) throw _storageFailure;
      final current = decode(raw);
      if (current.id != profile.id ||
          current.authenticationMethod != profile.authenticationMethod ||
          current.credentialId != profile.credentialId) {
        throw _storageFailure;
      }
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
      await _deleteVerified(tokenKey(id));
      await _deleteVerified(passwordKey(id));
      await _deleteVerified(catalogKey);
    } catch (_) {
      throw ConnectionFailure(
        ConnectionProblem.storage,
        reconnectDisabled
            ? 'Removal could not be completed. The connection will stay disconnected; retry removing its saved data.'
            : 'I couldn’t save the removal change. This session is disconnected, but automatic reconnection may still be enabled. Check device secure-storage access and retry.',
      );
    }
  });
}
