import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../notifications/fixtures.dart';
import '../operations/fixtures.dart';
import 'backup_task_parser_test.dart' show backupEpoch, backupRow, backupStatus;

class ObserverTransport extends InventoryFixtureTransport {
  ObserverTransport() {
    data = resourceFixture().where((r) => r['node'] == 'alpha').toList();
  }
  final pages = <(String, int), List<Map<String, Object?>>>{};
  final statuses = <String, Map<String, Object?>>{};
  final listReads = <(String, String, int)>[];
  final exactReads = <String>[];
  final taskCancellations = <CancelToken>[];
  ConnectionProblem? listFailure, statusFailure;
  Completer<Object?>? pendingList;
  int taskConcurrent = 0, maxTaskConcurrent = 0;
  bool nodeAudit = true;
  @override
  Future<Object?> backupNodePermissions(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => {
    '/nodes/$node': nodeAudit ? {'Sys.Audit': 0} : <String, int>{},
  };
  @override
  Future<Object?> nodeBackupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String source,
    required int start,
    required int limit,
    required DateTime since,
    required DateTime until,
  }) async {
    listReads.add((node, source, start));
    taskCancellations.add(cancellation);
    taskConcurrent++;
    if (taskConcurrent > maxTaskConcurrent) maxTaskConcurrent = taskConcurrent;
    try {
      if (listFailure != null) {
        throw ConnectionFailure(listFailure!, 'Synthetic task list failure');
      }
      if (pendingList != null) return await pendingList!.future;
      return pages[(source, start)] ?? [];
    } finally {
      taskConcurrent--;
    }
  }

  @override
  Future<Object?> backupTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async {
    exactReads.add(taskId);
    if (statusFailure != null) {
      throw ConnectionFailure(statusFailure!, 'Synthetic task status failure');
    }
    return statuses[taskId];
  }
}

