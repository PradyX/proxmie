import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/notifications/application/notification_feed.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../operations/fixtures.dart';

void main() {
  late ProviderContainer container;
  late OperationFixtureTransport transport;
  Future<void> boot(
    WidgetTester tester, {
    bool saved = true,
    bool healthy = false,
    OperationPhase? phase,
  }) async {
    tester.view.physicalSize = const Size(1280, 1000);
    tester.view.devicePixelRatio = 1;
    transport = OperationFixtureTransport();
    if (healthy) {
      transport.data = resourceFixture()
          .where((row) => row['node'] != 'beta')
          .toList();
    }
    final journal = MemoryOperationStore();
    if (phase != null) journal.entries = [fixtureOperation(phase: phase)];
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = saved ? fixtureConnection() : null,
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        operationStoreProvider.overrideWithValue(journal),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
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

  void expectBadge(WidgetTester tester, int count) {
    final button = find.byKey(const Key('notifications-button'));
    expect(
      tester.widget<IconButton>(button).tooltip,
      count == 0
          ? 'Notifications'
          : 'Notifications · $count item needs attention',
    );
    expect(
      tester
          .widget<Badge>(
            find.descendant(of: button, matching: find.byType(Badge)),
          )
          .isLabelVisible,
      count > 0,
    );
    expect(
      container.read(notificationFeedProvider).attention,
      hasLength(count),
    );
  }

  Future<void> tap(WidgetTester tester, Finder target) async {
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    await tester.tap(target);
    await tester.pumpAndSettle();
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

  check(
    'bell replaces toolbar refresh and opens current warnings without another request',
    (tester) async {
      await boot(tester);
      expect(find.byKey(const Key('resource-refresh')), findsNothing);
      final reads = transport.resourceReads.length;
      expect(
        container.read(notificationFeedProvider).attention.single.id,
        'offline-nodes',
      );
      expect(
        tester
            .widget<IconButton>(find.byKey(const Key('notifications-button')))
            .tooltip,
        'Notifications · 1 item needs attention',
      );
      await tap(tester, find.byKey(const Key('notifications-button')));
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        AppRoutes.notifications,
      );
      expect(find.text('1 node is offline.'), findsOneWidget);
      expect(transport.resourceReads, hasLength(reads));
      await tap(tester, find.text('View nodes'));
      expect(find.text('The heart of your lab.'), findsOneWidget);
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'fresh healthy data keeps the bell empty on Home, Settings, Servers and Notifications',
    (tester) async {
      await boot(tester, healthy: true);
      expectBadge(tester, 0);
      for (final route in ['/settings', '/connections']) {
        final reads = transport.resourceReads.length;
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expect(container.read(liveInventoryProvider).monitoring, isFalse);
        expectBadge(tester, 0);
        expect(transport.resourceReads, hasLength(reads));
        await tap(tester, find.byKey(const Key('notifications-button')));
        expectBadge(tester, 0);
        expect(
          find.text('Nothing needs your attention right now.'),
          findsOneWidget,
        );
        expect(transport.resourceReads, hasLength(reads + 1));
      }
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'a genuine offline-node warning stays consistent across paused routes and the inbox',
    (tester) async {
      await boot(tester);
      for (final route in ['/settings', '/connections']) {
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expectBadge(tester, 1);
        expect(
          container.read(notificationFeedProvider).attention.single.id,
          'offline-nodes',
        );
        await tap(tester, find.byKey(const Key('notifications-button')));
        expectBadge(tester, 1);
        expect(find.text('1 node is offline.'), findsOneWidget);
      }
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'paused data expires without fetching and its warning remains until a new read succeeds',
    (tester) async {
      await boot(tester, healthy: true);
      container.read(appRouterProvider).go('/settings');
      await tester.pumpAndSettle();
      final reads = transport.resourceReads.length;
      await tester.pump(const Duration(minutes: 2));
      expectBadge(tester, 0);
      await tester.pump(const Duration(minutes: 1));
      expectBadge(tester, 1);
      expect(
        container.read(notificationFeedProvider).attention.single.id,
        'stale-inventory',
      );
      expect(transport.resourceReads, hasLength(reads));
      final response = Completer<Object?>();
      transport.pendingResources = response;
      await tap(tester, find.byKey(const Key('notifications-button')));
      expect(container.read(liveInventoryProvider).loading, isTrue);
      expectBadge(tester, 1);
      expect(find.text('Your resource data is last-known.'), findsOneWidget);
      response.complete(transport.data);
      await tester.pumpAndSettle();
      expectBadge(tester, 0);
      expect(
        find.text('Nothing needs your attention right now.'),
        findsOneWidget,
      );
      expect(transport.resourceReads, hasLength(reads + 1));
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'refresh lives in the connection popup and resumes Home reads from Settings',
    (tester) async {
      await boot(tester);
      await tap(tester, find.byKey(const Key('connection-status')));
      final refresh = find.byKey(const Key('resource-refresh'));
      expect(
        tester.getTopLeft(refresh).dy,
        greaterThan(tester.getBottomLeft(find.byType(AppBar)).dy),
      );
      expect(find.textContaining('Updated '), findsOneWidget);
      final reads = transport.resourceReads.length;
      await tap(tester, refresh);
      expect(transport.resourceReads, hasLength(reads + 1));
      await tap(tester, find.byKey(const Key('connection-status')));
      container.read(appRouterProvider).go('/settings');
      await tester.pumpAndSettle();
      expect(container.read(liveInventoryProvider).monitoring, isFalse);
      final paused = transport.resourceReads.length;
      await tap(tester, find.byKey(const Key('connection-status')));
      expect(find.text('Open Home and refresh'), findsOneWidget);
      await tap(tester, refresh);
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        '/home',
      );
      expect(transport.resourceReads, hasLength(paused + 1));
      expect(container.read(liveInventoryProvider).monitoring, isTrue);
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'unknown operations link to Activity; page and popup fit a scaled phone in both themes',
    (tester) async {
      await boot(tester, phase: OperationPhase.uncertain);
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        container.read(appRouterProvider).go(AppRoutes.notifications);
        await tester.pumpAndSettle();
        expect(find.text('VM 100 · alpha · Outcome unknown'), findsOneWidget);
        expect(find.textContaining('will not resubmit'), findsOneWidget);
        await tap(tester, find.byKey(const Key('connection-status')));
        await tester.ensureVisible(find.byKey(const Key('resource-refresh')));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await tap(tester, find.byKey(const Key('connection-status')));
        await tap(tester, find.text('View activity'));
        expect(find.text('Following things through.'), findsOneWidget);
      }
      expect(transport.posts, isEmpty);
    },
  );

  check('no saved server uses an honest empty state and setup link', (
    tester,
  ) async {
    await boot(tester, saved: false);
    container.read(appRouterProvider).go(AppRoutes.notifications);
    await tester.pumpAndSettle();
    expect(find.text('Your lab’s updates will appear here.'), findsOneWidget);
    await tap(tester, find.byKey(const Key('connection-status')));
    expect(find.byKey(const Key('resource-refresh')), findsNothing);
    await tap(tester, find.byKey(const Key('connection-status')));
    await tap(tester, find.text('Connect your server'));
    expect(find.byKey(const Key('server-address')), findsOneWidget);
    expect(transport.resourceReads, isEmpty);
  });
}
