import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/storage/application/backup_controller.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';

void main() {
  late ProviderContainer container;
  late StorageFixtureTransport transport;
  late MemoryConnectionStore store;
  late StorageTarget target;
  final owner = Object();
  Future<void> boot(WidgetTester tester) async {
    store = MemoryConnectionStore()..saved = fixtureConnection();
    target = StorageTarget(store.saved!.id, 'alpha', 'local');
    transport = StorageFixtureTransport();
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(store),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
        inventoryRefreshPolicyProvider.overrideWithValue(
          const RefreshPolicy(
            interval: Duration(seconds: 1),
            freshFor: Duration(seconds: 3),
          ),
        ),
      ],
    );
    container.read(companionProvider);
    container.read(liveInventoryProvider);
    await tester.pump();
    container.read(liveInventoryProvider.notifier).setMonitoring(owner, true);
    await tester.pump();
  }

  void check(String name, Future<void> Function(WidgetTester) body) {
    testWidgets(name, (tester) async {
      try {
        await body(tester);
      } finally {
        container.dispose();
        await tester.pump();
      }
    });
  }

  void open() => container.listen(backupProvider(target), (_, _) {});
  BackupState getState() => container.read(backupProvider(target));
  check(
    'backup reads are lazy, mount-specific, manual and do not poll with inventory',
    (tester) async {
      await boot(tester);
      expect(transport.backupReads, isEmpty);
      open();
      await tester.pump();
      expect(transport.backupReads.single, (
        store.saved!.primary.url,
        'alpha',
        'local',
      ));
      expect(getState().snapshot!.files, hasLength(2));
      await tester.pump(const Duration(seconds: 4));
      expect(transport.backupReads, hasLength(1));
      expect(getState().fresh, false);
      await container.read(backupProvider(target).notifier).refresh();
      expect(transport.backupReads, hasLength(2));
      expect(getState().fresh, true);
      expect(store.tokenReads, 1);
    },
  );
  check(
    'pause cancels a pending read, rejects its result and resumes with one new read',
    (tester) async {
      await boot(tester);
      transport.pendingBackups = Completer<Object?>();
      open();
      await tester.pump();
      await container.read(backupProvider(target).notifier).refresh();
      expect(transport.backupReads, hasLength(1));
      container
          .read(liveInventoryProvider.notifier)
          .setMonitoring(owner, false);
      expect(transport.backupCancellations.single.isCancelled, true);
      transport.pendingBackups!.complete(backupFixture());
      await tester.pump();
      expect(getState().snapshot, null);
      transport.pendingBackups = null;
      container.read(liveInventoryProvider.notifier).setMonitoring(owner, true);
      await tester.pump();
      expect(getState().fresh, true);
      expect(transport.backupReads, hasLength(2));
      expect(transport.maxBackupConcurrent, 1);
    },
  );
  check(
    'permission failure keeps stale data, never polls content and explicit retry recovers',
    (tester) async {
      await boot(tester);
      open();
      await tester.pump();
      final snapshot = getState().snapshot;
      transport.backupReadFailure = ConnectionProblem.permission;
      await container.read(backupProvider(target).notifier).refresh();
      expect(getState().snapshot, same(snapshot));
      expect(getState().fresh, false);
      expect(getState().failure!.problem, ConnectionProblem.permission);
      expect(container.read(liveConnectionProvider).connected, true);
      await tester.pump(const Duration(seconds: 5));
      expect(transport.backupReads, hasLength(2));
      transport.backupReadFailure = null;
      await container.read(backupProvider(target).notifier).refresh();
      expect(getState().fresh, true);
    },
  );
  check(
    'authentication failure invalidates connection and does not switch routes or replay backup reads',
    (tester) async {
      await boot(tester);
      open();
      await tester.pump();
      transport.backupReadFailure = ConnectionProblem.authentication;
      await container.read(backupProvider(target).notifier).refresh();
      expect(getState().fresh, false);
      expect(container.read(liveConnectionProvider).connected, false);
      await tester.pump(const Duration(seconds: 20));
      expect(transport.backupReads, hasLength(2));
      expect(
        transport.backupReads.every((r) => r.$1 == store.saved!.primary.url),
        true,
      );
    },
  );
  check(
    'removing the saved server clears backup state and rejects late responses',
    (tester) async {
      await boot(tester);
      transport.pendingBackups = Completer<Object?>();
      open();
      await tester.pump();
      await container.read(liveConnectionProvider.notifier).remove();
      expect(transport.backupCancellations.single.isCancelled, true);
      transport.pendingBackups!.complete(backupFixture());
      await tester.pump();
      expect(getState().snapshot, null);
      expect(getState().canRead, false);
      expect(transport.backupReads, hasLength(1));
    },
  );
  check(
    'invalid, other-owner, offline-node and non-backup targets never read content',
    (tester) async {
      await boot(tester);
      for (final blocked in [
        StorageTarget('other', 'alpha', 'local'),
        StorageTarget(target.connectionId, 'beta', 'local'),
        StorageTarget(target.connectionId, 'alpha', 'missing'),
        StorageTarget(target.connectionId, 'alpha', '../bad'),
      ]) {
        container.listen(backupProvider(blocked), (_, _) {});
      }
      await tester.pump();
      expect(transport.backupReads, isEmpty);
    },
  );
  check(
    'disposing an opened mount cancels its read without retaining a snapshot',
    (tester) async {
      await boot(tester);
      transport.pendingBackups = Completer<Object?>();
      final subscription = container.listen(backupProvider(target), (_, _) {});
      await tester.pump();
      subscription.close();
      await tester.pump(const Duration(milliseconds: 1));
      expect(transport.backupCancellations.single.isCancelled, true);
      transport.pendingBackups!.complete(backupFixture());
      await tester.pump();
      expect(container.exists(backupProvider(target)), false);
    },
  );
  check(
    'a verified route change rejects the old response and reads only the new origin',
    (tester) async {
      await boot(tester);
      final pending = Completer<Object?>();
      transport.pendingBackups = pending;
      open();
      await tester.pump();
      transport.primaryFailure = ConnectionProblem.unreachable;
      await container.read(liveConnectionProvider.notifier).reconnect();
      expect(transport.backupCancellations.first.isCancelled, true);
      transport.pendingBackups = null;
      transport.backupData = <Object>[];
      pending.complete(backupFixture());
      await tester.pump();
      expect(getState().fresh, true);
      expect(getState().snapshot!.sourceUrl, store.saved!.localBackup!.url);
      expect(getState().snapshot!.files, isEmpty);
      expect(transport.backupReads, hasLength(2));
      expect(transport.backupReads.last.$1, store.saved!.localBackup!.url);
      expect(transport.maxBackupConcurrent, 1);
    },
  );
  check(
    'last-known backups expire during a pending manual read and malformed results preserve the stale snapshot',
    (tester) async {
      await boot(tester);
      open();
      await tester.pump();
      final snapshot = getState().snapshot;
      transport.pendingBackups = Completer<Object?>();
      final refresh = container.read(backupProvider(target).notifier).refresh();
      await tester.pump(const Duration(seconds: 4));
      expect(getState().fresh, false);
      expect(getState().loading, true);
      transport.pendingBackups!.complete(<String, Object?>{});
      await refresh;
      expect(getState().snapshot, same(snapshot));
      expect(getState().fresh, false);
      expect(getState().failure!.problem, ConnectionProblem.response);
    },
  );
  check(
    'recent activity uses its own read-only endpoint and manual refresh even when file access is denied',
    (tester) async {
      await boot(tester);
      transport.backupReadFailure = ConnectionProblem.permission;
      open();
      final provider = backupActivityProvider(target);
      final subscription = container.listen(provider, (_, _) {});
      await tester.pump();
      expect(container.read(provider).fresh, true);
      expect(container.read(provider).snapshot!.activities, hasLength(2));
      expect(getState().failure!.problem, ConnectionProblem.permission);
      await tester.pump(const Duration(seconds: 4));
      expect(transport.activityReads, 1);
      expect(container.read(provider).fresh, false);
      transport.activityFailure = ConnectionProblem.permission;
      await container.read(provider.notifier).refresh();
      expect(container.read(provider).snapshot!.activities, hasLength(2));
      expect(
        container.read(provider).failure!.problem,
        ConnectionProblem.permission,
      );
      subscription.close();
      await tester.pump(const Duration(milliseconds: 1));
    },
  );
}
