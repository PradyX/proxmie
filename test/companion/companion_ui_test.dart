import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import '../guest_reuse/fixtures.dart' show MemoryReuseStore;
import '../guest_management/fixtures.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import '../notifications/fixtures.dart';
import 'package:flutter/material.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import '../scripts/installation_fixtures.dart';
import '../scripts/fixtures.dart'
    show FixtureCatalogRepository, MemoryCatalogStore, FixtureCatalogIcons;
import 'package:proxmie/features/scripts/application/catalog_icons.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/companion/presentation/guests_page.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import '../provisioning/fixtures.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/shared/widgets/proxmie_logo.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../operations/fixtures.dart' show MemoryOperationStore;

void main() {
  late ProviderContainer container;
  late MemoryConnectionStore store;
  late InventoryFixtureTransport transport;
  Future<void> start(
    WidgetTester tester, {
    bool saved = true,
    bool supported = true,
    Size size = const Size(1200, 1000),
    double textScale = 1,
  }) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
    store = MemoryConnectionStore()..saved = saved ? fixtureConnection() : null;
    transport = InventoryFixtureTransport();
    container = ProviderContainer(
      overrides: [
        guestReuseStoreProvider.overrideWithValue(MemoryReuseStore()),
        installationStoreProvider.overrideWithValue(MemoryInstallationStore()),
        catalogRepositoryProvider.overrideWithValue(FixtureCatalogRepository()),
        catalogStoreProvider.overrideWithValue(MemoryCatalogStore()),
        catalogIconRepositoryProvider.overrideWithValue(FixtureCatalogIcons()),
        notificationStoreProvider.overrideWithValue(MemoryNotificationStore()),
        liveConnectionsSupportedProvider.overrideWithValue(supported),
        connectionStoreProvider.overrideWithValue(store),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        provisioningStoreProvider.overrideWithValue(MemoryProvisioningStore()),
        guestChangeStoreProvider.overrideWithValue(MemoryChanges()),
      ],
    );
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const ProxmieApp(),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> go(WidgetTester tester, String route) async {
    container.read(appRouterProvider).go(route);
    await tester.pumpAndSettle();
  }

  Future<void> tap(WidgetTester tester, String text) async {
    final target = find.text(text).last;
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.pumpAndSettle();
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    await tester.tap(target);
    await tester.pumpAndSettle();
  }

  Future<void> enterToken(WidgetTester tester) async {
    await tester.enterText(
      find.byKey(const Key('api-token-id')),
      fixtureToken().id,
    );
    await tester.enterText(
      find.byKey(const Key('api-token-secret')),
      fixtureToken().secretForStorage,
    );
    await tap(tester, 'Continue');
  }

  void check(String name, Future<void> Function(WidgetTester) body) {
    testWidgets(name, (tester) async {
      try {
        await body(tester);
      } finally {
        await tester.pumpWidget(const SizedBox());
        await tester.pump();
        container.dispose();
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
        tester.platformDispatcher.clearTextScaleFactorTestValue();
        tester.platformDispatcher.clearPlatformBrightnessTestValue();
      }
    });
  }

  check('installer keeps inventory active; catalog browsing pauses it', (
    tester,
  ) async {
    await start(tester);
    await go(tester, '/home');
    expect(container.read(liveInventoryProvider).monitoring, true);
    await go(tester, '/scripts');
    expect(container.read(liveInventoryProvider).monitoring, false);
    await go(tester, '/scripts/adguard/install');
    expect(container.read(liveInventoryProvider).monitoring, true);
    expect(container.read(liveInventoryProvider).fresh, true);
    expect(find.text('Install AdGuard Home'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  check(
    'welcome validates HTTPS, suggests optional Tailscale backup and connects with a token',
    (tester) async {
      await start(tester, saved: false);
      expect(find.text('Explore with a sample server'), findsNothing);
      await tap(tester, 'Continue');
      expect(
        find.text('Enter your server address to continue.'),
        findsOneWidget,
      );
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'http://primary.example:8006',
      );
      await tap(tester, 'Continue');
      expect(find.text('Use HTTPS for real credentials.'), findsOneWidget);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'pve.lab.ts.net:8006',
      );
      await tester.testTextInput.receiveAction(TextInputAction.next);
      await tester.pumpAndSettle();
      expect(find.text('This looks like a Tailscale address.'), findsOneWidget);
      await tap(tester, 'Skip for now');
      expect(find.byKey(const Key('api-connection-help')), findsOneWidget);
      await enterToken(tester);
      expect(find.text('Skipped · you can add it later'), findsOneWidget);
      expect(store.saved, isNull);
      await tap(tester, 'Connect and save');
      final session = container.read(companionProvider);
      expect(session.profiles, hasLength(1));
      expect(session.activeProfile!.localBackup, isNull);
      expect(session.activeProfile!.primary.url, 'https://pve.lab.ts.net:8006');
      expect(container.read(liveConnectionProvider).connected, isTrue);
      expect(find.byKey(const Key('service-canvas-heading')), findsOneWidget);
      expect(find.text('Logout'), findsNothing);
    },
  );

  check(
    'editing backup retains the secure profile; removal clears resource data without replacement',
    (tester) async {
      await start(tester);
      final id = store.saved!.id;
      await go(tester, '/connections/edit/$id');
      await tap(tester, 'Continue');
      await tap(tester, 'Remove backup address');
      await tap(tester, 'Skip for now');
      await tap(tester, 'Continue');
      await tap(tester, 'Connect and save');
      expect(container.read(companionProvider).profiles, hasLength(1));
      expect(container.read(companionProvider).activeId, id);
      expect(store.saved!.localBackup, isNull);
      await go(tester, '/connections');
      await tap(tester, 'Remove connection');
      await tap(tester, 'Remove saved data');
      expect(container.read(companionProvider).profiles, isEmpty);
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      await go(tester, '/home');
      expect(find.text('Let’s find your way home.'), findsOneWidget);
      expect(find.text('Atlas'), findsNothing);
      await tap(tester, 'Connect your server');
      expect(find.text('Hey, I’m Proxmie.'), findsOneWidget);
    },
  );

  check(
    'toolbar shows only verified primary or fallback state and remains truthful after disconnect',
    (tester) async {
      await start(tester);
      expect(
        tester.widget<ProxmieLogo>(find.byType(ProxmieLogo)).compact,
        isFalse,
      );
      final status = find.byKey(const Key('connection-status'));
      expect(find.text('Connected'), findsOneWidget);
      expect(
        find.descendant(of: status, matching: find.text('Connected')),
        findsOneWidget,
      );
      await tester.tap(status);
      await tester.pumpAndSettle();
      expect(find.text('Active · primary'), findsOneWidget);
      expect(find.text('https://primary.example:8006'), findsWidgets);
      expect(find.text('Verified Proxmox VE connection.'), findsOneWidget);
      await tester.tap(status);
      await tester.pumpAndSettle();
      transport.primaryFailure = ConnectionProblem.unreachable;
      await container.read(liveConnectionProvider.notifier).reconnect();
      await tester.pumpAndSettle();
      await tester.tap(status);
      await tester.pumpAndSettle();
      expect(find.text('Active · local backup'), findsOneWidget);
      expect(find.text('https://backup.example:8006'), findsWidgets);
      await tester.tap(status);
      await container.read(liveConnectionProvider.notifier).disconnect();
      await tester.pumpAndSettle();
      expect(find.text('Connected'), findsNothing);
      expect(
        find.descendant(of: status, matching: find.text('Disconnected')),
        findsOneWidget,
      );
      expect(find.text('Disconnected'), findsOneWidget);
    },
  );

  check('VMs & LXCs is second and pages replace each other immediately', (
    tester,
  ) async {
    await start(tester, size: const Size(390, 844));
    final bar = tester.widget<NavigationBar>(find.byType(NavigationBar));
    expect(
      bar.destinations.cast<NavigationDestination>().map((item) => item.label),
      ['Home', 'VMs & LXCs', 'Nodes', 'Scripts', 'Settings'],
    );
    bar.onDestinationSelected!(1);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 16));
    expect(find.byKey(const Key('service-canvas-heading')), findsNothing);
    expect(find.byType(GuestsPage), findsOneWidget);
    bar.onDestinationSelected!(2);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 16));
    expect(find.byType(GuestsPage), findsNothing);
    expect(find.text('The heart of your lab.'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  check('connection popup fits a small phone with 200 percent text', (
    tester,
  ) async {
    await start(tester, size: const Size(320, 640), textScale: 2);
    await tester.tap(find.byKey(const Key('connection-status')));
    await tester.pumpAndSettle();
    expect(find.text('Active · primary'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  check(
    'old demo URLs lead to token setup, and resource/settings routes expose no sample controls',
    (tester) async {
      await start(tester, saved: false);
      for (final route in ['/?demo=1', '/connections/new?demo=1']) {
        await go(tester, route);
        await tester.enterText(
          find.byKey(const Key('server-address')),
          'primary.example:8006',
        );
        await tap(tester, 'Continue');
        await tap(tester, 'Skip for now');
        expect(find.byKey(const Key('api-token-id')), findsOneWidget);
        expect(store.saved, isNull);
        expect(transport.reads, isEmpty);
      }
      for (final route in [
        '/home',
        '/guests',
        '/nodes',
        '/home/storage',
        '/guests/activity',
        '/connections',
        '/settings',
      ]) {
        await go(tester, route);
        expect(find.text('Demo'), findsNothing);
        expect(find.text('Add sample profile'), findsNothing);
        expect(find.text('Explore sample mode'), findsNothing);
        expect(find.text('Demo situation'), findsNothing);
        expect(find.text('Explore your companion'), findsNothing);
        expect(find.text('Atlas'), findsNothing);
        expect(tester.takeException(), isNull, reason: route);
      }
      expect(container.read(companionProvider).profiles, isEmpty);
      expect(transport.resourceReads, isEmpty);
    },
  );

  check(
    'core real-connection routes fit phone and desktop at 200 percent text in both themes',
    (tester) async {
      await start(tester, size: const Size(320, 640), textScale: 2);
      final routes = [
        '/',
        '/home',
        '/home/services',
        '/nodes',
        '/nodes/alpha',
        '/guests',
        '/guests/container-101',
        '/guests/vm-100',
        '/guests/container-101/console',
        '/guests/vm-100/graphical',
        '/guests/create',
        '/home/backups',
        '/home/backups/1',
        '/connections',
        '/connections/edit/${store.saved!.id}',
        '/settings',
      ];
      for (final size in [const Size(320, 640), const Size(1280, 900)]) {
        tester.view.physicalSize = size;
        for (final brightness in Brightness.values) {
          tester.platformDispatcher.platformBrightnessTestValue = brightness;
          for (final route in routes) {
            await go(tester, route);
            expect(
              tester.takeException(),
              isNull,
              reason: '$route $size $brightness',
            );
          }
        }
      }
    },
  );

  check(
    'address hints remain correctable and review exposes selected addresses accessibly',
    (tester) async {
      await start(
        tester,
        saved: false,
        size: const Size(320, 900),
        textScale: 2,
      );
      await tester.enterText(
        find.byKey(const Key('server-address')),
        '100.88.1.2:8006',
      );
      await tap(tester, 'Continue');
      final dropdown = find.byType(DropdownButtonFormField<AddressKind>);
      await tester.ensureVisible(dropdown);
      await tester.tap(dropdown);
      await tester.pumpAndSettle();
      await tap(tester, 'Local network');
      expect(find.text('This looks like a Tailscale address.'), findsNothing);
      await tap(tester, 'Skip for now');
      await enterToken(tester);
      final semantics = tester.ensureSemantics();
      try {
        await tester.ensureVisible(find.text('https://100.88.1.2:8006'));
        await tester.pump();
        expect(
          find.bySemanticsLabel(
            RegExp(RegExp.escape('https://100.88.1.2:8006')),
          ),
          findsWidgets,
        );
      } finally {
        semantics.dispose();
      }
      await tap(tester, 'Connect and save');
      expect(
        container.read(companionProvider).activeProfile!.kind,
        AddressKind.local,
      );
      expect(tester.takeException(), isNull);
    },
  );

  check(
    'unsupported platforms show availability with no demo bypass or synthetic inventory',
    (tester) async {
      await start(tester, saved: false, supported: false);
      await go(tester, '/?demo=1');
      expect(find.text('Connect from Android or macOS'), findsOneWidget);
      expect(
        tester
            .widget<FilledButton>(find.widgetWithText(FilledButton, 'Continue'))
            .onPressed,
        isNull,
      );
      expect(find.text('Use demo setup'), findsNothing);
      expect(find.text('Explore with a sample server'), findsNothing);
      await go(tester, '/home');
      expect(container.read(companionProvider).profiles, isEmpty);
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      expect(transport.resourceReads, isEmpty);
    },
  );

  check('keyboard can move through first-run controls', (tester) async {
    await start(tester, saved: false);
    await tester.sendKeyEvent(LogicalKeyboardKey.tab);
    await tester.pump();
    expect(FocusManager.instance.primaryFocus?.context?.widget, isA<Focus>());
    await tester.enterText(
      find.byKey(const Key('server-address')),
      '192.168.1.10:8006',
    );
    await tester.testTextInput.receiveAction(TextInputAction.next);
    await tester.pumpAndSettle();
    expect(find.text('Want an optional backup address?'), findsOneWidget);
  });

  check('settings holds the saved connection card', (tester) async {
    await start(tester, size: const Size(1200, 1000));
    await go(tester, '/settings');
    // The old Servers destination is gone; its route now lands here.
    expect(find.text('Make yourself at home.'), findsOneWidget);
    expect(find.text('Edit connection'), findsOneWidget);
    expect(find.text('Remove connection'), findsOneWidget);
    // Wide cards put the connection facts in two columns, not one thin strip.
    final addressLabel = container.read(liveConnectionProvider).connected
        ? 'Active address'
        : 'Saved primary';
    final address = tester.getTopLeft(find.text(addressLabel));
    final authentication = tester.getTopLeft(find.text('Authentication'));
    expect(authentication.dy, address.dy);
    expect(authentication.dx, greaterThan(address.dx));
    // The right-hand column reads against the card's right edge, and removal
    // is coloured as the destructive action it is.
    expect(
      tester.getTopRight(find.text('Authentication')).dx,
      greaterThan(tester.getTopRight(find.text(addressLabel)).dx),
    );
    final remove = tester.widget<TextButton>(
      find.widgetWithText(TextButton, 'Remove connection'),
    );
    expect(
      remove.style?.foregroundColor?.resolve(const <WidgetState>{}),
      Theme.of(
        tester.element(find.text('Remove connection')),
      ).colorScheme.error,
    );
    await go(tester, '/connections');
    expect(find.text('Make yourself at home.'), findsOneWidget);
  });
}
