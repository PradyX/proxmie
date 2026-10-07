import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';

void main() {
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
