import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import '../notifications/fixtures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/appearance_store.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/features/inventory/presentation/service_canvas_overview.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';

class _TestAppearanceStore implements AppearanceStore {
  AppearancePreferences preferences = const AppearancePreferences();

  @override
  Future<AppearancePreferences> load() async => preferences;

  @override
  Future<void> save(AppearancePreferences preferences) async {
    this.preferences = preferences;
  }
}

void main() {
  late ProviderContainer container;
  late InventoryFixtureTransport transport;
  late _TestAppearanceStore appearance;
  Future<void> boot(
    WidgetTester tester, {
    Size size = const Size(1280, 1000),
    double scale = 1,
    RefreshPolicy policy = const RefreshPolicy(),
  }) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = size;
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
    transport = InventoryFixtureTransport();
    appearance = _TestAppearanceStore();
    container = ProviderContainer(
      overrides: [
        appearanceStoreProvider.overrideWithValue(appearance),
        inventoryRefreshPolicyProvider.overrideWithValue(policy),
        notificationStoreProvider.overrideWithValue(MemoryNotificationStore()),
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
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

  Future<void> tap(WidgetTester tester, Finder target) async {
    await tester.ensureVisible(target);
    await tester.tap(target);
    await tester.pumpAndSettle();
  }

  void expectMatchingMetricHeights(WidgetTester tester) {
    final cards = [
      find.byKey(const Key('node-vital-cpu')),
      find.byKey(const Key('node-vital-memory')),
      find.byKey(const Key('node-vital-disk')),
      find.byKey(const Key('node-vital-uptime')),
    ];
    for (final card in cards) {
      expect(card, findsOneWidget);
    }
    for (var i = 0; i < cards.length; i += 2) {
      expect(
        tester.getSize(cards[i]).height,
        tester.getSize(cards[i + 1]).height,
      );
    }
  }

  void expectUsageRow(WidgetTester tester) {
    final metrics = [
      find.byKey(const Key('guest-usage-cpu')),
      find.byKey(const Key('guest-usage-memory')),
      find.byKey(const Key('guest-usage-disk')),
      find.byKey(const Key('guest-usage-uptime')),
    ];
    for (final metric in metrics) {
      expect(metric, findsOneWidget);
    }
    final top = tester.getTopLeft(metrics.first).dy;
    for (final metric in metrics.skip(1)) {
      expect(tester.getTopLeft(metric).dy, top);
    }
  }

  void resourceTest(String name, Future<void> Function(WidgetTester) body) {
    testWidgets(name, (tester) async {
      try {
        await body(tester);
      } finally {
        tester.binding.handleAppLifecycleStateChanged(
          AppLifecycleState.inactive,
        );
        tester.binding.handleAppLifecycleStateChanged(
          AppLifecycleState.resumed,
        );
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

  resourceTest(
    'live overview, node and guest details share one read with search and type/status filters',
    (tester) async {
      await boot(tester);
      expect(find.byKey(const Key('service-canvas-heading')), findsOneWidget);
      expect(find.text('1 / 2'), findsOneWidget);
      expect(find.text('online'), findsOneWidget);
      expect(find.byType(ServiceCanvasMetric), findsNWidgets(4));
      expect(find.byType(MetricTile), findsNothing);
      expect(find.byKey(const Key('resource-refresh')), findsNothing);
      final bell = find.byKey(const Key('notifications-button'));
      expect(
        find.ancestor(of: bell, matching: find.byType(AppBar)),
        findsOneWidget,
      );
      expect(
        tester.getTopLeft(bell).dx,
        lessThan(
          tester.getTopLeft(find.byKey(const Key('connection-status'))).dx,
        ),
      );
      expect(find.text('Refresh now'), findsNothing);
      await tap(tester, find.byKey(const Key('connection-status')));
      expect(find.byKey(const Key('resource-refresh')), findsOneWidget);
      expect(find.text('Refresh now'), findsOneWidget);
      await tap(tester, find.byKey(const Key('connection-status')));
      expect(find.text('Active address'), findsNothing);
      expect(find.text('Proxmox VE version'), findsNothing);
      expect(find.text('Connection settings'), findsNothing);
      expect(find.text('Immich'), findsNothing);
      expect(transport.resourceReads, hasLength(1));
      await go(tester, '/nodes');
      expect(find.text('Active address'), findsNothing);
      expect(find.text('Proxmox VE version'), findsNothing);
      await tap(tester, find.text('Explore alpha'));
      expectMatchingMetricHeights(tester);
      expect(find.text('4.0 GiB / 16.0 GiB'), findsOneWidget);
      expect(find.text('4 visible VMs & LXCs on this node'), findsNothing);
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);
      await go(tester, '/guests');
      expect(find.text('Active address'), findsNothing);
      final actionButtons = [
        find.byKey(const Key('create-guest')),
        find.byKey(const Key('reuse-guest')),
        find.byKey(const Key('guest-activity')),
      ];
      for (final action in actionButtons) {
        expect(
          tester.getTopLeft(action).dy,
          tester.getTopLeft(actionButtons.first).dy,
        );
        expect(tester.getSize(action), tester.getSize(actionButtons.first));
      }
      expect(find.text('Create a VM or LXC'), findsOneWidget);
      expect(find.text('Reuse Template'), findsOneWidget);
      await tester.enterText(
        find.byKey(const Key('live-guest-search')),
        'gard',
      );
      await tester.pumpAndSettle();
      expect(find.text('1 of 4 visible VMs & LXCs'), findsOneWidget);
      await tap(tester, find.widgetWithText(ChoiceChip, 'LXCs'));
      await tap(tester, find.widgetWithText(ChoiceChip, 'Stopped'));
      expect(find.text('Garden'), findsOneWidget);
      expect(find.text('Atlas'), findsNothing);
      final id = container.read(liveInventoryProvider).snapshot!.connectionId;
      await tap(
        tester,
        find.byKey(ValueKey('guest-disclosure/$id/container-101')),
      );
      await tap(tester, find.text('LXC details'));
      expect(find.text('LXC container 101'), findsOneWidget);
      expect(find.text('Active address'), findsNothing);
      expectUsageRow(tester);
      expect(find.text('Root disk'), findsOneWidget);
      expect(find.text('Unavailable'), findsWidgets);
      expect(
        find.textContaining('8.0 GiB', findRichText: true),
        findsOneWidget,
      );
      await tap(tester, find.text('Explore its node'));
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);
      expect(transport.resourceReads, hasLength(1));
      expect(tester.takeException(), isNull);
    },
  );
  resourceTest(
    'guest roster keeps its controls and columns in both home styles',
    (tester) async {
      await boot(tester, size: const Size(1600, 1200));
      for (final style in HomeStyle.values) {
        await container.read(appearanceProvider.notifier).setHomeStyle(style);
        await go(tester, '/guests');
        expect(find.text('VMs & LXCs'), findsWidgets);
        expect(find.text('Inventory'), findsNothing);
        expect(find.textContaining('Fresh'), findsNothing);
        expect(
          find.byKey(const Key('guest-inventory-columns')),
          findsOneWidget,
        );
        expect(find.byKey(const Key('create-guest')), findsOneWidget);
        expect(find.byKey(const Key('reuse-guest')), findsOneWidget);
        expect(find.byKey(const Key('guest-activity')), findsOneWidget);
        expect(find.byKey(const Key('guest-inventory-count')), findsOneWidget);
        expect(tester.takeException(), isNull);
      }
    },
  );
  resourceTest(
    'node detail back returns to the node list, not the previous tab',
    (tester) async {
      await boot(tester);
      await go(tester, '/guests');
      await tap(tester, find.byKey(const ValueKey('nav-/nodes')));
      expect(find.text('Explore alpha'), findsOneWidget);
      await tap(tester, find.text('Explore alpha'));
      expect(find.text('Back'), findsOneWidget);
      await tap(tester, find.text('Back'));
      expect(find.text('Explore alpha'), findsOneWidget);
      expect(find.text('Create a VM or LXC'), findsNothing);

      await tap(tester, find.text('Explore alpha'));
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(find.text('Explore alpha'), findsOneWidget);
      expect(find.text('Create a VM or LXC'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );
  resourceTest(
    'nested node details pop one route at a time back to where they were opened',
    (tester) async {
      await boot(tester, size: const Size(1600, 1400));
      await go(tester, '/guests');
      container.read(appRouterProvider).push('/guests/vm-100');
      await tester.pumpAndSettle();
      expect(find.text('Atlas'), findsOneWidget);
      expect(find.text('Explore its node'), findsOneWidget);

      await tap(tester, find.text('Explore its node'));
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);

      final connectionId = container
          .read(liveInventoryProvider)
          .snapshot!
          .connectionId;
      await tap(
        tester,
        find.byKey(ValueKey('node-guest/$connectionId/container-101')),
      );
      expect(find.text('LXC container 101'), findsOneWidget);
      await tap(tester, find.text('Back'));
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);

      await tap(tester, find.text('Open journal'));
      expect(find.text('Journal · alpha'), findsOneWidget);
      await tap(tester, find.text('Back'));
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);

      await tap(tester, find.text('local'));
      expect(find.byKey(const Key('storage-smart')), findsOneWidget);
      await tap(tester, find.text('Back'));
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);

      await tap(tester, find.text('All storage'));
      expect(find.text('Room for your lab.'), findsOneWidget);
      await tap(tester, find.text('Back'));
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);

      await tap(tester, find.text('Back'));
      expect(find.text('Atlas'), findsOneWidget);
      expect(find.text('Explore its node'), findsOneWidget);
      await tap(tester, find.text('Back'));
      expect(find.text('Create a VM or LXC'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );
  resourceTest(
    'inventory rows expand one at a time with API resources and distinct status dots',
    (tester) async {
      await boot(tester, size: const Size(1600, 1400));
      await go(tester, '/guests');
      final id = container.read(liveInventoryProvider).snapshot!.connectionId;
      final running = find.byKey(ValueKey('$id/vm-100'));
      final stopped = find.byKey(ValueKey('$id/container-101'));
      expect(
        tester.getTopLeft(stopped).dy,
        greaterThan(tester.getTopLeft(running).dy),
      );
      expect(tester.getTopLeft(running).dx, tester.getTopLeft(stopped).dx);
      expect(tester.getSize(running).width, tester.getSize(stopped).width);
      expect(find.byKey(const Key('guest-inventory-columns')), findsOneWidget);
      expect(find.text('12.0 MiB'), findsNothing);
      expect(find.text('VM details'), findsNothing);
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await tester.pumpAndSettle();
        final colors = Theme.of(tester.element(running)).colorScheme;
        final green = tester.widget<Icon>(
          find.descendant(of: running, matching: find.byIcon(Icons.circle)),
        );
        final red = tester.widget<Icon>(
          find.descendant(of: stopped, matching: find.byIcon(Icons.circle)),
        );
        expect(green.color, colors.connectionOnline);
        expect(red.color, colors.resourceStopped);
        expect(green.color, isNot(red.color));
      }
      await tap(tester, find.byKey(ValueKey('guest-disclosure/$id/vm-100')));
      final runningDetails = find.byKey(ValueKey('guest-expanded/$id/vm-100'));
      expect(
        find.descendant(of: runningDetails, matching: find.text('12.0 MiB')),
        findsOneWidget,
      );
      expect(
        find.descendant(
          of: runningDetails,
          matching: find.text('2 configured CPUs'),
        ),
        findsOneWidget,
      );
      expect(
        find.descendant(of: runningDetails, matching: find.text('1h 0m')),
        findsOneWidget,
      );
      await tap(
        tester,
        find.byKey(ValueKey('guest-disclosure/$id/container-101')),
      );
      expect(runningDetails, findsNothing);
      final stoppedDetails = find.byKey(
        ValueKey('guest-expanded/$id/container-101'),
      );
      expect(
        find.descendant(of: stoppedDetails, matching: find.text('1 CPU')),
        findsOneWidget,
      );
      expect(
        find.descendant(of: stoppedDetails, matching: find.text('1.0 GiB')),
        findsOneWidget,
      );
      expect(
        find.descendant(of: stoppedDetails, matching: find.text('8.0 GiB')),
        findsOneWidget,
      );
      await tester.enterText(
        find.byKey(const Key('live-guest-search')),
        'production',
      );
      await tester.pumpAndSettle();
      expect(find.text('Atlas'), findsOneWidget);
      expect(find.text('Garden'), findsNothing);
      await tap(tester, find.byKey(ValueKey('guest-disclosure/$id/vm-100')));
      await tap(tester, find.text('VM details'));
      expect(find.text('Network & disk activity'), findsOneWidget);
      expect(find.text('32.0 MiB'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );
  resourceTest(
    'expanded guest facts span the roster width instead of a fixed column',
    (tester) async {
      await boot(tester, size: const Size(1600, 1200));
      await go(tester, '/guests');
      final id = fixtureConnection().id;
      await tap(tester, find.byKey(ValueKey('guest-disclosure/$id/vm-100')));
      final card = find.byKey(ValueKey('guest-expanded/$id/vm-100'));
      final cpu = find.byKey(const Key('guest-expanded-stat-cpu'));
      final sent = find.byKey(const Key('guest-expanded-stat-network-sent'));
      expect(tester.getTopLeft(cpu).dy, tester.getTopLeft(sent).dy);
      expect(
        tester.getTopRight(sent).dx,
        closeTo(tester.getTopRight(card).dx - 16, 1.5),
      );
      expect(tester.takeException(), isNull);
    },
  );
  resourceTest(
    'failure shows stale data and disconnected toolbar; refresh recovers',
    (tester) async {
      await boot(tester);
      await go(tester, '/guests');
      transport.resourceFailure = ConnectionProblem.unreachable;
      await container.read(liveInventoryProvider.notifier).refresh();
      await tester.pumpAndSettle();
      expect(find.text('These are last-known values.'), findsOneWidget);
      expect(find.text('Last-known running'), findsOneWidget);
      final id = fixtureConnection().id;
      final running = find.byKey(ValueKey('$id/vm-100'));
      expect(
        find.descendant(of: running, matching: find.byIcon(Icons.history)),
        findsOneWidget,
      );
      expect(
        find.descendant(of: running, matching: find.byIcon(Icons.circle)),
        findsNothing,
      );
      expect(find.text('Connected'), findsNothing);
      expect(find.text('Atlas'), findsOneWidget);
      await go(tester, '/home');
      expect(find.text('These are last-known values.'), findsOneWidget);
      expect(find.text('Active address'), findsNothing);
      transport.resourceFailure = null;
      await tap(tester, find.byKey(const Key('connection-status')));
      await tap(tester, find.byKey(const Key('resource-refresh')));
      expect(find.text('These are last-known values.'), findsNothing);
      expect(container.read(liveConnectionProvider).connected, isTrue);
      expect(container.read(liveInventoryProvider).fresh, isTrue);
    },
  );
  resourceTest(
    'limited access explains both ACL entries and recheck reloads server permissions',
    (tester) async {
      await boot(tester);
      transport.response = fixtureResponse()
        ..['permissions'] = {'/': <String, int>{}};
      transport.data = [
        {
          'type': 'node',
          'node': 'alpha',
          'id': 'node/alpha',
          'status': 'online',
        },
      ];
      await container
          .read(liveInventoryProvider.notifier)
          .refresh(reconnect: true);
      await tester.pumpAndSettle();
      expect(find.text('Your account’s access is limited.'), findsOneWidget);
      await tap(tester, find.byKey(const Key('connection-status')));
      expect(
        tester
            .widget<Tooltip>(
              find
                  .ancestor(
                    of: find.byKey(const Key('resource-refresh')),
                    matching: find.byType(Tooltip),
                  )
                  .first,
            )
            .message,
        startsWith('Recheck access'),
      );
      final verifications = transport.reads.length;
      transport.response = fixtureResponse();
      transport.data = resourceFixture();
      await tap(tester, find.byKey(const Key('resource-refresh')));
      expect(transport.reads.length, verifications + 1);
      expect(find.text('Your account’s access is limited.'), findsNothing);
      expect(find.text('running'), findsOneWidget);
    },
  );
  resourceTest(
    'background and settings pause reads; visible inactive desktop still refreshes',
    (tester) async {
      await boot(tester);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      expect(container.read(liveInventoryProvider).monitoring, isTrue);
      await tester.pump(const Duration(seconds: 15));
      expect(transport.resourceReads, hasLength(1));
      await tester.pump(const Duration(seconds: 44));
      expect(transport.resourceReads, hasLength(1));
      expect(container.read(liveInventoryProvider).fresh, isTrue);
      await tester.pump(const Duration(seconds: 1));
      expect(transport.resourceReads, hasLength(2));
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
      await tester.pump();
      await tester.pump(const Duration(minutes: 3));
      expect(transport.resourceReads, hasLength(2));
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(transport.resourceReads, hasLength(3));
      await go(tester, '/settings');
      await tester.pump(const Duration(minutes: 2));
      expect(transport.resourceReads, hasLength(3));
      await go(tester, '/home');
      expect(transport.resourceReads, hasLength(4));
    },
  );
  resourceTest(
    'VM/LXC details keep their facts in a grid on a wide page and one per row on a phone',
    (tester) async {
      await boot(tester, size: const Size(1600, 1400));
      await go(tester, '/guests/container-101');
      final type = tester.getTopLeft(find.byKey(const Key('guest-fact-type')));
      final node = tester.getTopLeft(find.byKey(const Key('guest-fact-node')));
      // Side by side: the second fact starts on the same line, to the right of
      // the first, instead of owning a full-width row of its own under it.
      expect(node.dy, type.dy);
      expect(node.dx, greaterThan(type.dx));
      // The identity and its controls lead the fact grid rather than appearing
      // below it.
      final id = container.read(liveInventoryProvider).snapshot!.connectionId;
      final pin = find.byKey(ValueKey('pin/$id/container-101'));
      expect(pin, findsOneWidget);
      expect(tester.getTopLeft(pin).dy, lessThan(type.dy));
      expect(
        tester.getTopLeft(find.text('Explore its node')).dy,
        lessThan(type.dy),
      );
      expectUsageRow(tester);
      expect(tester.takeException(), isNull);

      // A phone at 200% text has no room for columns, so the same facts go
      // back to one per row rather than squeezing a value into a sliver.
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await tester.pumpAndSettle();
      expect(
        tester.getTopLeft(find.byKey(const Key('guest-fact-node'))).dy,
        greaterThan(
          tester.getTopLeft(find.byKey(const Key('guest-fact-type'))).dy,
        ),
      );
      expect(tester.takeException(), isNull);
    },
  );
  resourceTest(
    'expandable inventory stays on the list across responsive widths and large text',
    (tester) async {
      await boot(
        tester,
        policy: const RefreshPolicy(
          interval: Duration(hours: 1),
          freshFor: Duration(hours: 2),
        ),
      );
      await go(tester, '/guests');
      final id = fixtureConnection().id;
      final disclosure = find.byKey(ValueKey('guest-disclosure/$id/vm-100'));
      final expanded = find.byKey(ValueKey('guest-expanded/$id/vm-100'));
      for (final (size, scale) in [
        (const Size(320, 900), 2.0),
        (const Size(390, 844), 1.0),
        (const Size(800, 1100), 1.0),
        (const Size(1600, 1200), 1.0),
      ]) {
        tester.view.physicalSize = size;
        tester.platformDispatcher.textScaleFactorTestValue = scale;
        for (final brightness in Brightness.values) {
          tester.platformDispatcher.platformBrightnessTestValue = brightness;
          await tester.pumpAndSettle();
          expect(expanded, findsNothing);
          final reads = transport.resourceReads.length;
          await tap(tester, disclosure);
          expect(expanded, findsOneWidget);
          expect(find.text('Network received'), findsOneWidget);
          expect(find.text('Network sent'), findsOneWidget);
          expect(find.text('Root disk'), findsWidgets);
          expect(find.text('Uptime'), findsOneWidget);
          expect(
            container
                .read(appRouterProvider)
                .routeInformationProvider
                .value
                .uri
                .path,
            '/guests',
          );
          expect(
            tester.takeException(),
            isNull,
            reason: '$size $scale $brightness',
          );
          await tap(tester, disclosure);
          expect(expanded, findsNothing);
          expect(find.text('Network received'), findsNothing);
          expect(transport.resourceReads, hasLength(reads));
          expect(tester.takeException(), isNull);
        }
      }
    },
  );
  resourceTest(
    'guest details keeps configuration and backups behind compact management tiles',
    (tester) async {
      await boot(tester, size: const Size(1600, 1400));
      await go(tester, '/guests/vm-100');
      await tap(tester, find.byKey(const Key('guest-config-edit')));
      expect(find.text('Read current configuration'), findsOneWidget);
      await tap(tester, find.byTooltip('Close'));
      expect(find.text('Read current configuration'), findsNothing);
      await tap(tester, find.byKey(const Key('guest-backups-open')));
      expect(find.text('Snapshots and rollback'), findsOneWidget);
      await tap(tester, find.byTooltip('Close'));
      expect(find.text('Snapshots and rollback'), findsNothing);
      expect(tester.takeException(), isNull);

      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await tester.pumpAndSettle();
      await tap(tester, find.byKey(const Key('guest-config-edit')));
      expect(find.text('Read current configuration'), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tap(tester, find.byTooltip('Close'));
      await tap(tester, find.byKey(const Key('guest-backups-open')));
      expect(find.text('Snapshots and rollback'), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tap(tester, find.byTooltip('Close'));
    },
  );
  resourceTest(
    'guest details takes both Home styles and stays whole on a phone',
    (tester) async {
      await boot(tester, size: const Size(1600, 1400));
      await go(tester, '/guests/vm-100');
      for (final (style, brightness) in [
        (HomeStyle.rack, Brightness.dark),
        (HomeStyle.bento, Brightness.light),
      ]) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await container.read(appearanceProvider.notifier).setHomeStyle(style);
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('guest-usage-cpu')), findsOneWidget);
        expect(
          find.text(
            style == HomeStyle.rack
                ? 'NETWORK & DISK ACTIVITY'
                : 'Network & disk activity',
          ),
          findsOneWidget,
        );
        expect(find.text('Edit configuration'), findsOneWidget);
        expect(tester.takeException(), isNull);
      }
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      for (final style in HomeStyle.values) {
        await container.read(appearanceProvider.notifier).setHomeStyle(style);
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('guest-usage-cpu')), findsOneWidget);
        expect(find.text('Edit configuration'), findsOneWidget);
        expect(tester.takeException(), isNull);
      }
    },
  );
  resourceTest(
    'partial/missing/offline metrics fit narrow 200 percent layouts in both themes',
    (tester) async {
      await boot(tester, size: const Size(320, 900), scale: 2);
      transport.data = [
        ...resourceFixture(),
        {'type': 'node', 'id': 'node/gamma', 'node': 'gamma'},
        'invalid',
      ];
      await container.read(liveInventoryProvider.notifier).refresh();
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        for (final route in [
          '/home',
          '/nodes',
          '/nodes/beta',
          '/guests',
          '/guests/lxc-103',
          '/guests/vm-999',
        ]) {
          await go(tester, route);
          expect(tester.takeException(), isNull, reason: '$brightness $route');
          if (route == '/guests') {
            // At 200% text the three actions stack in reading order so every
            // full label gets a full-width line.
            final activity = find.byKey(const Key('guest-activity'));
            final reuse = find.byKey(const Key('reuse-guest'));
            final create = find.byKey(const Key('create-guest'));
            expect(
              tester.getTopLeft(reuse).dy,
              greaterThan(tester.getTopLeft(activity).dy),
            );
            expect(
              tester.getTopLeft(create).dy,
              greaterThan(tester.getTopLeft(reuse).dy),
            );
            for (final action in [reuse, create]) {
              expect(
                tester.getSize(action).width,
                tester.getSize(activity).width,
              );
            }
            expect(find.text('Create a VM or LXC'), findsOneWidget);
            expect(find.text('Reuse Template'), findsOneWidget);
            expect(find.widgetWithText(ChoiceChip, 'LXCs'), findsOneWidget);
            expect(tester.takeException(), isNull);
          }
          expect(
            find.text('Some information couldn’t be read.'),
            findsOneWidget,
          );
          expect(find.textContaining('Healthy'), findsNothing);
        }
      }
      await container.read(liveConnectionProvider.notifier).remove();
      await go(tester, '/home');
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      expect(find.text('Some information couldn’t be read.'), findsNothing);
    },
  );
}
