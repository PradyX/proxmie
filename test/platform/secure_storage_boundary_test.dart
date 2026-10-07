import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/connections/data/connection_store.dart';
import 'package:proxmie/features/notifications/data/local_delivery_store.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import 'package:proxmie/features/provisioning/data/provisioning_store.dart';
import 'package:proxmie/features/storage/data/restore_store.dart';
import 'package:proxmie/storage/secure_storage.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('plugins.it_nomads.com/flutter_secure_storage');
  final received = <Map<Object?, Object?>>[];
  setUp(() {
    received.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          final args = call.arguments as Map;
          received.add(args['options'] as Map<Object?, Object?>);
          return null;
        });
  });
  tearDown(() {
    debugDefaultTargetPlatformOverride = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test(
    'every connection-owned store uses the same native iOS service and protection',
    () async {
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      await SecureConnectionStore().load();
      await SecureOperationStore().load();
      await SecureNotificationStore().load();
      await SecureProvisioningStore().load();
      await SecureRestoreStore().load();
      await SecureLocalDeliveryStore().load();
      await SecureCompanionPrefStore().load('synthetic-pref');
      expect(received, hasLength(7));
      for (final options in received) {
        expect(options['accountName'], 'proxmie.connections.v1');
        expect(options['accessibility'], 'unlocked_this_device');
        expect(options['synchronizable'], 'false');
        expect(options['groupId'], isNull);
      }
      await SecureStorage.instance.readPrimitive('theme_mode');
      expect(received.last['accountName'], 'flutter_secure_storage_service');
    },
  );

  test(
    'existing Android/macOS records retain their native namespace and error policy',
    () async {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      await SecureConnectionStore().load();
      expect(received.single['migrateWithBackup'], 'true');
      expect(received.single['resetOnError'], 'false');
      // No new Android namespace: existing saved connections remain readable.
      expect(received.single['storageNamespace'], '');
      received.clear();
      debugDefaultTargetPlatformOverride = TargetPlatform.macOS;
      await SecureConnectionStore().load();
      expect(received.single['accountName'], 'proxmie.connections.v1');
      expect(received.single['usesDataProtectionKeychain'], 'false');
    },
  );
}
