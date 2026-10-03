import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import '../notifications/fixtures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'fixtures.dart';
import '../connections/helpers.dart';

void main() {
  late ProviderContainer container;
  late StorageFixtureTransport transport;
  Future<void> boot(
    WidgetTester tester, {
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
    transport = StorageFixtureTransport();
    container = ProviderContainer(
      overrides: [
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

  Future<void> go(WidgetTester tester, String path) async {
    container.read(appRouterProvider).go(path);
    await tester.pumpAndSettle();
  }

  void check(String name, Future<void> Function(WidgetTester) body) {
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

  check(
    'Home links to storage; backup content loads only on the selected mount with search/manual refresh',
    (tester) async {
      await boot(tester);
      await tester.ensureVisible(find.text('Storage and backups'));
      await tester.tap(find.text('Storage and backups'));
      await tester.pumpAndSettle();
      expect(find.text('Room for your lab.'), findsOneWidget);
      expect(find.text('Used 32.0 GiB / 100.0 GiB'), findsOneWidget);
      expect(transport.resourceReads, hasLength(1));
      expect(transport.backupReads, isEmpty);
      await tester.ensureVisible(find.text('View backups'));
      await tester.tap(find.text('View backups'));
      await tester.pumpAndSettle();
      expect(find.text('2 visible backup files'), findsOneWidget);
      expect(find.text('Protected'), findsOneWidget);
      expect(transport.backupReads, hasLength(1));
      expect(find.text('Recent backup activity'), findsOneWidget);
      expect(find.text('Reported OK'), findsOneWidget);
      expect(find.text('Reported error'), findsOneWidget);
      expect(transport.activityReads, 1);
      await tester.enterText(find.byKey(const Key('backup-search')), '101');
      await tester.pumpAndSettle();
      expect(find.text('backup/synthetic-101.tar.zst'), findsOneWidget);
      expect(find.text('backup/synthetic-100.vma.zst'), findsNothing);
      await tester.pump(const Duration(minutes: 1));
      await tester.pumpAndSettle();
      expect(transport.backupReads, hasLength(1));
      await tester.ensureVisible(find.byKey(const Key('backup-refresh')));
      await tester.tap(find.byKey(const Key('backup-refresh')));
      await tester.pumpAndSettle();
      expect(transport.backupReads, hasLength(2));
      expect(transport.activityReads, 1);
      expect(tester.takeException(), null);
    },
  );
  check(
    'denied backup reads show guidance; hidden app preserves stale files and resumes once',
    (tester) async {
      await boot(tester);
      await go(tester, '/home/storage/alpha/local');
      transport.backupReadFailure = ConnectionProblem.permission;
      await tester.ensureVisible(find.byKey(const Key('backup-refresh')));
      await tester.tap(find.byKey(const Key('backup-refresh')));
      await tester.pumpAndSettle();
      expect(find.text('Let’s check backup access.'), findsOneWidget);
      expect(find.text('Backup data is not current.'), findsOneWidget);
      transport.backupReadFailure = null;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
      await tester.pump();
      final reads = transport.backupReads.length;
      await tester.pump(const Duration(minutes: 2));
      expect(transport.backupReads.length, reads);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(transport.backupReads.length, reads + 1);
      await go(tester, '/settings');
      expect(transport.backupCancellations.last.isCancelled, true);
    },
  );
  check(
    'small 200% storage/backup layouts use real screen paths in both themes',
    (tester) async {
      await boot(tester, size: const Size(320, 900), scale: 2);
      for (final brightness in [Brightness.light, Brightness.dark]) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await go(tester, '/home/storage');
        expect(tester.takeException(), null);
        await go(tester, '/home/storage/alpha/local');
        await tester.ensureVisible(find.byKey(const Key('backup-search')));
        await tester.pumpAndSettle();
        expect(tester.takeException(), null);
        expect(find.text('2 visible backup files'), findsOneWidget);
      }
      expect(transport.backupReads, isNotEmpty);
      expect(transport.resourceReads, isNotEmpty);
    },
  );
}
