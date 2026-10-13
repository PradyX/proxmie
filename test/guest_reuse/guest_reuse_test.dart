import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import 'package:proxmie/features/guest_reuse/data/guest_reuse_store.dart';
import 'package:proxmie/features/guest_reuse/domain/guest_clone.dart';
import 'package:proxmie/features/guest_reuse/domain/cloud_init_preset.dart';
import 'package:proxmie/features/guest_reuse/presentation/clone_guest_page.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import '../connections/helpers.dart';
import '../guest_management/fixtures.dart';
import '../operations/fixtures.dart';
import '../provisioning/fixtures.dart';
import '../scripts/fixtures.dart';
import '../scripts/installation_fixtures.dart';
import 'fixtures.dart';

void main() {
  late ProviderContainer container;
  late MemoryReuseStore store;
  late ReuseFixtureTransport transport;
  GuestReuseController controller() =>
      container.read(guestReuseProvider.notifier);
  CloneRecord record() => container.read(guestReuseProvider).data.records.first;
  Future<void> boot(WidgetTester tester) async {
    store = MemoryReuseStore();
    transport = ReuseFixtureTransport(store);
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        companionPrefProvider.overrideWithValue(CatalogPrefStore()),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        provisioningStoreProvider.overrideWithValue(MemoryProvisioningStore()),
        installationStoreProvider.overrideWithValue(MemoryInstallationStore()),
        guestChangeStoreProvider.overrideWithValue(MemoryChanges()),
        guestReuseStoreProvider.overrideWithValue(store),
      ],
    );
    container.read(companionProvider);
    container.read(operationsProvider);
    container.read(provisioningProvider);
    container.read(guestManagementProvider);
    container.read(guestReuseProvider);
    await tester.pump();
    await tester.pump();
    container.read(guestManagementProvider.notifier).setVisible(true);
    controller().setVisible(true);
    container
        .read(liveInventoryProvider.notifier)
        .setMonitoring(Object(), true);
    await tester.pump();
    await container.read(liveInventoryProvider.notifier).refresh();
    await tester.pump();
  }

  void check(String title, Future<void> Function(WidgetTester) body) =>
      testWidgets(title, (tester) async {
        await boot(tester);
        try {
          await body(tester);
        } finally {
          await tester.pumpWidget(const SizedBox());
          container.dispose();
          await tester.pump();
        }
      });
  check(
    'clone acceptance tracks SOURCE UPID and verifies NEW guest with one configuration write',
    (tester) async {
      final ticket = await controller().prepare(fixtureClone());
      expect(transport.cloneBodies, isEmpty);
      await controller().submit(ticket);
      expect(record().phase, OperationPhase.accepted);
      expect(store.events.take(2), ['save:cloning:uncertain', 'clone']);
      await controller().check(record().id);
      expect(record().phase, OperationPhase.running);
      await controller().restore();
      expect(record().taskId, contains(':qmclone:100:'));
      transport.clonePhase = OperationPhase.succeeded;
      await controller().check(record().id);
      expect(record().phase, OperationPhase.succeeded);
      expect(transport.cloneBodies, hasLength(1));
      expect(transport.configBodies.single['onboot'], 0);
      expect(transport.config, containsPair('onboot', 1));
      expect(transport.destination!['onboot'], 0);
      expect(transport.destination!['scsi0'], contains('vm-900-'));
      await controller().restore();
      await controller().check(record().id);
      expect(transport.configBodies, hasLength(1));
    },
  );
  check(
    'linked template copy applies public-key preset and removes inherited cloud-init password/DNS',
    (tester) async {
      transport.template();
      await controller().savePreset(fixturePreset());
      await controller().restore();
      expect(
        container.read(guestReuseProvider).data.presets.single.user,
        'operator',
      );
      final ticket = await controller().prepare(
        fixtureClone(sourceId: 102, full: false),
        preset: fixturePreset(),
      );
      await controller().submit(ticket);
      transport.clonePhase = OperationPhase.succeeded;
      await controller().check(record().id);
      expect(record().phase, OperationPhase.succeeded);
      expect(transport.cloneBodies.single['full'], 0);
      expect(transport.cloneBodies.single.containsKey('storage'), false);
      expect(
        transport.configBodies.single['delete'],
        'cipassword,nameserver,searchdomain',
      );
      expect(transport.destination!['ciuser'], 'operator');
      expect(transport.destination!['ipconfig0'], 'ip=dhcp');
      expect(transport.destination!.containsKey('cipassword'), false);
      expect(transport.config['cipassword'], 'inherited-hash');
      final raw = SecureGuestReuseStore.encode(store.data);
      expect(raw, isNot(contains('inherited-hash')));
      expect(raw, isNot(contains('PRIVATE KEY')));
    },
  );
  check(
    'running LXC requires snapshot; snapshot full copy respects the LXC payload',
    (tester) async {
      transport.config.remove('scsi0');
      transport.config.remove('name');
      transport.config.addAll({
        'lxc': <Object>[
          <String>['lxc.apparmor.profile', 'unconfined'],
        ],
        'hostname': 'Garden',
        'rootfs': 'local:subvol-101-disk-0,size=8G',
        'net0': 'name=eth0,hwaddr=02:00:00:00:00:01,bridge=vmbr0,ip=dhcp',
      });
      await expectLater(
        controller().prepare(
          fixtureClone(kind: GuestKind.container, sourceId: 101),
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      final ticket = await controller().prepare(
        fixtureClone(
          kind: GuestKind.container,
          sourceId: 101,
          snapshot: 'before-update',
        ),
      );
      await controller().submit(ticket);
      transport.clonePhase = OperationPhase.succeeded;
      await controller().check(record().id);
      expect(record().phase, OperationPhase.succeeded);
      expect(transport.cloneBodies.single['hostname'], 'new-copy');
      expect(transport.cloneBodies.single['snapname'], 'before-update');
      expect(transport.cloneBodies.single.containsKey('name'), false);
      expect(record().taskId, contains(':vzclone:101:'));
    },
  );
  check('lost clone response survives restore and never submits another copy', (
    tester,
  ) async {
    transport.cloneFailure = ConnectionProblem.unreachable;
    final ticket = await controller().prepare(fixtureClone());
    await controller().submit(ticket);
    expect(record().phase, OperationPhase.uncertain);
    await controller().restore();
    await controller().check(record().id);
    await expectLater(
      controller().prepare(fixtureClone()),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.cloneBodies, hasLength(1));
  });
  check('uncertain configuration reads back without repeating the PUT', (
    tester,
  ) async {
    final ticket = await controller().prepare(fixtureClone());
    await controller().submit(ticket);
    transport.clonePhase = OperationPhase.succeeded;
    transport.configFailure = ConnectionProblem.unreachable;
    await controller().check(record().id);
    expect(record().stage, CloneStage.configuring);
    expect(record().phase, OperationPhase.uncertain);
    await controller().restore();
    await controller().check(record().id);
    expect(record().phase, OperationPhase.uncertain);
    expect(transport.configBodies, hasLength(1));
    transport.destination!['onboot'] = 0;
    await controller().check(record().id);
    expect(record().phase, OperationPhase.succeeded);
    expect(transport.configBodies, hasLength(1));
  });
  check(
    'wrong task identity, failed task and foreign destination cannot configure or claim success',
    (tester) async {
      final ticket = await controller().prepare(fixtureClone());
      await controller().submit(ticket);
      transport.clonePhase = OperationPhase.succeeded;
      transport.taskWrong = true;
      await controller().check(record().id);
      expect(record().phase, OperationPhase.uncertain);
      expect(transport.configBodies, isEmpty);
      transport.taskWrong = false;
      transport.wrongOwner = true;
      await controller().check(record().id);
      expect(record().phase, OperationPhase.uncertain);
      expect(transport.configBodies, isEmpty);
      transport.wrongOwner = false;
      transport.clonePhase = OperationPhase.failed;
      await controller().check(record().id);
      expect(record().phase, OperationPhase.failed);
      expect(transport.configBodies, isEmpty);
    },
  );
  check(
    'storage capacity, ACL, cross-node sharing and changed source block submission',
    (tester) async {
      transport.freeBytes = 1;
      await expectLater(
        controller().prepare(fixtureClone()),
        throwsA(isA<ConnectionFailure>()),
      );
      transport.freeBytes = 100 * 1073741824;
      transport.destinationPermission = false;
      await expectLater(
        controller().prepare(fixtureClone()),
        throwsA(isA<ConnectionFailure>()),
      );
      transport.destinationPermission = true;
      await expectLater(
        controller().prepare(fixtureClone(node: 'gamma')),
        throwsA(isA<ConnectionFailure>()),
      );
      transport.shared = true;
      final ticket = await controller().prepare(fixtureClone(node: 'gamma'));
      transport.config['cores'] = 4;
      await expectLater(
        controller().submit(ticket),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.cloneBodies, isEmpty);
    },
  );
  check(
    'storage failure prevents POST; interrupted preflight rejects late data',
    (tester) async {
      final ticket = await controller().prepare(fixtureClone());
      store.failSave = true;
      await controller().submit(ticket);
      expect(transport.cloneBodies, isEmpty);
      expect(container.read(guestReuseProvider).ready, false);
      store.failSave = false;
      await controller().restore();

      transport.inspectionWait = Completer<Object?>();
      final pending = controller().prepare(fixtureClone());
      await tester.pump();
      controller().setVisible(false);
      transport.inspectionWait!.complete({});
      await expectLater(pending, throwsA(isA<ConnectionFailure>()));
      expect(transport.reuseCancellations.last.isCancelled, true);
      expect(transport.cloneBodies, isEmpty);
    },
  );
  check(
    'uncertain clone blocks power; connection removal forgets the reservation',
    (tester) async {
      transport.cloneFailure = ConnectionProblem.unreachable;
      await controller().submit(await controller().prepare(fixtureClone()));
      container.read(operationsProvider.notifier).setVisible(Object(), true);
      await expectLater(
        container
            .read(operationsProvider.notifier)
            .prepare(fixtureClone().source, GuestAction.reboot),
        throwsA(isA<ConnectionFailure>()),
      );
      await controller().forgetConnection(fixtureConnection().id);
      expect(store.data.records, isEmpty);
    },
  );
  check(
    'clone form reviews the new ID and source on a 200 percent phone without submitting',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      try {
        await tester.pumpWidget(
          UncontrolledProviderScope(
            container: container,
            child: const MaterialApp(
              home: Scaffold(
                body: SingleChildScrollView(
                  child: CloneGuestPage(sourceKey: 'vm-100'),
                ),
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
        await tester.ensureVisible(find.byKey(const Key('clone-load')));
        await tester.tap(find.byKey(const Key('clone-load')));
        await tester.pumpAndSettle();
        final storage = find.byWidgetPredicate(
          (w) =>
              w.key is ValueKey &&
              (w.key as ValueKey).value.toString().startsWith('clone-storage/'),
        );
        await tester.ensureVisible(storage);
        await tester.tap(storage);
        await tester.pumpAndSettle();
        await tester.tap(find.textContaining('local ·').last);
        await tester.pumpAndSettle();
        await tester.ensureVisible(find.byKey(const Key('clone-review')));
        await tester.tap(find.byKey(const Key('clone-review')));
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('confirm-clone')), findsOneWidget);
        expect(find.textContaining('900'), findsWidgets);
        expect(find.textContaining('Atlas'), findsWidgets);
        expect(transport.cloneBodies, isEmpty);
        expect(tester.takeException(), isNull);
        await tester.tap(find.text('Cancel').last);
        await tester.pumpAndSettle();
        expect(transport.cloneBodies, isEmpty);
      } finally {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      }
    },
  );
  check('a preset ID cannot replace a different connection’s settings', (
    tester,
  ) async {
    final peer = CloudInitPreset(
      id: fixturePreset().id,
      connectionId: 'server-${'f' * 32}',
      name: 'Peer',
      user: 'peer',
      sshKeys: fixturePublicKey,
    );
    store.data = GuestReuseData(presets: [peer]);
    await controller().restore();
    await expectLater(
      controller().savePreset(fixturePreset()),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(store.data.presets.single.connectionId, peer.connectionId);
    expect(container.read(guestReuseProvider).data.presets.single.user, 'peer');
  });
  test(
    'public keys, IP syntax and versioned/corrupt preset storage are bounded',
    () {
      final p = fixturePreset();
      expect(p.configuration['ipconfig0'], 'ip=dhcp');
      final raw = SecureGuestReuseStore.encode(GuestReuseData(presets: [p]));
      expect(
        SecureGuestReuseStore.decode(raw).presets.single.sshKeys,
        fixturePublicKey,
      );
      for (final keys in [
        '-----BEGIN PRIVATE KEY-----',
        'ssh-ed25519 not-a-valid-key',
      ]) {
        expect(
          () => CloudInitPreset.publicKeys(keys),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      for (final corrupt in [
        '{',
        jsonEncode({...jsonDecode(raw) as Map, 'schema': 2}),
        raw.replaceFirst('dhcp', '999.1.1.1/24'),
      ]) {
        expect(
          () => SecureGuestReuseStore.decode(corrupt),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    },
  );
  testWidgets(
    'preset dialog rejects private keys and fits 200 percent phone text',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: Builder(
              builder: (context) => TextButton(
                onPressed: () => showDialog(
                  context: context,
                  builder: (_) => CloudInitPresetDialog(
                    connectionId: fixtureConnection().id,
                  ),
                ),
                child: const Text('Open'),
              ),
            ),
          ),
        ),
      );
      await tester.tap(find.text('Open'));
      await tester.pumpAndSettle();
      for (final (key, value) in [
        ('name', 'Home lab'),
        ('user', 'operator'),
        ('keys', '-----BEGIN PRIVATE KEY-----'),
      ]) {
        final field = find.byKey(ValueKey('preset-$key'));
        await tester.ensureVisible(field);
        await tester.enterText(field, value);
      }
      await tester.ensureVisible(find.byKey(const Key('save-cloud-preset')));
      await tester.tap(find.byKey(const Key('save-cloud-preset')));
      await tester.pumpAndSettle();
      expect(
        find.textContaining('public SSH keys and valid IPv4'),
        findsOneWidget,
      );
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    },
  );
}
