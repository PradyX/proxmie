import 'package:proxmie/features/health/domain/health_policy.dart';
// flutter run -d macos -t tool/validate_native_notification_store.dart
// Synthetic history in an isolated Keychain namespace; no network requests.
import 'dart:io';
import 'dart:math';
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    const MaterialApp(
      home: Scaffold(
        body: Center(child: Text('Proxmie · isolated history validation')),
      ),
    ),
  );
  // Let the debug host attach its stdout stream before the fast native checks.
  await Future<void>.delayed(const Duration(seconds: 2));
  final suffix = List.generate(
    16,
    (_) => Random.secure().nextInt(256).toRadixString(16).padLeft(2, '0'),
  ).join();
  final storage = FlutterSecureStorage(
    mOptions: MacOsOptions(
      accountName: 'proxmie.history.validation.$suffix',
      usesDataProtectionKeychain: false,
    ),
  );
  final store = SecureNotificationStore(storage: storage);
  var passed = false;
  try {
    await (() async {
      if ((await store.load()).events.isNotEmpty) {
        throw StateError('Namespace not empty');
      }
      final owner = 'server-${List.filled(32, '0').join()}';
      final now = DateTime.now().toUtc();
      var ledger = mergeObservations(
        const NotificationLedger(),
        ObservationBatch(owner, now, [
          NoticeObservation('connection', EventCode.connected, now),
        ], operationsReady: true),
      );
      final later = now.add(const Duration(seconds: 1));
      ledger = mergeObservations(
        ledger,
        ObservationBatch(owner, later, [
          NoticeObservation('connection', EventCode.connectionFailed, later),
        ]),
      );
      ledger = ledger.copyWith(
        preferences: {
          owner: const AlertPreferences(
            quietHours: true,
            retentionDays: 7,
            health: HealthPolicy(
              resourcePressure: true,
              samples: 5,
              protectedGuests: {'vm-100'},
            ),
          ),
        },
      );
      const journal = '{"schemaVersion":1,"operations":[]}';
      await storage.write(key: SecureOperationStore.key, value: journal);
      await store.save(ledger);
      final restored = await SecureNotificationStore(storage: storage).load();
      if (restored.events.single.id != ledger.events.single.id ||
          !restored.preferences[owner]!.quietHours ||
          restored.preferences[owner]!.health.samples != 5 ||
          !restored.preferences[owner]!.health.protectedGuests.contains(
            'vm-100',
          ) ||
          restored.checkpoints.single.code != EventCode.connectionFailed) {
        throw StateError('Restore mismatch');
      }
      final repeated = mergeObservations(
        restored,
        ObservationBatch(owner, later, [
          NoticeObservation('connection', EventCode.connectionFailed, later),
        ]),
      );
      if (repeated.events.length != 1) {
        throw StateError('Duplicate after restore');
      }
      if (await storage.read(key: SecureOperationStore.key) != journal) {
        throw StateError('Journal changed');
      }
      for (final raw in ['broken', '{"schemaVersion":3}']) {
        await storage.write(key: SecureNotificationStore.key, value: raw);
        try {
          await store.load();
          throw StateError('Invalid history accepted');
        } on NotificationStorageFailure {
          /* Retain unreadable bytes. */
        }
        try {
          await store.save(const NotificationLedger());
          throw StateError('Invalid history overwritten');
        } on NotificationStorageFailure {
          /* No reset. */
        }
        if (await storage.read(key: SecureNotificationStore.key) != raw) {
          throw StateError('Invalid bytes changed');
        }
      }
      passed = true;
      stdout.writeln(
        'Notification native checks passed: isolated verified write, fresh-store restore, duplicate suppression, preferences, journal separation and corrupt/future preservation.',
      );
    })().timeout(const Duration(seconds: 45));
  } catch (error) {
    stdout.writeln(
      'Notification native validation failed (${error.runtimeType}).',
    );
  } finally {
    for (final key in [SecureNotificationStore.key, SecureOperationStore.key]) {
      try {
        if (await storage.containsKey(key: key)) await storage.delete(key: key);
      } catch (_) {
        passed = false;
        stdout.writeln('Notification native validation cleanup failed.');
      }
    }
  }
  stdout.writeln('Notification native validation ${passed ? 'PASS' : 'FAIL'}.');
  exit(passed ? 0 : 1);
}
