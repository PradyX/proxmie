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
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/storage/application/restore_controller.dart';
import 'package:proxmie/features/storage/domain/restore.dart';
import 'fixtures.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';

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
        restoreStoreProvider.overrideWithValue(MemoryRestoreStore()),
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
    'detail back buttons pop the pushed stack, including storage opened from a node',
    (tester) async {
      await boot(tester);
      await go(tester, '/guests');
      await go(tester, '/home/storage');
      await tester.ensureVisible(find.text('View backups'));
      await tester.tap(find.text('View backups'));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('storage-smart')), findsOneWidget);
      await tester.tap(find.text('Back'));
      await tester.pumpAndSettle();
      expect(find.text('Room for your lab.'), findsOneWidget);
      expect(find.text('Create a VM or LXC'), findsNothing);

      await tester.ensureVisible(find.text('View backups'));
      await tester.tap(find.text('View backups'));
      await tester.pumpAndSettle();
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(find.text('Room for your lab.'), findsOneWidget);

      await go(tester, '/nodes/alpha');
      await tester.tap(find.text('local'));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('storage-smart')), findsOneWidget);
      await tester.tap(find.text('Back'));
      await tester.pumpAndSettle();
      expect(find.text('3 visible VMs & LXCs on this node'), findsOneWidget);
      expect(find.text('Create a VM or LXC'), findsNothing);
      expect(tester.takeException(), null);
    },
  );
  check(
    'one archive is reviewed before it is restored, and the outcome stays on the row',
    (tester) async {
      await boot(tester);
      // This node has no storage that can hold guest disks until one is added.
      transport.data = [
        ...resourceFixture(),
        {
          'id': 'storage/alpha/tank',
          'type': 'storage',
          'node': 'alpha',
          'storage': 'tank',
          'status': 'available',
          'content': 'images,rootdir',
          'plugintype': 'lvmthin',
          'shared': 0,
          'disk': 10 * 1073741824,
          'maxdisk': 200 * 1073741824,
        },
      ];
      await container.read(liveInventoryProvider.notifier).refresh();
      await tester.pumpAndSettle();
      await go(tester, '/home/storage/alpha/local');
      final restore = find.byKey(
        const Key('backup-restore/local:backup/synthetic-101.tar.zst'),
      );
      await tester.ensureVisible(restore);
      await tester.tap(restore);
      await tester.pumpAndSettle();
      expect(
        find.text('Restore backup/synthetic-101.tar.zst?'),
        findsOneWidget,
      );
      // The archive itself says this is a container restore.
      expect(
        find.text(
          'This archive holds a container, so the server creates an LXC.',
        ),
        findsOneWidget,
      );
      // Its original ID is already visible in the cluster, so the dialog says
      // so rather than quietly replacing a running guest.
      expect(
        find.textContaining('is already used by LXC 101 Garden'),
        findsOneWidget,
      );
      await tester.enterText(find.byKey(const Key('restore-vmid')), '950');
      await tester.pumpAndSettle();
      expect(find.textContaining('is already used'), findsNothing);
      await tester.tap(find.byKey(const Key('restore-send')));
      await tester.pumpAndSettle();
      // A review sends nothing to the server yet.
      expect(transport.createCalls, 0);
      expect(find.text('Exactly this will be sent'), findsOneWidget);
      expect(find.textContaining('created as ID 950 on alpha'), findsOneWidget);
      transport.createValue = restoreUpid(
        kind: RestoreKind.container,
        vmid: 950,
      );
      transport.taskStatusValue = {
        'upid': restoreUpid(kind: RestoreKind.container, vmid: 950),
        'node': 'alpha',
        'type': 'vzrestore',
        'status': 'stopped',
        'exitstatus': 'OK',
      };
      await tester.tap(find.byKey(const Key('restore-send')));
      await tester.pumpAndSettle();
      expect(transport.createCalls, 1);
      expect(transport.lastCreateBody, {
        'vmid': 950,
        'ostemplate': 'local:backup/synthetic-101.tar.zst',
        'restore': 1,
        'storage': 'tank',
      });
      expect(find.text('Restoring on the server…'), findsOneWidget);
      await tester.pump(const Duration(seconds: 6));
      await tester.pumpAndSettle();
      expect(find.text('Restore task finished'), findsOneWidget);
      expect(transport.createCalls, 1);
      expect(tester.takeException(), null);
    },
  );
  check(
    'a drive opens SMART and choosing a disk reads it, with no manual entry',
    (tester) async {
      await boot(tester);
      await go(tester, '/home/storage/alpha/local');
      await tester.ensureVisible(find.byKey(const Key('storage-smart')));
      await tester.tap(find.byKey(const Key('storage-smart')));
      await tester.pumpAndSettle();
      expect(find.text('The disks behind local.'), findsOneWidget);
      expect(transport.diskReads, ['alpha']);
      // Opening the screen is not a SMART read: nothing touches a drive yet.
      expect(transport.smartReads, isEmpty);
      // The disk is chosen from the node's own list; there is no device field
      // to type into and no separate read button to press.
      expect(find.byKey(const Key('disk-device')), findsNothing);
      expect(find.byKey(const Key('disk-smart-read')), findsNothing);
      await tester.tap(find.byKey(const Key('disk-option//dev/sda')));
      await tester.pumpAndSettle();
      expect(transport.smartReads, ['alpha:/dev/sda']);
      expect(find.text('SMART for /dev/sda'), findsOneWidget);
      expect(find.text('Health reported as passed'), findsOneWidget);
      // The attributes are a table: one column per number, each value once.
      for (final column in ['ID', 'Attribute', 'Value', 'Worst', 'Threshold']) {
        expect(find.text(column), findsOneWidget);
      }
      expect(find.text('Raw'), findsOneWidget);
      expect(find.text('Reallocated_Sector_Ct'), findsOneWidget);
      expect(find.text('100'), findsNWidgets(2)); // value and worst
      expect(find.text('10'), findsOneWidget); // threshold
      expect(find.text('0'), findsOneWidget); // raw
      expect(find.textContaining('value 100 · worst 100'), findsNothing);
      expect(tester.takeException(), null);
    },
  );
  check('each disk chip reads just that disk', (tester) async {
    await boot(tester);
    transport.disksValue = const <Object>[
      {'devpath': '/dev/sda', 'model': 'Synthetic SSD', 'used': 'LVM'},
      {'devpath': '/dev/sdb', 'model': 'Synthetic HDD', 'used': 'ext4'},
    ];
    await go(tester, '/home/storage/alpha/local/smart');
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('disk-option//dev/sda')));
    await tester.pumpAndSettle();
    expect(transport.smartReads, ['alpha:/dev/sda']);
    expect(find.text('Reallocated_Sector_Ct'), findsOneWidget);
    transport.smartValue = const <String, Object>{
      'health': 'FAILED',
      'type': 'ata',
      'attributes': [
        {
          'id': 197,
          'name': 'Current_Pending_Sector',
          'value': 90,
          'worst': 90,
          'threshold': 0,
          'raw': '3',
        },
      ],
    };
    await tester.tap(find.byKey(const Key('disk-option//dev/sdb')));
    await tester.pumpAndSettle();
    expect(transport.smartReads, ['alpha:/dev/sda', 'alpha:/dev/sdb']);
    expect(find.text('SMART for /dev/sdb'), findsOneWidget);
    expect(find.text('Health reported as failed'), findsOneWidget);
    expect(find.text('Current_Pending_Sector'), findsOneWidget);
    expect(find.text('Reallocated_Sector_Ct'), findsNothing);
    expect(tester.takeException(), null);
  });
  check(
    'a denied disk read is reported as denied, never as a node without disks',
    (tester) async {
      await boot(tester);
      transport.diskReadFailure = const ConnectionFailure(
        ConnectionProblem.permission,
        'Synthetic disk denial.',
      );
      await go(tester, '/home/storage/alpha/local/smart');
      await tester.pumpAndSettle();
      expect(transport.diskReads, ['alpha']);
      expect(find.text('Synthetic disk denial.'), findsOneWidget);
      expect(find.textContaining('no physical disks'), findsNothing);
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
