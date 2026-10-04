import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';

void main() {
  test('native Android and macOS support shared secure connections', () {
    addTearDown(() => debugDefaultTargetPlatformOverride = null);
    for (final platform in TargetPlatform.values) {
      debugDefaultTargetPlatformOverride = platform;
      final container = ProviderContainer();
      expect(
        container.read(liveConnectionsSupportedProvider),
        platform == TargetPlatform.android || platform == TargetPlatform.macOS,
        reason: platform.name,
      );
      container.dispose();
    }
  });
}
