import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import '../domain/local_delivery.dart';

abstract interface class LocalDeliveryStore {
  Future<LocalDeliveryPreferences> load();
  Future<void> save(LocalDeliveryPreferences preferences);
}

class SecureLocalDeliveryStore implements LocalDeliveryStore {
  SecureLocalDeliveryStore({FlutterSecureStorage? storage})
    : storage =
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
  final FlutterSecureStorage storage;
  static const key = 'proxmie.notification.delivery.v1';
  @override
  Future<LocalDeliveryPreferences> load() async {
    final raw = await storage.read(key: key);
    return raw == null
        ? const LocalDeliveryPreferences()
        : LocalDeliveryPreferences.decode(raw);
  }

  @override
  Future<void> save(LocalDeliveryPreferences preferences) async {
    final raw = preferences.encode();
    await storage.write(key: key, value: raw);
    if (await storage.read(key: key) != raw) {
      throw const FormatException('System alert preference was not verified');
    }
  }
}
