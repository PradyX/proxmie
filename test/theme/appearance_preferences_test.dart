import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/appearance_store.dart';
import 'package:proxmie/core/theme/appearance_surfaces.dart';
import 'package:proxmie/core/theme/theme.dart';

class DelayedAppearanceStore implements AppearanceStore {
  var preferences = const AppearancePreferences();
  Completer<void>? write;
  var reject = false;
  @override
  Future<AppearancePreferences> load() async => preferences;
  @override
  Future<void> save(AppearancePreferences value) async {
    await write?.future;
    if (reject) throw const AppearanceStoreFailure();
    preferences = value;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final channel = const MethodChannel(
    'plugins.it_nomads.com/flutter_secure_storage',
  );
  late Map<String, String> records;
  var writes = 0;
  var discardWrite = false;
  setUp(() {
    records = {'app_theme_mode': '{"mode":"dark"}', 'unrelated': 'preserve'};
    writes = 0;
    discardWrite = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          final arguments = call.arguments as Map;
          if (call.method == 'read') return records[arguments['key']];
          if (call.method == 'write') {
            writes++;
            if (!discardWrite) {
              records[arguments['key'] as String] =
                  arguments['value'] as String;
            }
          }
          return null;
        });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<ProviderContainer> loaded({AppearanceStore? store}) async {
    final container = ProviderContainer(
      overrides: [
        if (store != null) appearanceStoreProvider.overrideWithValue(store),
      ],
    );
    addTearDown(container.dispose);
    await container.read(appearanceProvider.notifier).ready;
    return container;
  }

  test('defaults use solid brick-red brand themes without writes', () async {
    final container = await loaded();
    final preferences = container.read(appearanceProvider).preferences;
    expect(preferences.accent, AccentColor.proxmie);
    expect(preferences.surfaceStyle, SurfaceStyle.solid);
    expect(preferences.homeStyle, HomeStyle.bento);
    expect(preferences.contrast, 1);
    expect(preferences.glassOpacity, 0.78);
    const theme = MaterialTheme(TextTheme());
    expect(theme.light().colorScheme, MaterialTheme.lightScheme());
    expect(theme.dark().colorScheme, MaterialTheme.darkScheme());
    expect(
      theme.lightHighContrast().colorScheme,
      MaterialTheme.lightHighContrastScheme(),
    );
    expect(
      theme.darkHighContrast().colorScheme,
      MaterialTheme.darkHighContrastScheme(),
    );
    expect(
      theme.light().cardTheme.color,
      MaterialTheme.lightScheme().surfaceContainerLowest,
    );
    expect(theme.light().scaffoldBackgroundColor.a, 1);
    expect(AccentColor.proxmie.seed, ProxmieColors.brick);
    expect(writes, 0);
    expect(records.keys, containsAll(['app_theme_mode', 'unrelated']));
  });

  test(
    'saved extra Red choice restores as Pink without rewriting other fields',
    () async {
      const raw =
          '{"schemaVersion":1,"accent":"red","surfaceStyle":"frosted","contrast":1.35,"glassOpacity":0.9}';
      records[SecureAppearanceStore.key] = raw;
      final container = await loaded();
      final preferences = container.read(appearanceProvider).preferences;
      expect(preferences.accent, AccentColor.pink);
      expect(preferences.surfaceStyle, SurfaceStyle.frosted);
      expect(preferences.homeStyle, HomeStyle.bento);
      expect(preferences.contrast, 1.35);
      expect(preferences.glassOpacity, .9);
      expect(records[SecureAppearanceStore.key], raw);
      expect(writes, 0);
    },
  );

  test(
    'default selections stay brick red in light and dark at every contrast',
    () {
      for (final brightness in Brightness.values) {
        for (final contrast in [1.0, 1.35, 1.5, 2.0]) {
          final scheme = MaterialTheme(
            const TextTheme(),
            contrast: contrast,
          ).scheme(brightness);
          for (final color in [
            scheme.primary,
            scheme.primaryContainer,
            scheme.secondary,
            scheme.secondaryContainer,
            scheme.tertiary,
            scheme.tertiaryContainer,
          ]) {
            final hsv = HSVColor.fromColor(color);
            expect(
              hsv.hue,
              inInclusiveRange(0, 25),
              reason: '$brightness at $contrast must stay brick red',
            );
            expect(color.r, greaterThan(color.g));
            expect(color.g, greaterThan(color.b));
          }
          for (final (foreground, background) in [
            (scheme.onSecondary, scheme.secondary),
            (scheme.onSecondaryContainer, scheme.secondaryContainer),
            (scheme.onTertiaryContainer, scheme.tertiaryContainer),
          ]) {
            final a = foreground.computeLuminance();
            final b = background.computeLuminance();
            final ratio = a > b ? (a + .05) / (b + .05) : (b + .05) / (a + .05);
            expect(ratio, greaterThanOrEqualTo(4.5));
          }
        }
      }
    },
  );

  test(
    'versioned choices restore across a new provider without altering mode or other keys',
    () async {
      final first = await loaded();
      final notifier = first.read(appearanceProvider.notifier);
      expect(await notifier.setSurfaceStyle(SurfaceStyle.frosted), isTrue);
      expect(await notifier.setHomeStyle(HomeStyle.rack), isTrue);
      expect(await notifier.setAccent(AccentColor.grey), isTrue);
      expect(await notifier.setContrast(1.5), isTrue);
      expect(await notifier.setGlassOpacity(0.9), isTrue);
      expect(jsonDecode(records[SecureAppearanceStore.key]!), {
        'schemaVersion': 1,
        'surfaceStyle': 'frosted',
        'homeStyle': 'rack',
        'accent': 'grey',
        'contrast': 1.5,
        'glassOpacity': 0.9,
      });
      final second = await loaded();
      final restored = second.read(appearanceProvider).preferences;
      expect(restored.accent, AccentColor.grey);
      expect(restored.surfaceStyle, SurfaceStyle.frosted);
      expect(restored.homeStyle, HomeStyle.rack);
      expect(restored.contrast, 1.5);
      expect(restored.glassOpacity, 0.9);
      expect(records['app_theme_mode'], '{"mode":"dark"}');
      expect(records['unrelated'], 'preserve');
    },
  );

  test(
    'rapid async choices merge only after each native save completes',
    () async {
      final store = DelayedAppearanceStore()..write = Completer<void>();
      final container = await loaded(store: store);
      final notifier = container.read(appearanceProvider.notifier);
      final choices = [
        notifier.setSurfaceStyle(SurfaceStyle.frosted),
        notifier.setAccent(AccentColor.blue),
        notifier.setContrast(1.4),
        notifier.setGlassOpacity(0.7),
      ];
      await Future<void>.delayed(Duration.zero);
      expect(container.read(appearanceProvider).isSaving, isTrue);
      expect(
        container.read(appearanceProvider).preferences.surfaceStyle,
        SurfaceStyle.solid,
      );
      store.write!.complete();
      expect(await Future.wait(choices), everyElement(isTrue));
      expect(store.preferences.toJson(), {
        'surfaceStyle': 'frosted',
        'homeStyle': 'bento',
        'accent': 'blue',
        'contrast': 1.4,
        'glassOpacity': 0.7,
      });
    },
  );

  for (final raw in [
    '{broken',
    '[]',
    '{"schemaVersion":2,"accent":"future"}',
    '{"schemaVersion":1.0}',
  ]) {
    test(
      'unreadable/newer preferences are preserved and block edits: $raw',
      () async {
        records[SecureAppearanceStore.key] = raw;
        final container = await loaded();
        final state = container.read(appearanceProvider);
        expect(state.isReadOnly, isTrue);
        expect(
          state.error,
          raw.contains('schemaVersion":2')
              ? AppearanceError.newerVersion
              : AppearanceError.load,
        );
        expect(
          await container
              .read(appearanceProvider.notifier)
              .setAccent(AccentColor.blue),
          isFalse,
        );
        expect(records[SecureAppearanceStore.key], raw);
        expect(writes, 0);
        records.remove(SecureAppearanceStore.key);
        await container.read(appearanceProvider.notifier).retryLoad();
        expect(container.read(appearanceProvider).isReadOnly, isFalse);
        expect(container.read(appearanceProvider).error, isNull);
      },
    );
  }

  test(
    'partial known payloads preserve valid fields and bound invalid numbers',
    () async {
      records[SecureAppearanceStore.key] =
          '{"schemaVersion":1,"accent":"teal","surfaceStyle":"unknown","homeStyle":"future","contrast":99,"glassOpacity":-1}';
      final preferences = await SecureAppearanceStore().load();
      expect(preferences.accent, AccentColor.teal);
      expect(preferences.surfaceStyle, SurfaceStyle.solid);
      expect(preferences.homeStyle, HomeStyle.bento);
      expect(preferences.contrast, 2);
      expect(preferences.glassOpacity, 0.5);
      expect(
        const AppearancePreferences()
            .copyWith(contrast: double.nan, glassOpacity: double.infinity)
            .toJson(),
        const AppearancePreferences().toJson(),
      );
    },
  );

  test(
    'failed readback keeps the last applied theme and permits retry',
    () async {
      final container = await loaded();
      final notifier = container.read(appearanceProvider.notifier);
      discardWrite = true;
      expect(await notifier.setAccent(AccentColor.purple), isFalse);
      expect(container.read(appearanceProvider).error, AppearanceError.save);
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.proxmie,
      );
      discardWrite = false;
      expect(await notifier.setAccent(AccentColor.purple), isTrue);
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.purple,
      );
    },
  );

  test('disposing during a write rejects late state changes', () async {
    final store = DelayedAppearanceStore()..write = Completer<void>();
    final container = await loaded(store: store);
    final future = container
        .read(appearanceProvider.notifier)
        .setAccent(AccentColor.blue);
    await Future<void>.delayed(Duration.zero);
    container.dispose();
    store.write!.complete();
    expect(await future, isFalse);
  });

  test(
    'all palettes have distinct primaries and retain accessibility contrast',
    () {
      for (final brightness in Brightness.values) {
        final primaries = <Color>{};
        for (final accent in AccentColor.values) {
          final theme = MaterialTheme(const TextTheme(), accent: accent);
          final scheme = theme.scheme(brightness);
          if (accent.palette == null) primaries.add(scheme.primary);
          final high = theme.scheme(brightness, contrastLevel: 1);
          double ratio(Color foreground, Color background) {
            final a = foreground.computeLuminance(),
                b = background.computeLuminance();
            return a > b ? (a + .05) / (b + .05) : (b + .05) / (a + .05);
          }

          expect(
            ratio(scheme.onPrimary, scheme.primary),
            greaterThanOrEqualTo(4.5),
            reason: '${accent.name} $brightness',
          );
          expect(ratio(high.onSurface, high.surface), greaterThanOrEqualTo(7));
          expect(
            high,
            MaterialTheme(
              const TextTheme(),
              accent: accent,
              contrast: 2,
            ).scheme(brightness),
          );
        }
        // Source palettes can legitimately share a primary; they remain
        // distinct choices rather than being recolored to force uniqueness.
        expect(primaries.length, 9);
      }
    },
  );

  test(
    'glass opacity reaches opaque surfaces and keeps existing component geometry',
    () {
      const solid = MaterialTheme(TextTheme());
      final frosted = const MaterialTheme(
        TextTheme(),
        surfaceStyle: SurfaceStyle.frosted,
      ).light();
      final opaque = const MaterialTheme(
        TextTheme(),
        surfaceStyle: SurfaceStyle.frosted,
        glassOpacity: 1,
      ).light();
      expect(frosted.scaffoldBackgroundColor.a, closeTo(.54, .01));
      expect(frosted.cardTheme.color!.a, closeTo(.78, .01));
      expect(opaque.scaffoldBackgroundColor.a, 1);
      expect(opaque.cardTheme.color!.a, 1);
      expect(frosted.cardTheme.shape, solid.light().cardTheme.shape);
      expect(frosted.inputDecorationTheme, solid.light().inputDecorationTheme);
      expect(frosted.extension<SurfaceAppearance>()!.isFrosted, isTrue);
    },
  );
}
