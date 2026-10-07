import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/application/restore_controller.dart';
import 'package:proxmie/features/storage/data/restore_store.dart';
import 'package:proxmie/features/storage/domain/restore.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';

void main() {
  late ProviderContainer container;
  late StorageFixtureTransport transport;
  late MemoryRestoreStore store;
  late MemoryConnectionStore connections;
  final lease = Object();
  Future<void> boot(WidgetTester tester) async {
    connections = MemoryConnectionStore()..saved = fixtureConnection();
    transport = StorageFixtureTransport();
    store = MemoryRestoreStore();
    transport.events = store.events;
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(connections),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        restoreStoreProvider.overrideWithValue(store),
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
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    container.read(restoreProvider.notifier).setVisible(lease, true);
    await tester.pump();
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

  RestoreController controller() => container.read(restoreProvider.notifier);
  RestoreState getState() => container.read(restoreProvider);
  List<RestoreRecord> getRecords() => container.read(restoreProvider).records;

  Future<PreparedRestore> prepareVm({
    int vmid = 900,
    bool overwrite = false,
    bool start = false,
  }) => controller().prepare(
    kind: RestoreKind.vm,
    node: 'alpha',
    volume: 'local:backup/synthetic-100.vma.zst',
    archiveName: 'synthetic-100.vma.zst',
    vmid: vmid,
    storage: 'local',
    overwrite: overwrite,
    start: start,
    archiveGuestId: 100,
  );

  check(
    'a VM restore is reviewed, reserved before the POST and tracked to its result',
    (tester) async {
      await boot(tester);
      expect(getState().ready, true);
      final ticket = await prepareVm(start: true);
      expect(getRecords(), isEmpty);
      expect(transport.createCalls, 0);
      expect(ticket.body, {
        'vmid': 900,
        'archive': 'local:backup/synthetic-100.vma.zst',
        'storage': 'local',
        'start': 1,
      });
      expect(
        ticket.review,
        contains('The restored VM is created as ID 900 on alpha.'),
      );
      transport.createValue = restoreUpid(kind: RestoreKind.vm, vmid: 900);
      transport.taskStatusValue = {
        'upid': restoreUpid(kind: RestoreKind.vm, vmid: 900),
        'node': 'alpha',
        'type': 'qmrestore',
        'status': 'stopped',
        'exitstatus': 'OK',
      };
      await controller().submit(ticket);
      expect(transport.createCalls, 1);
      expect(transport.lastCreateBody, ticket.body);
      // The durable reservation is written before the request leaves, and it
      // is written as uncertain: until the answer arrives the app cannot know
      // whether a restore is on the server.
      expect(store.events, ['save:uncertain', 'post', 'save:accepted']);
      var record = getRecords().single;
      expect(record.phase, OperationPhase.accepted);
      expect(record.taskId, restoreUpid(kind: RestoreKind.vm, vmid: 900));
      await tester.pump(const Duration(seconds: 6));
      await tester.pump();
      record = getRecords().single;
      expect(record.phase, OperationPhase.succeeded);
      expect(transport.createCalls, 1);
      expect(store.records.single.phase, OperationPhase.succeeded);
    },
  );

  check(
    'an LXC restore posts the container form and refuses a taken ID unless replacing',
    (tester) async {
      await boot(tester);
      // ID 100 is a running VM in this cluster's inventory.
      await expectLater(
        prepareVm(vmid: 100),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.message,
            'message',
            contains('already used'),
          ),
        ),
      );
      expect(getRecords(), isEmpty);
      final ticket = await prepareVm(vmid: 100, overwrite: true);
      expect(ticket.body['force'], 1);
      final container = await controller().prepare(
        kind: RestoreKind.container,
        node: 'alpha',
        volume: 'local:backup/synthetic-101.tar.zst',
        archiveName: 'synthetic-101.tar.zst',
        vmid: 901,
        storage: 'local',
        overwrite: false,
        start: false,
        archiveGuestId: 101,
      );
      expect(container.body, {
        'vmid': 901,
        'ostemplate': 'local:backup/synthetic-101.tar.zst',
        'restore': 1,
        'storage': 'local',
      });
      expect(container.kind.guestKind, GuestKind.container);
      expect(transport.createCalls, 0);
    },
  );

  check(
    'a lost answer becomes one unconfirmed record, and the restore is never resent',
    (tester) async {
      await boot(tester);
      final ticket = await prepareVm();
      transport.createFailure = const ConnectionFailure(
        ConnectionProblem.unreachable,
        'Synthetic lost answer.',
      );
      await controller().submit(ticket);
      final record = getRecords().single;
      expect(record.phase, OperationPhase.uncertain);
      expect(record.message, contains('will not resend it'));
      expect(transport.createCalls, 1);
      // The lost answer also invalidated the route it was sent on, so that
      // alone already refuses another review.
      await expectLater(
        prepareVm(vmid: 901),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.createCalls, 1);
      // The unconfirmed attempt is durable: a reopened app still knows it may
      // have left a restore running on the server.
      expect(store.records.single.phase, OperationPhase.uncertain);
      // Once the route is verified again, the record is what refuses anything
      // touching the same ID: no review, no POST, nothing to send.
      await container.read(liveConnectionProvider.notifier).reconnect();
      await tester.pump();
      await expectLater(
        prepareVm(vmid: 900),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.message,
            'message',
            contains('Finish or resolve'),
          ),
        ),
      );
      expect(transport.createCalls, 1);
      expect(getRecords(), hasLength(1));
      // The user's own check in Proxmox is the only way to close it.
      await controller().resolve(record.id);
      expect(getRecords().single.phase, OperationPhase.resolved);
    },
  );

  check('a rejection is recorded as not submitted, with no task to track', (
    tester,
  ) async {
    await boot(tester);
    final ticket = await prepareVm();
    transport.createFailure = const ConnectionFailure(
      ConnectionProblem.permission,
      'Synthetic denial.',
    );
    await controller().submit(ticket);
    final record = getRecords().single;
    expect(record.phase, OperationPhase.rejected);
    expect(record.taskId, null);
    expect(record.message, contains('never changes ACLs'));
    expect(transport.createCalls, 1);
  });

  check('the restore journal round-trips, and refuses a rewritten task', (
    tester,
  ) async {
    await boot(tester);
    final ticket = await prepareVm();
    transport.createValue = restoreUpid(kind: RestoreKind.vm, vmid: 900);
    transport.taskStatusValue = {
      'upid': restoreUpid(kind: RestoreKind.vm, vmid: 900),
      'node': 'alpha',
      'type': 'qmrestore',
      'status': 'running',
      'exitstatus': null,
    };
    await controller().submit(ticket);
    final saved = SecureRestoreStore.decode(
      SecureRestoreStore.encode(store.records),
    );
    expect(saved.single.taskId, store.records.single.taskId);
    expect(saved.single.phase, OperationPhase.accepted);
    // A UPID that does not belong to this node, kind or ID is not a record
    // this app will act on.
    final tampered = SecureRestoreStore.encode(
      store.records,
    ).replaceFirst('qmrestore', 'vzrestore');
    expect(
      () => SecureRestoreStore.decode(tampered),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(
      () => SecureRestoreStore.decode('{"schemaVersion": 2, "restores": []}'),
      throwsA(isA<ConnectionFailure>()),
    );
  });
}