void main() {
  late ProviderContainer container;
  late ObserverTransport transport;
  late LiveInventoryController inventory;
  late MemoryNotificationStore store;
  var now = backupEpoch.add(const Duration(minutes: 10));
  final lease = Object();
  Future<void> boot(WidgetTester tester, {bool running = false}) async {
    now = backupEpoch.add(const Duration(minutes: 10));
    transport = ObserverTransport();
    store = MemoryNotificationStore();
    if (running) {
      final row = backupRow(status: 'RUNNING', ended: false, start: now);
      transport.pages[('active', 0)] = [row];
      transport.statuses[row['upid'] as String] = backupStatus(
        row,
        status: 'running',
        exit: null,
      );
    }
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        notificationStoreProvider.overrideWithValue(store),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        inventoryClockProvider.overrideWithValue(() => now),
        notificationClockProvider.overrideWithValue(() => now),
      ],
    );
    container.read(companionProvider);
    container.read(notificationHistoryProvider.notifier).setVisible(true);
    container.read(backupObserverProvider.notifier).setVisible(true);
    inventory = container.read(liveInventoryProvider.notifier);
    await tester.pump();
    inventory.setMonitoring(lease, true);
    await tester.pump();
  }

  Future<void> tick(WidgetTester tester) async {
    now = now.add(const Duration(minutes: 1));
    await inventory.refresh();
    await tester.pump();
  }

  void check(String name, Future<void> Function(WidgetTester) body) =>
      testWidgets(name, (tester) async {
        try {
          await body(tester);
        } finally {
          container.dispose();
          await tester.pump(const Duration(milliseconds: 1));
        }
      });
  check(
    'start exact terminal result duplicate refresh and clear cannot replay external tasks',
    (tester) async {
      await boot(tester, running: true);
      expect(transport.listReads, hasLength(2));
      expect(transport.exactReads, hasLength(1));
      expect(
        store.ledger.events.where((e) => e.code == EventCode.backupStarted),
        hasLength(1),
      );
      final row = backupRow(start: now);
      transport.pages[('active', 0)] = [];
      transport.pages[('archive', 0)] = [row];
      transport.statuses[row['upid'] as String] = backupStatus(row);
      await tick(tester);
      final events = store.ledger.events
          .where(
            (e) =>
                e.code.category == NoticeCategory.backups &&
                e.source.startsWith('backup:'),
          )
          .toList();
      expect(events, hasLength(2));
      expect(events.first.code, EventCode.backupSucceeded);
      expect(
        events.first.occurredAt,
        backupEpoch.add(const Duration(minutes: 10, seconds: 30)),
      );
      expect(events.first.scope.durationSeconds, 30);
      await container
          .read(notificationHistoryProvider.notifier)
          .clearHistory(fixtureConnection().id);
      await tick(tester);
      expect(
        store.ledger.events.where((e) => e.source.startsWith('backup:')),
        isEmpty,
      );
      expect(
        container.read(backupObserverProvider).tasks.single.verified,
        true,
      );
      expect(transport.maxTaskConcurrent, 1);
    },
  );
  check(
    'short jobs missed between checks have a terminal event without invented start',
    (tester) async {
      await boot(tester);
      final row = backupRow(start: now.add(const Duration(seconds: 5)));
      transport.pages[('archive', 0)] = [row];
      transport.statuses[row['upid'] as String] = backupStatus(row);
      await tick(tester);
      final event = store.ledger.events.singleWhere(
        (e) => e.source.startsWith('backup:'),
      );
      expect(event.code, EventCode.backupSucceeded);
      expect(event.gap, true);
      expect(event.decision, AlertDecision.belowSeverity);
    },
  );
  check(
    'disappearing active task is reconciled by exact status and stays unknown when denied',
    (tester) async {
      await boot(tester, running: true);
      transport.pages.clear();
      transport.statusFailure = ConnectionProblem.permission;
      await tick(tester);
      expect(
        container.read(backupObserverProvider).tasks.single.result,
        ObservedBackupResult.unknown,
      );
      expect(
        store.ledger.events.any((e) => e.code == EventCode.backupSucceeded),
        false,
      );
      expect(
        container
            .read(backupObserverProvider)
            .coverage
            .every((c) => !c.complete),
        true,
      );
      transport.statusFailure = null;
      await tick(tester);
      expect(
        store.ledger.events.where((e) => e.code == EventCode.backupStarted),
        hasLength(1),
      );
    },
  );
  check(
    'pagination resumes frozen per-node window within bounded serial budgets',
    (tester) async {
      await boot(tester);
      for (var page = 0; page < 4; page++) {
        final rows = List.generate(
          50,
          (i) => backupRow(
            sequence: page * 50 + i + 1,
            start: backupEpoch.subtract(Duration(minutes: page * 50 + i)),
          ),
        );
        transport.pages[('archive', page * 50)] = rows;
        for (final row in rows) {
          transport.statuses[row['upid'] as String] = backupStatus(row);
        }
      }
      await tick(tester);
      expect(transport.listReads.takeLastForTest(4).map((r) => r.$3), [
        0,
        0,
        50,
        100,
      ]);
      expect(
        container.read(backupObserverProvider).coverage.single.complete,
        false,
      );
      final count = transport.exactReads.length;
      await tick(tester);
      expect(transport.listReads.takeLastForTest(3).map((r) => r.$3), [
        0,
        150,
        200,
      ]);
      expect(transport.exactReads.length - count, lessThanOrEqualTo(8));
      expect(
        container.read(backupObserverProvider).tasks.length,
        lessThanOrEqualTo(128),
      );
      expect(
        container.read(backupObserverProvider).coverage.single.complete,
        false,
      );
    },
  );
  check(
    'hidden paused disconnect and late response never collect or overwrite new ownership',
    (tester) async {
      await boot(tester);
      transport.pendingList = Completer<Object?>();
      now = now.add(const Duration(minutes: 1));
      await inventory.refresh();
      await tester.pump();
      final reads = transport.listReads.length;
      container.read(backupObserverProvider.notifier).setVisible(false);
      await tester.pump();
      expect(transport.taskCancellations.last.isCancelled, true);
      transport.pendingList!.complete([backupRow()]);
      await tester.pump();
      expect(container.read(backupObserverProvider).fresh, true);
      expect(
        store.ledger.events.where((e) => e.source.startsWith('backup:')),
        isEmpty,
      );
      await tick(tester);
      expect(transport.listReads.length, reads);
      await container.read(liveConnectionProvider.notifier).disconnect();
      await tester.pump();
      expect(container.read(backupObserverProvider).fresh, false);
    },
  );
  check(
    'replacing a connection with the same guest ID rejects the old node page',
    (tester) async {
      await boot(tester);
      final connectionStore =
          container.read(connectionStoreProvider) as MemoryConnectionStore;
      final old = connectionStore.saved!;
      transport.pendingList = Completer<Object?>();
      now = now.add(const Duration(minutes: 1));
      await inventory.refresh();
      await tester.pump();
      connectionStore.saved = SavedConnection(
        id: 'server-${List.filled(32, 'd').join()}',
        name: 'Other server',
        primary: old.primary,
        kind: old.kind,
        tokenId: old.tokenId,
        primaryFingerprint: old.primaryFingerprint,
      );
      await container.read(liveConnectionProvider.notifier).restore();
      await tester.pump();
      expect(transport.taskCancellations.last.isCancelled, true);
      final pending = transport.pendingList!;
      transport.pendingList = null;
      pending.complete([backupRow()]);
      await tester.pump();
      expect(
        container.read(backupObserverProvider).connectionId,
        connectionStore.saved!.id,
      );
      expect(container.read(backupObserverProvider).tasks, isEmpty);
      expect(
        store.ledger.events.where(
          (e) =>
              e.connectionId == connectionStore.saved!.id &&
              e.source.startsWith('backup:'),
        ),
        isEmpty,
      );
    },
  );
  check(
    'status budget exposes deferred list outcomes as unknown and verifies them next tick',
    (tester) async {
      await boot(tester);
      final rows = List.generate(
        10,
        (i) => backupRow(sequence: i + 1, start: now),
      );
      transport.pages[('archive', 0)] = rows;
      for (final row in rows) {
        transport.statuses[row['upid'] as String] = backupStatus(row);
      }
      await tick(tester);
      final first = container.read(backupObserverProvider);
      expect(
        first.tasks.where(
          (t) => !t.verified && t.result == ObservedBackupResult.unknown,
        ),
        hasLength(2),
      );
      expect(
        first.tasks.where(
          (t) => t.verified && t.result == ObservedBackupResult.succeeded,
        ),
        hasLength(8),
      );
      await tick(tester);
      expect(
        container.read(backupObserverProvider).tasks.every((t) => t.verified),
        true,
      );
      expect(
        store.ledger.events.any((e) => e.code == EventCode.backupStarted),
        false,
      );
    },
  );
  check(
    'root audit summary cannot certify a node whose effective audit grant is absent',
    (tester) async {
      await boot(tester);
      transport.nodeAudit = false;
      await tick(tester);
      expect(
        container.read(backupObserverProvider).coverage.single.complete,
        false,
      );
      expect(
        container.read(liveConnectionProvider).verification!.permissions['/'],
        contains('Sys.Audit'),
      );
    },
  );
  check('denied archive uses backoff and never labels empty history complete', (
    tester,
  ) async {
    await boot(tester);
    transport.listFailure = ConnectionProblem.permission;
    await tick(tester);
    expect(
      container.read(backupObserverProvider).failure?.problem,
      ConnectionProblem.permission,
    );
    expect(container.read(backupObserverProvider).coverage, isEmpty);
    await tick(tester);
    final reads = transport.listReads.length;
    await tick(tester); // second failure sets two-minute backoff
    expect(transport.listReads.length, reads);
    transport.listFailure = null;
    await tick(tester);
    expect(container.read(backupObserverProvider).fresh, true);
    expect(
      container.read(backupObserverProvider).coverage.single.from,
      container.read(backupObserverProvider).coverage.single.through,
    );
  });
}

extension _Last<T> on List<T> {
  Iterable<T> takeLastForTest(int count) => skip(length - count);
}
