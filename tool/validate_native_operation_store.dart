// flutter run -d macos -t tool/validate_native_operation_store.dart
// Uses only synthetic records in a unique Keychain namespace; no network calls.
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    const MaterialApp(
      home: Scaffold(
        body: Center(child: Text('Proxmie · isolated Keychain validation')),
      ),
    ),
  );
  final suffix = List.generate(
    16,
    (_) => Random.secure().nextInt(256).toRadixString(16).padLeft(2, '0'),
  ).join();
  final storage = FlutterSecureStorage(
    mOptions: MacOsOptions(
      accountName: 'proxmie.validation.$suffix',
      usesDataProtectionKeychain: false,
    ),
  );
  final store = SecureOperationStore(storage: storage);
  var passed = false;
  try {
    await (() async {
      if ((await store.load()).isNotEmpty) {
        throw StateError('New test namespace was not empty');
      }
      final target = GuestTarget(
        'server-${List.filled(32, '0').join()}',
        'fixture',
        GuestKind.vm,
        100,
      );
      final operation = GuestOperation(
        id: 'op-${List.filled(32, '1').join()}',
        target: target,
        guestName: 'Synthetic guest',
        serverName: 'Synthetic server',
        action: GuestAction.start,
        phase: OperationPhase.submitting,
        submittedAt: DateTime.now(),
        fingerprint: List.filled(64, 'a').join(),
        routes: ['https://fixture.example:8006'],
      );
      await store.save([operation]);
      final restored = (await store.load()).single;
      if (restored.phase != OperationPhase.uncertain ||
          restored.target != target) {
        throw StateError('Journal round-trip failed');
      }
      const future = '{"schemaVersion":2,"operations":[]}';
      await storage.write(key: SecureOperationStore.key, value: future);
      try {
        await store.load();
        throw StateError('Future schema accepted');
      } on ConnectionFailure {
        // A future schema must be rejected and its stored bytes preserved.
      }
      if (await storage.read(key: SecureOperationStore.key) != future) {
        throw StateError('Future schema was changed');
      }
    })().timeout(const Duration(seconds: 30));
    passed = true;
  } catch (error) {
    stdout.writeln(
      jsonEncode({
        'nativeJournalPassed': false,
        'errorType': error.runtimeType.toString(),
      }),
    );
  } finally {
    try {
      await storage
          .delete(key: SecureOperationStore.key)
          .timeout(const Duration(seconds: 10));
      final removed =
          await storage
              .read(key: SecureOperationStore.key)
              .timeout(const Duration(seconds: 10)) ==
          null;
      stdout.writeln(
        jsonEncode({
          'nativeJournalPassed': passed,
          'isolatedItemRemoved': removed,
          'networkRequests': 0,
        }),
      );
      if (!removed) {
        passed = false;
      }
    } catch (error) {
      stdout.writeln(
        jsonEncode({
          'isolatedCleanupPassed': false,
          'errorType': error.runtimeType.toString(),
        }),
      );
      passed = false;
    }
    exit(passed ? 0 : 1);
  }
}
