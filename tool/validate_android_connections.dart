// Developer-only isolated storage and loopback HTTPS probe. Never contacts PVE.
// Run with --dart-define=VALIDATION_PIN=<fixture server SHA-256> after adb reverse.
// Three process launches check token restore, password restore, then cleanup.
import 'dart:io';
import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/data/connection_store.dart';
import 'package:proxmie/features/connections/data/proxmox_transport_io.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  var message = 'Checking isolated Android storage and HTTPS…';
  void show() => runApp(
    MaterialApp(
      home: Scaffold(
        body: SafeArea(child: Center(child: Text(message))),
      ),
    ),
  );
  show();
  const storage = FlutterSecureStorage(
    aOptions: AndroidOptions(
      storageNamespace: 'proxmie.phase9.validation.v1',
      migrateWithBackup: true,
      resetOnError: false,
    ),
  );
  final store = SecureConnectionStore(storage: storage);
  final journal = SecureOperationStore(storage: storage);
  final history = SecureNotificationStore(storage: storage);
  try {
    final saved = await store.load();
    if (saved == null) {
      final address = ServerAddress.parse('https://localhost:18443');
      final transport = NativeProxmoxTransport();
      const pin = String.fromEnvironment('VALIDATION_PIN');
      if (pin.length != 64) throw StateError('Missing fixture pin');
      try {
        await transport.inspect(address, CancelToken());
        throw StateError('Self-signed certificate accepted without trust');
      } on ConnectionFailure catch (e) {
        if (e.problem != ConnectionProblem.certificate ||
            e.certificate?.fingerprint != pin) {
          rethrow;
        }
      }
      final cert = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      try {
        await transport.inspect(
          address,
          CancelToken(),
          expectedFingerprint: '0' * 64,
        );
        throw StateError('Wrong pin accepted');
      } on ConnectionFailure catch (e) {
        if (e.problem != ConnectionProblem.certificateChanged) rethrow;
      }
      const tokenId = 'fixture@pve!android';
      final token = ApiToken(tokenId, 'synthetic-only');
      final data = await transport.read(address, token, cert, CancelToken());
      if ((data['version'] as Map)['version'] != '9.2.3') {
        throw StateError('HTTPS read failed');
      }
      for (final scenario in {
        'denied': ConnectionProblem.permission,
        'redirect': ConnectionProblem.address,
      }.entries) {
        try {
          await transport.read(
            address,
            ApiToken(tokenId, scenario.key),
            cert,
            CancelToken(),
          );
          throw StateError('Unsafe response accepted');
        } on ConnectionFailure catch (e) {
          if (e.problem != scenario.value) rethrow;
        }
      }
      final profile = SavedConnection(
        id: 'server-${'9' * 32}',
        name: 'Isolated Android probe',
        primary: address,
        kind: AddressKind.other,
        tokenId: tokenId,
        primaryFingerprint: pin,
      );
      await store.save(profile, token);
      await journal.save([]);
      await history.save(NotificationLedger());
      message =
          'PASS · HTTPS, explicit trust, wrong pin, permission denial, redirects, token save. Restart this process to check restore.';
    } else {
      final credential = await store.credentialFor(saved);
      if (credential.secretForStorage != 'synthetic-only') {
        throw StateError('Secret restore failed');
      }
      await journal.load();
      await history.load();
      if (saved.authenticationMethod == AuthenticationMethod.apiToken) {
        final passwordProfile = SavedConnection.fromJson({
          ...saved.toJson(),
          'authenticationMethod': 'password',
          'tokenId': '',
          'username': 'fixture@pve',
        });
        await store.save(
          passwordProfile,
          PasswordCredential('fixture@pve', 'synthetic-only'),
        );
        if (await storage.read(key: SecureConnectionStore.tokenKey(saved.id)) !=
            null) {
          throw StateError('Old token retained');
        }
        message =
            'PASS · token and history/journal restored after process death. Password saved; restart once more.';
      } else {
        await store.remove(saved.id);
        for (final key in [
          SecureOperationStore.key,
          SecureNotificationStore.key,
        ]) {
          await storage.delete(key: key);
          if (await storage.read(key: key) != null) {
            throw StateError('Cleanup failed');
          }
        }
        if (await store.load() != null) {
          throw StateError('Profile removal failed');
        }
        message =
            'PASS · password restored after process death; all isolated records removed.';
      }
    }
  } catch (e) {
    message = 'FAIL · ${e.runtimeType}';
    // No raw exception, credential, payload or saved record is logged.
  }
  stdout.writeln(message);
  show();
}
