import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_management/data/guest_change_store.dart';
import 'package:proxmie/features/guest_management/data/guest_management_transport.dart';
import 'package:proxmie/features/guest_management/domain/guest_change.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';
import 'fixtures.dart';
import '../connections/helpers.dart';
import '../operations/fixtures.dart';
import '../provisioning/fixtures.dart';
import '../scripts/installation_fixtures.dart';

class ManagementFixtureTransport extends OperationFixtureTransport
    implements GuestManagementTransport {
  ManagementFixtureTransport(this.journal);
  final MemoryChanges journal;
  Map<String, Object?> config = {
    'digest': 'a' * 40,
    'name': 'alpha',
    'cores': 2,
    'memory': 512,
    'scsi0': 'local:vm-100-disk-0,size=8G',
  };
  Map<String, Object?> current = {};
  Set<String> grants = {
    'VM.Config.CPU',
    'VM.Config.Memory',
    'VM.Config.Options',
    'VM.Config.Disk',
  };
  List<Map<String, Object?>> pendingChanges = [];
  int changes = 0;
  bool timeout = false, taskFailed = false;
  Completer<Object?>? responseWait;
  @override
  Future<Object?> configuration(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x,
    GuestTarget target,
  ) async => {
    'config': {...config},
    'currentConfig': {...config, ...current},
    'pending': pendingChanges,
    'current': {'vmid': target.id, 'status': 'running'},
    'permissions': {
      '/vms/${target.id}': {for (final g in grants) g: 0},
    },
  };
  @override
  Future<Object?> changeGuest(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x,
    GuestTarget target,
    GuestChangeKind kind,
    Map<String, Object?> body,
  ) async {
    expect(journal.entries.last.phase, OperationPhase.uncertain);
    journal.events.add('send');
    changes++;
    if (timeout) {
      throw const ConnectionFailure(
        ConnectionProblem.unreachable,
        'Fixture timeout',
      );
    }
    if (responseWait != null) return responseWait!.future;
    if (kind == GuestChangeKind.edit) {
      config.addAll({...body}..remove('digest'));
      return null;
    }
    config[body['disk'] as String] = 'local:vm-100-disk-0,size=${body['size']}';
    return 'UPID:alpha:00000001:00000002:00000003:resize:100:fixture@pve:';
  }

  @override
  Future<Object?> nodeTaskStatus(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x, {
    required String node,
    required String taskId,
  }) async => {
    'upid': taskId,
    'node': node,
    'id': '100',
    'type': 'resize',
    'status': 'stopped',
    'exitstatus': taskFailed ? 'ERROR' : 'OK',
  };
}

