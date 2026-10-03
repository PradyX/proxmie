import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';

void main() {
  late ProviderContainer container;
  late OperationFixtureTransport transport;
  Future<void> boot(
    WidgetTester tester, {
    bool demo = false,
    Size size = const Size(1280, 1100),
    double scale = 1,
  }) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = size;
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
    transport = OperationFixtureTransport();
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = demo ? null : fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
      ],
    );
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const ProxmieApp(),
      ),
    );
    await tester.pumpAndSettle();
    if (demo) container.read(companionProvider.notifier).openSample();
    container.read(appRouterProvider).go('/guests/vm-100');
    await tester.pumpAndSettle();
  }

  Future<void> tap(WidgetTester tester, Finder finder) async {
    await tester.ensureVisible(finder);
    await tester.tap(finder);
    await tester.pumpAndSettle();
  }

  void check(String name, Future<void> Function(WidgetTester) body) =>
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
  check(
    'exact-target shutdown confirmation can cancel; confirmed request appears in activity before completion',
    (tester) async {
      await boot(tester);
      await tap(tester, find.byKey(const Key('guest-shutdown')));
      expect(find.text('Graceful shutdown Atlas?'), findsOneWidget);
      expect(find.text('Test server · Virtual machine 100'), findsOneWidget);
      expect(find.text('Node · alpha'), findsOneWidget);
      await tap(tester, find.text('Cancel'));
      expect(transport.posts, isEmpty);
      await tap(tester, find.byKey(const Key('guest-shutdown')));
      await tap(tester, find.byKey(const Key('confirm-guest-action')));
      expect(transport.posts, hasLength(1));
      expect(find.text('Server task completed'), findsNothing);
      container.read(appRouterProvider).go('/guests/activity');
      await tester.pumpAndSettle();
      expect(find.text('Following things through.'), findsOneWidget);
      expect(find.text('Graceful shutdown · Atlas'), findsOneWidget);
      transport.taskPhase = OperationPhase.succeeded;
      final entry = container.read(operationsProvider).entries.single;
      await container.read(operationsProvider.notifier).check(entry.id);
      await tester.pumpAndSettle();
      expect(find.text('Server task completed'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );
  check(
    'card power icons share exact-target confirmation, cancellation and tracked submission',
    (tester) async {
      await boot(tester);
      container.read(appRouterProvider).go('/guests');
      await tester.pumpAndSettle();
      final id = fixtureConnection().id;
      final stop = find.byKey(ValueKey('guest-card-shutdown/$id/vm-100'));
      final start = find.byKey(ValueKey('guest-card-start/$id/vm-100'));
      expect(tester.widget<IconButton>(start).onPressed, isNull);
      expect(
        find.widgetWithText(OutlinedButton, 'VM details'),
        findsNWidgets(2),
      );
      expect(transport.posts, isEmpty);
      await tap(tester, stop);
      expect(find.text('Graceful shutdown Atlas?'), findsOneWidget);
      expect(find.text('Test server · Virtual machine 100'), findsOneWidget);
      expect(find.text('Node · alpha'), findsOneWidget);
      expect(transport.posts, isEmpty);
      await tap(tester, find.text('Cancel'));
      expect(transport.posts, isEmpty);
      await tap(tester, stop);
      await tap(tester, find.byKey(const Key('confirm-guest-action')));
      expect(transport.posts, hasLength(1));
      expect(transport.posts.single.$2.id, 100);
      expect(transport.posts.single.$3, GuestAction.shutdown);
      expect(tester.widget<IconButton>(stop).onPressed, isNull);
      expect(find.text('Server task completed'), findsNothing);
      container.read(appRouterProvider).go('/guests/activity');
      await tester.pumpAndSettle();
      expect(find.text('Graceful shutdown · Atlas'), findsOneWidget);
      expect(transport.posts, hasLength(1));
    },
  );
  check(
    'card start confirms the LXC; other-target grants and rejected preflight cannot submit',
    (tester) async {
      await boot(tester);
      container.read(appRouterProvider).go('/guests');
      await tester.pumpAndSettle();
      final id = fixtureConnection().id;
      final start = find.byKey(ValueKey('guest-card-start/$id/container-101'));
      await tap(tester, start);
      expect(find.text('Start Garden?'), findsOneWidget);
      expect(find.text('Test server · LXC container 101'), findsOneWidget);
      await tap(tester, find.text('Cancel'));
      final permissions = transport.response!['permissions'] as Map;
      permissions.remove('/vms/101');
      await container.read(liveConnectionProvider.notifier).reconnect();
      await tester.pumpAndSettle();
      expect(tester.widget<IconButton>(start).onPressed, isNull);
      expect(
        tester.widget<IconButton>(start).tooltip,
        contains('VM.PowerMgmt'),
      );
      transport.power = false;
      await tap(tester, find.byKey(ValueKey('guest-card-shutdown/$id/vm-100')));
      expect(find.byType(AlertDialog), findsNothing);
      expect(find.textContaining('This token cannot change'), findsOneWidget);
      expect(transport.posts, isEmpty);
    },
  );
  check(
    'card header and icon confirmation fit narrow 200 percent text in both themes',
    (tester) async {
      await boot(tester, size: const Size(320, 900), scale: 2);
      final rows = (transport.data as List).cast<Map>();
      rows[2]['name'] = 'heimdall-dashboard-with-a-long-name';
      await container.read(liveInventoryProvider.notifier).refresh();
      container.read(appRouterProvider).go('/guests');
      final stop = find.byKey(
        ValueKey('guest-card-shutdown/${fixtureConnection().id}/vm-100'),
      );
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await tester.pumpAndSettle();
        await tap(tester, stop);
        expect(
          find.text('Graceful shutdown heimdall-dashboard-with-a-long-name?'),
          findsOneWidget,
        );
        expect(tester.takeException(), isNull);
        await tap(tester, find.text('Cancel'));
        expect(tester.takeException(), isNull);
      }
      expect(transport.posts, isEmpty);
    },
  );
  check(
    'phone at 200 percent text handles actions and confirmation without overflow',
    (tester) async {
      await boot(tester, size: const Size(320, 900), scale: 2);
      await tap(tester, find.byKey(const Key('guest-shutdown')));
      expect(tester.takeException(), isNull);
      await tap(tester, find.text('Cancel'));
      expect(tester.takeException(), isNull);
    },
  );
  check(
    'read-only token leaves actions disabled and offers permission recheck',
    (tester) async {
      await boot(tester);
      transport.response = fixtureResponse();
      await container.read(liveConnectionProvider.notifier).reconnect();
      await tester.pumpAndSettle();
      expect(
        tester
            .widget<OutlinedButton>(find.byKey(const Key('guest-shutdown')))
            .onPressed,
        isNull,
      );
      expect(find.text('Recheck permissions'), findsOneWidget);
      expect(transport.posts, isEmpty);
    },
  );
  check(
    'demo operations simulate task states without transport writes or persistent entries',
    (tester) async {
      await boot(tester, demo: true);
      await tap(tester, find.byKey(const Key('guest-shutdown')));
      await tap(tester, find.byKey(const Key('confirm-guest-action')));
      expect(
        find.text('Demo · Accepted · awaiting task result'),
        findsOneWidget,
      );
      await tap(tester, find.text('Check demo task'));
      expect(find.text('Demo · Server task completed'), findsOneWidget);
      expect(transport.posts, isEmpty);
      expect(transport.preflights, isEmpty);
      expect(container.exists(operationsProvider), false);
    },
  );
}
