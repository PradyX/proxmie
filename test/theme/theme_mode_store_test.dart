import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/theme_mode_store.dart';
import 'package:proxmie/core/theme/theme_provider.dart';

class DelayedModeStore implements ThemeModeStore {
  final loadResult = Completer<ThemeMode>();
  final write = Completer<void>();
  final saved = <ThemeMode>[];
  @override
  Future<ThemeMode> load() => loadResult.future;
  @override
  Future<void> save(ThemeMode mode) async {
    await write.future;
    saved.add(mode);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final channel = const MethodChannel(
    'plugins.it_nomads.com/flutter_secure_storage',
  );
  late Map<String, String> records;
  var failLegacy = false;
  setUp(() {
    records = {};
    failLegacy = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          final arguments = call.arguments as Map;
          final key = arguments['key'] as String;
          if (call.method == 'read') {
            if (key == 'app_theme_mode' && failLegacy) {
              throw PlatformException(code: 'legacy_unavailable');
            }
            return records[key];
          }
          if (call.method == 'write') {
            records[key] = arguments['value'] as String;
          }
          return null;
        });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test(
    'reads legacy modes without rewriting them; explicit changes get verified app-owned records',
    () async {
      records['app_theme_mode'] = '{"mode":"dark"}';
      final store = SecureThemeModeStore();
      expect(await store.load(), ThemeMode.dark);
      expect(records.length, 1);
      await store.save(ThemeMode.light);
      expect(records['app_theme_mode'], '{"mode":"dark"}');
      expect(jsonDecode(records[SecureThemeModeStore.key]!), {
        'schemaVersion': 1,
        'mode': 'light',
      });
      expect(await SecureThemeModeStore().load(), ThemeMode.light);
    },
  );

  test(
    'missing or inaccessible legacy modes retain System and allow new native saves',
    () async {
      failLegacy = true;
      expect(await SecureThemeModeStore().load(), ThemeMode.system);
      await SecureThemeModeStore().save(ThemeMode.dark);
      expect(await SecureThemeModeStore().load(), ThemeMode.dark);
    },
  );

  for (final raw in [
    '{broken',
    '{"schemaVersion":2,"mode":"future"}',
    '{"schemaVersion":1.0}',
  ]) {
    test('corrupt/newer native mode record is preserved: $raw', () async {
      records[SecureThemeModeStore.key] = raw;
      final store = SecureThemeModeStore();
      await expectLater(store.load(), throwsFormatException);
      await expectLater(store.save(ThemeMode.dark), throwsFormatException);
      expect(records[SecureThemeModeStore.key], raw);
    });
  }

  test(
    'a slow initial load cannot undo a user choice and async writes retain order',
    () async {
      final store = DelayedModeStore();
      final container = ProviderContainer(
        overrides: [themeModeStoreProvider.overrideWithValue(store)],
      );
      addTearDown(container.dispose);
      final listener = container.listen(themeModeNotifierProvider, (_, _) {});
      addTearDown(listener.close);
      final notifier = container.read(themeModeNotifierProvider.notifier);
      final first = notifier.setThemeMode(ThemeMode.light);
      final second = notifier.setThemeMode(ThemeMode.dark);
      store.loadResult.complete(ThemeMode.system);
      await Future<void>.delayed(Duration.zero);
      expect(container.read(themeModeNotifierProvider), ThemeMode.dark);
      store.write.complete();
      await Future.wait([first, second]);
      expect(store.saved, [ThemeMode.light, ThemeMode.dark]);
    },
  );

  test(
    'disposing before legacy loading completes rejects its response',
    () async {
      final store = DelayedModeStore();
      final container = ProviderContainer(
        overrides: [themeModeStoreProvider.overrideWithValue(store)],
      );
      final listener = container.listen(themeModeNotifierProvider, (_, _) {});
      listener.close();
      container.dispose();
      store.loadResult.complete(ThemeMode.dark);
      await Future<void>.delayed(Duration.zero);
    },
  );
}
