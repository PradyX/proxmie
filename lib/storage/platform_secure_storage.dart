import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';

/// Shared options for all connection-owned records. Keep existing Android
/// preferences/ciphers and macOS login-Keychain service names unchanged.
abstract final class PlatformSecureStorage {
  static String get recoveryHelp => switch (PlatformCapabilities
      .current
      .operatingSystem) {
    'linux' =>
      'Unlock your desktop keyring and check that Secret Service is running in your desktop session, then retry.',
    'windows' =>
      'Check access to this Windows user’s protected app storage, then retry from the same user account.',
    'ios' =>
      'Unlock this iPhone or iPad and retry. Saved credentials stay on this device.',
    _ => 'Check device secure-storage access and retry.',
  };
  static const android = AndroidOptions(
    migrateWithBackup: true,
    resetOnError: false,
  );

  // iOS core remains foreground-only. Credentials are available while unlocked,
  // do not synchronize to iCloud, and cannot migrate to another device.
  static const ios = IOSOptions(
    accountName: 'proxmie.connections.v1',
    accessibility: KeychainAccessibility.unlocked_this_device,
    synchronizable: false,
  );
  static const macos = MacOsOptions(
    accountName: 'proxmie.connections.v1',
    usesDataProtectionKeychain: false,
  );

  // Linux exposes no additional options: libsecret and a working Secret Service
  // remain runtime prerequisites. Windows uses the plugin's encrypted backend;
  // no legacy Windows records exist to migrate. Neither port is enabled yet.
  static const linux = LinuxOptions();
  static const windows = WindowsOptions(useBackwardCompatibility: false);

  static const connectionRecords = FlutterSecureStorage(
    aOptions: android,
    iOptions: ios,
    mOptions: macos,
    lOptions: linux,
    wOptions: windows,
  );

  // Appearance has an existing separate default Apple service. Do not move it
  // into the connection namespace or clear it when a connection is removed.
  static const appearance = FlutterSecureStorage(
    aOptions: android,
    iOptions: IOSOptions(
      accessibility: KeychainAccessibility.unlocked_this_device,
      synchronizable: false,
    ),
    mOptions: MacOsOptions(),
    lOptions: linux,
    wOptions: windows,
  );

  // New appearance records use a Proxmie-owned service. The login Keychain
  // supports the existing local macOS signing configuration; legacy theme
  // mode records remain in the original service and can be read for migration.
  static const appearancePreferences = FlutterSecureStorage(
    aOptions: android,
    iOptions: IOSOptions(
      accountName: 'proxmie.appearance.v1',
      accessibility: KeychainAccessibility.unlocked_this_device,
      synchronizable: false,
    ),
    mOptions: MacOsOptions(
      accountName: 'proxmie.appearance.v1',
      usesDataProtectionKeychain: false,
    ),
    lOptions: linux,
    wOptions: windows,
  );
}
