import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/appearance_store.dart';
import 'package:proxmie/core/theme/theme_mode_store.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/presentation/accent_theme_tile.dart';
import 'package:proxmie/features/companion/presentation/companion_shell.dart';
import 'package:proxmie/features/companion/presentation/settings_page.dart';

void main() {
  final channel = const MethodChannel(
    'plugins.it_nomads.com/flutter_secure_storage',
  );
  late Map<String, String> records;
  late ProviderContainer container;
  late GoRouter router;
  var rejectWrite = false;
  setUp(() {
    records = {};
    rejectWrite = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          final arguments = call.arguments as Map;
          if (call.method == 'read') return records[arguments['key']];
          if (call.method == 'write') {
            if (rejectWrite) throw PlatformException(code: 'storage');
            records[arguments['key'] as String] = arguments['value'] as String;
          }
          return null;
        });
    router = GoRouter(
      initialLocation: '/settings',
      routes: [
        GoRoute(
          path: '/settings',
          builder: (_, _) => const CompanionShell(
            location: '/settings',
            child: CompanionPageBody(child: CompanionSettingsPage()),
          ),
        ),
      ],
    );
    container = ProviderContainer(
      overrides: [appRouterProvider.overrideWithValue(router)],
    );
  });
  tearDown(() {
    router.dispose();
    container.dispose();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pump(
    WidgetTester tester, {
    Size size = const Size(1200, 900),
    double textScale = 1,
  }) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
      tester.platformDispatcher.clearTextScaleFactorTestValue();
      tester.platformDispatcher.clearAccessibilityFeaturesTestValue();
    });
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const ProxmieApp(),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> select(WidgetTester tester, String label) async {
    final finder = find.text(label);
    await tester.ensureVisible(finder);
    await tester.pumpAndSettle();
    await tester.tap(finder);
    await tester.pumpAndSettle();
  }

  ThemeData theme(WidgetTester tester) =>
      Theme.of(tester.element(find.byType(CompanionSettingsPage)));
  Finder slider(String key) => find.descendant(
    of: find.byKey(ValueKey(key)),
    matching: find.byType(Slider),
  );

  testWidgets(
    'compact tonal strips retain both surface styles and interface controls',
    (tester) async {
      await pump(tester);
      expect(find.text('Solid'), findsOneWidget);
      expect(find.text('Frosted'), findsOneWidget);
      expect(find.byType(AccentThemeTile), findsNWidgets(32));
      final tileSize = tester.getSize(
        find.byKey(const ValueKey('accent-proxmie')),
      );
      expect(tileSize.width, lessThanOrEqualTo(160));
      expect(tileSize.height, inInclusiveRange(48, 100));
      expect(find.text('Interface'), findsOneWidget);
      expect(find.text('Contrast'), findsOneWidget);
      expect(find.text('Glass opacity'), findsOneWidget);
      expect(find.text('Pink'), findsOneWidget);
      expect(find.text('Red'), findsNothing);
      expect(find.text('Proxmie (default)'), findsOneWidget);
      expect(find.text('Grey'), findsOneWidget);
      expect(
        tester
            .widget<AccentThemeTile>(
              find.byKey(const ValueKey('accent-proxmie')),
            )
            .selected,
        isTrue,
      );
      expect(theme(tester).colorScheme, MaterialTheme.lightScheme());
      expect(find.byType(BackdropFilter), findsNothing);
      expect(
        tester.widget<Slider>(slider('appearance-glass-opacity')).onChanged,
        isNull,
      );
      expect(records, isEmpty);
    },
  );

  testWidgets(
    'selected default chips use readable red roles at 135 percent contrast',
    (tester) async {
      records[SecureAppearanceStore.key] =
          '{"schemaVersion":1,"contrast":1.35}';
      await pump(tester);
      for (final mode in ['Light', 'Dark']) {
        await select(tester, mode);
        final colors = theme(tester).colorScheme;
        final background = theme(tester).chipTheme.selectedColor!;
        final foreground = DefaultTextStyle.of(
          tester.element(find.text(mode)),
        ).style.color!;
        expect(background, colors.secondaryContainer);
        expect(HSVColor.fromColor(background).hue, inInclusiveRange(0, 25));
        expect(foreground, colors.onSecondaryContainer);
        final a = foreground.computeLuminance();
        final b = background.computeLuminance();
        final ratio = a > b ? (a + .05) / (b + .05) : (b + .05) / (a + .05);
        expect(ratio, greaterThanOrEqualTo(4.5));
      }
    },
  );

  testWidgets(
    'palette and surface buttons update the app theme and persist independently of mode',
    (tester) async {
      await pump(tester);
      for (final (accent, label) in [
        (AccentColor.green, 'Green'),
        (AccentColor.blue, 'Blue'),
        (AccentColor.purple, 'Purple'),
        (AccentColor.teal, 'Teal'),
        (AccentColor.orange, 'Orange'),
        (AccentColor.pink, 'Pink'),
        (AccentColor.amber, 'Amber'),
        (AccentColor.grey, 'Grey'),
      ]) {
        await select(tester, label);
        expect(
          theme(tester).colorScheme,
          MaterialTheme(
            const TextTheme(),
            accent: accent,
          ).scheme(Brightness.light),
        );
        expect(
          tester
              .widget<AccentThemeTile>(
                find.byKey(ValueKey('accent-${accent.name}')),
              )
              .selected,
          isTrue,
        );
      }
      await select(tester, 'Frosted');
      expect(find.byType(BackdropFilter), findsWidgets);
      expect(theme(tester).scaffoldBackgroundColor.a, lessThan(1));
      expect(theme(tester).cardTheme.color!.a, closeTo(.78, .01));
      await select(tester, 'Rack');
      expect(
        container.read(appearanceProvider).preferences.homeStyle,
        HomeStyle.rack,
      );
      expect(
        jsonDecode(records[SecureAppearanceStore.key]!)['homeStyle'],
        'rack',
      );
      expect(
        tester
            .widget<ChoiceChip>(find.byKey(const ValueKey('home-style-rack')))
            .selected,
        isTrue,
      );
      await select(tester, 'Bento');
      expect(
        container.read(appearanceProvider).preferences.homeStyle,
        HomeStyle.bento,
      );
      await select(tester, 'Dark');
      expect(theme(tester).brightness, Brightness.dark);
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.grey,
      );
      expect(jsonDecode(records[SecureThemeModeStore.key]!)['mode'], 'dark');
      expect(
        jsonDecode(records[SecureAppearanceStore.key]!)['surfaceStyle'],
        'frosted',
      );
      await select(tester, 'Proxmie (default)');
      await select(tester, 'Solid');
      expect(theme(tester).colorScheme, MaterialTheme.darkScheme());
      expect(find.byType(BackdropFilter), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'interface sliders save once on release and opaque glass skips blur',
    (tester) async {
      await pump(tester);
      await select(tester, 'Frosted');
      for (final key in ['appearance-contrast', 'appearance-glass-opacity']) {
        final control = slider(key);
        await tester.ensureVisible(control);
        await tester.pumpAndSettle();
        final rect = tester.getRect(control);
        await tester.tapAt(Offset(rect.right - 12, rect.center.dy));
        await tester.pumpAndSettle();
      }
      expect(container.read(appearanceProvider).preferences.contrast, 2);
      expect(container.read(appearanceProvider).preferences.glassOpacity, 1);
      expect(theme(tester).scaffoldBackgroundColor.a, 1);
      expect(find.byType(BackdropFilter), findsNothing);
      await select(tester, 'Tokyo Night');
      expect(container.read(appearanceProvider).preferences.contrast, 2);
      expect(container.read(appearanceProvider).preferences.glassOpacity, 1);
      expect(
        jsonDecode(records[SecureAppearanceStore.key]!)['accent'],
        'omarchy.tokyo-night',
      );
      await select(tester, 'Solid');
      expect(
        tester.widget<Slider>(slider('appearance-glass-opacity')).onChanged,
        isNull,
      );
      await select(tester, 'Frosted');
      expect(
        tester.widget<Slider>(slider('appearance-glass-opacity')).onChanged,
        isNotNull,
      );
      expect(container.read(appearanceProvider).preferences.glassOpacity, 1);
    },
  );

  testWidgets(
    'corrupt/future records stay protected and load errors offer retry',
    (tester) async {
      records[SecureAppearanceStore.key] = '{broken';
      await pump(tester);
      expect(
        find.text(
          'Could not load appearance preferences. Retry to keep your saved choices.',
        ),
        findsOneWidget,
      );
      expect(
        tester
            .widget<AccentThemeTile>(find.byKey(const ValueKey('accent-blue')))
            .onSelected,
        isNull,
      );
      records.remove(SecureAppearanceStore.key);
      await select(tester, 'Retry');
      await select(tester, 'Blue');
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.blue,
      );
    },
  );

  testWidgets(
    'save failure keeps the applied palette and shows a recoverable error',
    (tester) async {
      await pump(tester);
      rejectWrite = true;
      await select(tester, 'Blue');
      expect(theme(tester).colorScheme, MaterialTheme.lightScheme());
      expect(
        find.text(
          'Could not save appearance preferences. Check device storage and try again.',
        ),
        findsOneWidget,
      );
      rejectWrite = false;
      await select(tester, 'Blue');
      expect(container.read(appearanceProvider).error, isNull);
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.blue,
      );
    },
  );

  for (final size in [
    const Size(320, 800),
    const Size(360, 800),
    const Size(1200, 900),
  ]) {
    testWidgets(
      'appearance controls fit $size at 200 percent text in light and dark',
      (tester) async {
        await pump(tester, size: size, textScale: 2);
        await select(tester, 'Frosted');
        await select(tester, 'Rack');
        await select(tester, 'Bento');
        await select(tester, 'Proxmie (default)');
        await select(tester, 'Grey');
        await select(tester, 'Dark');
        await tester.ensureVisible(slider('appearance-glass-opacity'));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await select(tester, 'Light');
        expect(tester.takeException(), isNull);
      },
    );
  }

  testWidgets(
    'palette choices expose selectable button semantics and keyboard activation',
    (tester) async {
      final semantics = tester.ensureSemantics();
      try {
        await pump(tester);
        await tester.ensureVisible(find.byKey(const ValueKey('accent-blue')));
        await tester.pumpAndSettle();
        expect(
          tester.getSemantics(find.byKey(const ValueKey('accent-blue'))),
          matchesSemantics(
            label: 'Blue',
            isButton: true,
            hasEnabledState: true,
            isEnabled: true,
            hasSelectedState: true,
            isSelected: false,
            hasTapAction: true,
          ),
        );
        Focus.of(tester.element(find.text('Blue'))).requestFocus();
        await tester.pump();
        await tester.sendKeyEvent(LogicalKeyboardKey.enter);
        await tester.pumpAndSettle();
        expect(
          container.read(appearanceProvider).preferences.accent,
          AccentColor.blue,
        );
      } finally {
        semantics.dispose();
      }
    },
  );

  testWidgets(
    'horizontal collection reaches every palette without changing selection',
    (tester) async {
      await pump(tester, size: const Size(360, 800));
      final picker = find.byKey(const ValueKey('accent-palette-scroll'));
      await tester.ensureVisible(picker);
      await tester.pumpAndSettle();
      final scroll = tester.widget<SingleChildScrollView>(picker).controller!;
      expect(scroll.position.maxScrollExtent, greaterThan(0));
      expect(find.textContaining('Show Omarchy'), findsNothing);
      for (final accent in AccentColor.values) {
        final tile = find.byKey(ValueKey('accent-${accent.name}'));
        await tester.ensureVisible(tile);
        await tester.pumpAndSettle();
        expect(tile.hitTestable(), findsOneWidget);
      }
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.proxmie,
      );
      expect(records, isEmpty);
      await select(tester, 'Tokyo Night');
      expect(
        jsonDecode(records[SecureAppearanceStore.key]!)['accent'],
        'omarchy.tokyo-night',
      );
      expect(
        theme(tester).colorScheme,
        const MaterialTheme(
          TextTheme(),
          accent: AccentColor.omarchyTokyoNight,
        ).scheme(Brightness.light),
      );
      scroll.jumpTo(0);
      await tester.pumpAndSettle();
      expect(find.text('Selected: Omarchy · Tokyo Night'), findsOneWidget);
      expect(
        container.read(appearanceProvider).preferences.accent,
        AccentColor.omarchyTokyoNight,
      );
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('saved Omarchy choice is visible after asynchronous restore', (
    tester,
  ) async {
    records[SecureAppearanceStore.key] =
        '{"schemaVersion":1,"accent":"omarchy.white","surfaceStyle":"frosted","contrast":1.35,"glassOpacity":0.9}';
    await pump(tester, size: const Size(360, 800), textScale: 2);
    final picker = find.byKey(const ValueKey('accent-palette-scroll'));
    final scroll = tester.widget<SingleChildScrollView>(picker).controller!;
    expect(scroll.offset, greaterThan(0));
    final tile = find.byKey(const ValueKey('accent-omarchyWhite'));
    await tester.ensureVisible(picker);
    await tester.pumpAndSettle();
    expect(tile.hitTestable(), findsOneWidget);
    expect(find.text('Selected: Omarchy · White'), findsOneWidget);
    expect(theme(tester).cardTheme.color!.a, closeTo(.9, .005));
    expect(container.read(appearanceProvider).preferences.contrast, 1.35);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'offscreen Omarchy keyboard focus scrolls into view before activation',
    (tester) async {
      final semantics = tester.ensureSemantics();
      try {
        await pump(tester, size: const Size(360, 800));
        final tile = find.byKey(const ValueKey('accent-omarchyNord'));
        Focus.of(tester.element(find.text('Nord'))).requestFocus();
        await tester.pumpAndSettle();
        expect(tile.hitTestable(), findsOneWidget);
        expect(
          tester.getSemantics(tile),
          matchesSemantics(
            label: 'Omarchy · Nord',
            isButton: true,
            hasEnabledState: true,
            isEnabled: true,
            hasSelectedState: true,
            isSelected: false,
            hasTapAction: true,
          ),
        );
        await tester.sendKeyEvent(LogicalKeyboardKey.enter);
        await tester.pumpAndSettle();
        expect(
          container.read(appearanceProvider).preferences.accent,
          AccentColor.omarchyNord,
        );
        expect(tester.takeException(), isNull);
      } finally {
        semantics.dispose();
      }
    },
  );
}
