import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';

import 'helpers.dart';

void main() {
  test(
    'build defaults enable only the verified Linux debug connection path',
    () {
      for (final os in ['ios', 'linux', 'windows', 'web']) {
        for (final debugMode in [false, true]) {
          for (final connections in <bool?>[null, false, true]) {
            for (final consoles in [false, true]) {
              final capabilities = PlatformCapabilities.forBuild(
                os,
                debugMode: debugMode,
                developmentConnections: connections,
                developmentConsoles: consoles,
              );
              final enabled =
                  debugMode && os != 'web' && (connections ?? os == 'linux');
              expect(capabilities.connections, enabled);
              expect(capabilities.internalConsoles, enabled && consoles);
              expect(capabilities.systemAlerts, isFalse);
              expect(capabilities.backgroundReads, isFalse);
              expect(capabilities.widgets, isFalse);
            }
          }
        }
      }
      for (final os in ['android', 'macos']) {
        for (final debugMode in [false, true]) {
          final capabilities = PlatformCapabilities.forBuild(
            os,
            debugMode: debugMode,
            developmentConnections: false,
          );
          expect(capabilities.connections, isTrue);
          expect(capabilities.internalConsoles, isTrue);
        }
      }
    },
  );

  test(
    'ordinary Linux debug launches restore the saved login in fresh sessions',
    () async {
      final store = MemoryConnectionStore()
        ..saved = fixturePasswordConnection()
        ..token = fixturePassword();
      for (var launch = 0; launch < 2; launch++) {
        final transport = FixtureTransport();
        final container = ProviderContainer(
          overrides: [
            connectionStoreProvider.overrideWithValue(store),
            proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
          ],
        );
        try {
          expect(container.read(liveConnectionsSupportedProvider), isTrue);
          container.read(liveConnectionProvider);
          await Future<void>.delayed(Duration.zero);
          final live = container.read(liveConnectionProvider);
          expect(live.saved?.id, store.saved!.id);
          expect(live.connected, isTrue);
          expect(transport.logins, 1);
        } finally {
          container.dispose();
        }
      }
      expect(store.tokenReads, 2);
    },
    skip:
        !Platform.isLinux ||
        const bool.hasEnvironment('PROXMIE_DEV_CONNECTIONS'),
  );

  test('connection gate uses capabilities independently of UI platform', () {
    addTearDown(() => debugDefaultTargetPlatformOverride = null);
    for (final os in ['android', 'macos', 'ios', 'linux', 'windows', 'web']) {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      final container = ProviderContainer(
        overrides: [
          platformCapabilitiesProvider.overrideWithValue(
            PlatformCapabilities.forOperatingSystem(os),
          ),
        ],
      );
      expect(
        container.read(liveConnectionsSupportedProvider),
        os == 'android' || os == 'macos',
        reason: os,
      );
      container.dispose();
    }
  });

  test('actual native capabilities cannot be enabled by a UI override', () {
    addTearDown(() => debugDefaultTargetPlatformOverride = null);
    debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
    expect(
      PlatformCapabilities.current.operatingSystem,
      Platform.operatingSystem,
    );
  });

  test(
    'port development opt-ins cannot enable unimplemented native services',
    () {
      for (final os in ['ios', 'linux', 'windows']) {
        final core = PlatformCapabilities.forOperatingSystem(
          os,
          developmentConnections: true,
        );
        expect(core.connections, isTrue);
        expect(core.internalConsoles, isFalse);
        expect(core.systemAlerts, isFalse);
        expect(core.periodicWorker, isFalse);
        expect(core.whileRunningMonitor, isFalse);
        expect(core.widgets, isFalse);
        final console = PlatformCapabilities.forOperatingSystem(
          os,
          developmentConnections: true,
          developmentConsoles: true,
        );
        expect(console.internalConsoles, isTrue);
      }
      final web = PlatformCapabilities.forOperatingSystem(
        'web',
        developmentConnections: true,
        developmentConsoles: true,
      );
      expect(web.connections, isFalse);
      expect(web.internalConsoles, isFalse);
    },
  );
}