void main() {
  late ProviderContainer container;
  late MemoryChanges journal;
  late ManagementFixtureTransport transport;
  GuestManagementController controller() =>
      container.read(guestManagementProvider.notifier);
  GuestTarget target() =>
      GuestTarget(fixtureConnection().id, 'alpha', GuestKind.vm, 100);
  Future<void> boot(WidgetTester tester) async {
    journal = MemoryChanges();
    transport = ManagementFixtureTransport(journal);
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        provisioningStoreProvider.overrideWithValue(MemoryProvisioningStore()),
        installationStoreProvider.overrideWithValue(MemoryInstallationStore()),
        guestChangeStoreProvider.overrideWithValue(journal),
      ],
    );
    container.read(companionProvider);
    container.read(operationsProvider);
    container.read(provisioningProvider);
    container.read(guestManagementProvider);
    await tester.pump();
    controller().setVisible(true);
    await tester.pump();
  }

  void check(String name, Future<void> Function(WidgetTester) body) =>
      testWidgets(name, (tester) async {
        await boot(tester);
        try {
          await body(tester);
        } finally {
          container.dispose();
          await tester.pump();
        }
      });
  check(
    'changed fields only, durable reservation precedes one write and readback',
    (tester) async {
      final config = await controller().read(target());
      expect(config.edits({'cores': 2, 'memory': 1024}), {'memory': 1024});
      final ticket = await controller().prepare(
        target(),
        GuestChangeKind.edit,
        {'memory': 1024},
      );
      expect(transport.changes, 0);
      await controller().submit(ticket);
      expect(journal.events.take(2), ['save', 'send']);
      expect(
        container.read(guestManagementProvider).entries.first.phase,
        OperationPhase.accepted,
      );
      await controller().check(journal.entries.first.id);
      expect(
        container.read(guestManagementProvider).entries.first.phase,
        OperationPhase.succeeded,
      );
      expect(transport.changes, 1);
    },
  );
  check('pending values remain explicitly pending after verified save', (
    tester,
  ) async {
    final ticket = await controller().prepare(target(), GuestChangeKind.edit, {
      'memory': 1024,
    });
    await controller().submit(ticket);
    transport.pendingChanges = [
      {'key': 'memory', 'value': 512, 'pending': 1024},
    ];
    transport.current = {'memory': 512};
    await controller().check(journal.entries.first.id);
    expect(
      container.read(guestManagementProvider).entries.first.message,
      contains('Pending until restart: memory'),
    );
  });
  check('digest changes during review prevent submission', (tester) async {
    final ticket = await controller().prepare(target(), GuestChangeKind.edit, {
      'cores': 4,
    });
    transport.config['digest'] = 'b' * 40;
    await controller().submit(ticket);
    expect(transport.changes, 0);
    expect(journal.entries, isEmpty);
  });
  check('permission denial and locked guests never reserve or send', (
    tester,
  ) async {
    transport.grants.clear();
    await expectLater(
      controller().prepare(target(), GuestChangeKind.edit, {'cores': 4}),
      throwsA(isA<ConnectionFailure>()),
    );
    transport.grants.add('VM.Config.CPU');
    transport.config['lock'] = 'backup';
    await expectLater(
      controller().prepare(target(), GuestChangeKind.edit, {'cores': 4}),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.changes, 0);
  });
  check('failed secure reservation prevents sending', (tester) async {
    final ticket = await controller().prepare(target(), GuestChangeKind.edit, {
      'cores': 4,
    });
    journal.fail = true;
    await controller().submit(ticket);
    expect(transport.changes, 0);
    expect(container.read(guestManagementProvider).ready, false);
  });
  check(
    'unknown response survives restore and blocks duplicates without replay',
    (tester) async {
      final ticket = await controller().prepare(
        target(),
        GuestChangeKind.edit,
        {'cores': 4},
      );
      transport.timeout = true;
      await controller().submit(ticket);
      await controller().restore();
      expect(
        container.read(guestManagementProvider).entries.first.phase,
        OperationPhase.uncertain,
      );
      await expectLater(
        controller().prepare(target(), GuestChangeKind.edit, {'cores': 4}),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.changes, 1);
    },
  );
  check('absolute disk growth is verified after matching server task', (
    tester,
  ) async {
    final ticket = await controller().prepare(target(), GuestChangeKind.grow, {
      'disk': 'scsi0',
      'size': '9G',
    });
    await controller().submit(ticket);
    await controller().check(journal.entries.first.id);
    expect(
      container.read(guestManagementProvider).entries.first.phase,
      OperationPhase.succeeded,
    );
  });
  check('failed disk task is separate from readback', (tester) async {
    final ticket = await controller().prepare(target(), GuestChangeKind.grow, {
      'disk': 'scsi0',
      'size': '9G',
    });
    await controller().submit(ticket);
    transport.taskFailed = true;
    await controller().check(journal.entries.first.id);
    expect(
      container.read(guestManagementProvider).entries.first.phase,
      OperationPhase.failed,
    );
  });
  check('disk shrink, cdrom and invalid values never submit', (tester) async {
    for (final body in [
      {'disk': 'scsi0', 'size': '8G'},
      {'disk': 'ide2', 'size': '9G'},
      {'disk': 'scsi0', 'size': '+1G'},
    ]) {
      await expectLater(
        controller().prepare(target(), GuestChangeKind.grow, body),
        throwsA(isA<ConnectionFailure>()),
      );
    }
    await expectLater(
      controller().prepare(target(), GuestChangeKind.edit, {'memory': -1}),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.changes, 0);
  });
  check('disconnect after review rejects old confirmation', (tester) async {
    final ticket = await controller().prepare(target(), GuestChangeKind.edit, {
      'cores': 4,
    });
    await container.read(liveConnectionProvider.notifier).disconnect();
    await expectLater(
      controller().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.changes, 0);
  });
  test(
    'journal rejects unknown fields and preserves uncertain disk identity',
    () {
      final entry = GuestChange(
        id: 'change-${'b' * 32}',
        target: target(),
        name: 'alpha',
        kind: GuestChangeKind.grow,
        phase: OperationPhase.submitting,
        submittedAt: DateTime.now(),
        fingerprint: 'c' * 64,
        route: 'https://pve.example:8006',
        expected: {'disk': 'scsi0', 'size': '9G'},
      );
      expect(
        SecureGuestChangeStore.decode(
          SecureGuestChangeStore.encode([entry]),
        ).single.phase,
        OperationPhase.uncertain,
      );
      expect(
        () => SecureGuestChangeStore.decode(
          SecureGuestChangeStore.encode([
            GuestChange(
              id: entry.id,
              target: entry.target,
              name: entry.name,
              kind: entry.kind,
              phase: entry.phase,
              submittedAt: entry.submittedAt,
              fingerprint: entry.fingerprint,
              route: entry.route,
              expected: {'password': 'secret'},
            ),
          ]),
        ),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );
}
