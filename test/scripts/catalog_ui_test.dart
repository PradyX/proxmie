import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_icons.dart';
import 'package:proxmie/features/scripts/data/catalog_repository.dart';

import '../connections/helpers.dart';
import '../notifications/fixtures.dart';
import 'fixtures.dart';

void main() {
  late ProviderContainer container;
  late FixtureCatalogRepository repository;

  Future<void> start(
    WidgetTester tester, {
    Size size = const Size(390, 900),
    double scale = 1,
    Brightness brightness = Brightness.light,
  }) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    tester.platformDispatcher.platformBrightnessTestValue = brightness;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
    repository = FixtureCatalogRepository();
    container = ProviderContainer(
      overrides: [
        connectionStoreProvider.overrideWithValue(MemoryConnectionStore()),
        notificationStoreProvider.overrideWithValue(MemoryNotificationStore()),
        catalogRepositoryProvider.overrideWithValue(repository),
        catalogStoreProvider.overrideWithValue(MemoryCatalogStore()),
        catalogClockProvider.overrideWithValue(() => catalogTime),
        catalogIconRepositoryProvider.overrideWithValue(FixtureCatalogIcons()),
        companionPrefProvider.overrideWithValue(CatalogPrefStore()),
      ],
    );
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const ProxmieApp(),
      ),
    );
    container.read(appRouterProvider).go('/scripts');
    await tester.pumpAndSettle();
  }

  Future<void> cleanup(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump();
    container.dispose();
    tester.view.resetPhysicalSize();
    tester.view.resetDevicePixelRatio();
    tester.platformDispatcher.clearTextScaleFactorTestValue();
    tester.platformDispatcher.clearPlatformBrightnessTestValue();
  }

  testWidgets(
    'new bottom menu browses without a saved server or shell credentials',
    (tester) async {
      try {
        await start(tester);
        final nav = tester.widget<NavigationBar>(find.byType(NavigationBar));
        expect(nav.destinations.length, 5);
        expect(nav.selectedIndex, 3);
        expect(find.text('Scripts'), findsOneWidget);
        expect(find.text('AdGuard Home'), findsOneWidget);
        expect(container.read(liveConnectionProvider).saved, isNull);
        expect(repository.calls, 1);
        expect(find.text('Install'), findsNothing);
        container.read(appRouterProvider).go('/scripts/support');
        await tester.pumpAndSettle();
        expect(
          container
              .read(appRouterProvider)
              .routeInformationProvider
              .value
              .uri
              .path,
          '/scripts',
        );
        expect(find.text('AdGuard Home'), findsOneWidget);
      } finally {
        await cleanup(tester);
      }
    },
  );

  testWidgets('search, favorites, category filter and details remain native', (
    tester,
  ) async {
    try {
      await start(tester);
      await tester.enterText(
        find.byKey(const Key('scripts-search')),
        'adguard',
      );
      await tester.pumpAndSettle();
      expect(find.text('AdGuard Home'), findsOneWidget);
      expect(find.text('Home Assistant OS'), findsNothing);
      final favorite = find.byTooltip('Favorite AdGuard Home');
      await tester.ensureVisible(favorite);
      await tester.tap(favorite);
      await tester.pumpAndSettle();
      expect(container.read(scriptFavoritesProvider).slugs, {'adguard'});
      await tester.ensureVisible(find.text('View details'));
      await tester.tap(find.text('View details'));
      await tester.pumpAndSettle();
      expect(find.text('Install with Proxmie'), findsOneWidget);
      expect(find.text('Upstream: Listed upstream'), findsOneWidget);
      expect(find.text('Install'), findsOneWidget);
      expect(find.text('Copy script'), findsOneWidget);
      container.read(appRouterProvider).go('/scripts');
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const Key('scripts-search')), '');
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('scripts-category')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Host Management').last);
      await tester.pumpAndSettle();
      expect(
        find.text('Proxmox Datacenter Manager Post Install'),
        findsOneWidget,
      );
      expect(find.text('AdGuard Home'), findsNothing);
    } finally {
      await cleanup(tester);
    }
  });

  testWidgets('the selected category keeps its label legible', (tester) async {
    try {
      await start(tester, size: const Size(1200, 900));
      final label = find.text('All categories');
      expect(label, findsOneWidget);
      final tile = tester.widget<ListTile>(
        find.ancestor(of: label, matching: find.byType(ListTile)).first,
      );
      final scheme = Theme.of(tester.element(label)).colorScheme;
      expect(tile.selected, isTrue);
      // The fill is secondaryContainer; its own foreground is the only text
      // colour that stays readable on it.
      expect(tile.selectedColor, scheme.onSecondaryContainer);
    } finally {
      await cleanup(tester);
    }
  });

  testWidgets(
    'development detail installs and copies the canonical command without a server',
    (tester) async {
      String? copied;
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        SystemChannels.platform,
        (call) async {
          if (call.method == 'Clipboard.setData') {
            copied = (call.arguments as Map)['text'] as String;
          }
          return null;
        },
      );
      try {
        await start(tester);
        container.read(appRouterProvider).go('/scripts/victorialogs');
        await tester.pumpAndSettle();
        expect(find.text('Installation unavailable'), findsNothing);
        expect(
          find.textContaining('no verified Proxmie adapter'),
          findsNothing,
        );
        expect(
          tester
              .widget<FilledButton>(
                find.widgetWithText(FilledButton, 'Install'),
              )
              .onPressed,
          isNotNull,
        );
        await tester.ensureVisible(find.text('Copy script'));
        await tester.tap(find.text('Copy script'));
        await tester.pumpAndSettle();
        expect(
          copied,
          "bash -c 'script=\$(curl -fsSL -- \"https://raw.githubusercontent.com/community-scripts/DevScripts/main/ct/victorialogs.sh\") || exit \$?; bash -c \"\$script\"'",
        );
        expect(container.read(liveConnectionProvider).saved, isNull);
        await tester.ensureVisible(
          find.widgetWithText(FilledButton, 'Install'),
        );
        await tester.pumpAndSettle();
        await tester.tap(find.widgetWithText(FilledButton, 'Install'));
        await tester.pumpAndSettle();
        expect(find.text('Install VictoriaLogs'), findsOneWidget);
        expect(find.text('Choose a server'), findsOneWidget);
        expect(find.text('Copy script'), findsOneWidget);
      } finally {
        await cleanup(tester);
        tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
          SystemChannels.platform,
          null,
        );
      }
    },
  );

  testWidgets('refresh failure retains cards and announces saved catalog', (
    tester,
  ) async {
    try {
      await start(tester);
      repository.response = const CatalogResponse(html: '<html>changed</html>');
      await tester.tap(find.text('Refresh catalog'));
      await tester.pumpAndSettle();
      expect(find.text('Showing the saved catalog'), findsOneWidget);
      expect(find.text('AdGuard Home'), findsOneWidget);
      expect(container.read(scriptCatalogProvider).failure, isNotNull);
    } finally {
      await cleanup(tester);
    }
  });

  for (final size in [const Size(360, 800), const Size(1440, 1000)]) {
    for (final brightness in Brightness.values) {
      for (final scale in [1.0, 2.0]) {
        testWidgets(
          'catalog and details fit ${size.width} ${brightness.name} ${scale}x',
          (tester) async {
            try {
              await start(
                tester,
                size: size,
                brightness: brightness,
                scale: scale,
              );
              expect(tester.takeException(), isNull);
              expect(find.text('Community Scripts'), findsOneWidget);
              container.read(appRouterProvider).go('/scripts/adguard');
              await tester.pumpAndSettle();
              expect(find.text('Install'), findsOneWidget);
              expect(find.text('Copy script'), findsOneWidget);
              expect(tester.takeException(), isNull);
              container
                  .read(appRouterProvider)
                  .go('/scripts/victorialogs/install');
              await tester.pumpAndSettle();
              expect(find.text('Copy script'), findsOneWidget);
              expect(find.text('Choose a server'), findsOneWidget);
              expect(tester.takeException(), isNull);
            } finally {
              await cleanup(tester);
            }
          },
        );
      }
    }
  }

  testWidgets('unknown deep link stays read-only with a useful return path', (
    tester,
  ) async {
    try {
      await start(tester);
      container.read(appRouterProvider).go('/scripts/not-in-catalog');
      await tester.pumpAndSettle();
      expect(find.text('Script unavailable'), findsOneWidget);
      expect(find.text('Install'), findsNothing);
    } finally {
      await cleanup(tester);
    }
  });
}
