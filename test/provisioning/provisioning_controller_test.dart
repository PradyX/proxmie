import 'dart:convert';
import 'package:proxmie/features/scripts/application/upstream_runs.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import '../scripts/fixtures.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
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
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/provisioning/data/provisioning_parser.dart';
import 'package:proxmie/features/provisioning/domain/provisioning.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import 'fixtures.dart';
import '../scripts/installation_fixtures.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';

class ProvisionFixtureTransport extends InventoryFixtureTransport {
  ProvisionFixtureTransport({this.events}) {
    response = {
      'version': {'version': '9.2.3', 'release': '9.2'},
      'permissions': {
        '/': {'Sys.Audit': 1, 'VM.Audit': 1, 'VM.Allocate': 0},
        '/vms/900': {'VM.Allocate': 0},
      },
    };
  }
  final List<String>? events;
  static const target = 900;
  static const template = 'local:vztmpl/debian-12.tar.zst';
  static String upid(int vmid) =>
      'UPID:alpha:0000A1B2:0000C3D4:65F00000:vzcreate:$vmid:fixture@pve:';
  final creates = <Map<String, Object?>>[];
  final statusReads = <String>[];
  int mediaReads = 0;
  Object? media = const [
    {'volid': template, 'content': 'vztmpl'},
  ];
  ConnectionProblem? createFailureProblem, statusFailureProblem;
  Completer<Object?>? pendingCreate;
  OperationPhase taskPhase = OperationPhase.running;
  @override
  Future<Object?> nextId(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    int? assertId,
  }) async => assertId ?? target;
  @override
  Future<Object?> storageContent(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    required String content,
  }) async {
    mediaReads++;
    return media;
  }

  @override
  Future<Object?> nodeNetworks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => const [
    {'iface': 'vmbr0', 'type': 'bridge', 'active': 1},
    {'iface': 'vmbr1', 'type': 'bridge', 'active': 0},
  ];

  @override
  Future<Object?> createGuest(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required Map<String, Object?> body,
  }) async {
    creates.add(body);
    events?.add('post');
    if (createFailureProblem != null) {
      throw ConnectionFailure(
        createFailureProblem!,
        'Synthetic creation failure.',
      );
    }
    return pendingCreate != null
        ? pendingCreate!.future
        : upid(body['vmid']! as int);
  }

  @override
  Future<Object?> nodeTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async {
    statusReads.add(taskId);
    if (statusFailureProblem != null) {
      throw ConnectionFailure(
        statusFailureProblem!,
        'Synthetic status failure.',
      );
    }
    return {
      'upid': taskId,
      'node': node,
      'id': '$target',
      'type': 'vzcreate',
      'status': taskPhase == OperationPhase.running ? 'running' : 'stopped',
      if (taskPhase == OperationPhase.succeeded) 'exitstatus': 'OK',
      if (taskPhase == OperationPhase.failed)
        'exitstatus': 'Synthetic confidential server detail',
    };
  }
}

void main() {
  late ProviderContainer container;
  late ProvisionFixtureTransport transport;
  late MemoryProvisioningStore journal;
  final lease = Object();
  ProvisioningController getController() =>
      container.read(provisioningProvider.notifier);
  ProvisionRecord record() =>
      container.read(provisioningProvider).records.first;

  Future<PreparedProvision> prepare() => getController().prepare(
    kind: ProvisionKind.lxc,
    node: 'alpha',
    vmid: ProvisionFixtureTransport.target,
    name: 'atlas',
    mediaStorage: 'local',
    mediaVolid: ProvisionFixtureTransport.template,
    payload: ProvisioningParser.lxcPayload(
      vmid: ProvisionFixtureTransport.target,
      hostname: 'atlas',
      template: ProvisionFixtureTransport.template,
      storage: 'local-lvm',
      rootfsGiB: 8,
      cores: 1,
      memoryMiB: 512,
      swapMiB: 0,
      bridge: 'vmbr0',
      ipv4: 'ip=dhcp',
    ),
    review: const ['Node · alpha', 'LXC ID · 900'],
  );

  Future<void> boot(WidgetTester tester) async {
    journal = MemoryProvisioningStore();
    transport = ProvisionFixtureTransport(events: journal.events);
    container = ProviderContainer(
      overrides: [
        companionPrefProvider.overrideWithValue(CatalogPrefStore()),
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()
            ..saved = fixtureConnection()
            ..token = fixtureToken(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        provisioningStoreProvider.overrideWithValue(journal),
        installationStoreProvider.overrideWithValue(MemoryInstallationStore()),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
        inventoryRefreshPolicyProvider.overrideWithValue(
          const RefreshPolicy(
            interval: Duration(seconds: 30),
            freshFor: Duration(days: 1),
          ),
        ),
      ],
    );
    await container.read(liveConnectionProvider.notifier).restore();
    container.read(companionProvider);
    container.read(liveInventoryProvider);
    container.read(provisioningProvider);
    await tester.pump();
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    getController().setVisible(lease, true);
    await tester.pump();
    await tester.pump();
  }

  testWidgets(
    'pending upstream attempt blocks structured creation or installation',
    (tester) async {
      try {
        await boot(tester);
        final verification = container
            .read(liveConnectionProvider)
            .verification!;
        final owner = container.read(liveConnectionProvider).saved!.id;
        final run = UpstreamRun(
          id: 'upstream-${'d' * 32}',
          target: ConsoleTarget.node(owner, 'alpha'),
          slug: 'victorialogs',
          source: fixtureCatalog().entry('victorialogs')!.source!,
          fingerprint: verification.certificate.fingerprint,
          at: catalogTime,
        );
        (container.read(companionPrefProvider) as CatalogPrefStore)
            .values[UpstreamRunsController.key] = jsonEncode({
          'schemaVersion': 1,
          'records': [run.toJson()],
        });
        await expectLater(
          getController().submit(await prepare()),
          throwsA(isA<ConnectionFailure>()),
        );
        expect(transport.creates, isEmpty);
      } finally {
        container.dispose();
        await tester.pump();
      }
    },
  );

  void check(String name, Future<void> Function(WidgetTester) body) =>
      testWidgets(name, (tester) async {
        try {
          await boot(tester);
          await body(tester);
        } finally {
          container.dispose();
          await tester.pump();
        }
      });

  check('discovery only offers active links and real media', (tester) async {
    container.listen(nodeDiscoveryProvider('alpha'), (_, _) {});
    await tester.pump();
    await tester.pump();
    final node = container.read(nodeDiscoveryProvider('alpha'));
    expect(node.discovery, isNotNull);
    expect(node.discovery!.bridges, ['vmbr0']);
    expect(
      node.discovery!.templates.single.volid,
      ProvisionFixtureTransport.template,
    );
    expect(node.nextId!.suggested, ProvisionFixtureTransport.target);
    expect(node.blockedReason, isNull);
  });

  check('the reservation is durable before one POST, then a task is followed', (
    tester,
  ) async {
    await getController().submit(await prepare());
    expect(transport.creates, hasLength(1));
    expect(
      journal.events.indexOf('journal:uncertain'),
      lessThan(journal.events.indexOf('post')),
    );
    expect(record().phase, OperationPhase.accepted);
    expect(journal.records.single.phase, OperationPhase.accepted);
    transport.taskPhase = OperationPhase.succeeded;
    await getController().check(record().id);
    expect(record().phase, OperationPhase.succeeded);
    expect(transport.creates, hasLength(1));
  });

  check('a used ID is refused before the request leaves the device', (
    tester,
  ) async {
    Future<PreparedProvision> used() => getController().prepare(
      kind: ProvisionKind.vm,
      node: 'alpha',
      vmid: 100,
      name: 'atlas',
      mediaStorage: 'local',
      mediaVolid: 'local:iso/linux.iso',
      payload: ProvisioningParser.vmPayload(
        vmid: 100,
        name: 'atlas',
        iso: 'local:iso/linux.iso',
        storage: 'local-lvm',
        diskGiB: 8,
        cores: 1,
        memoryMiB: 1024,
        bridge: 'vmbr0',
        osType: 'l26',
      ),
      review: const [],
    );
    await expectLater(used(), throwsA(isA<ConnectionFailure>()));
    expect(transport.creates, isEmpty);
    expect(container.read(provisioningProvider).records, isEmpty);
  });

  check('media that vanished is caught again before submission', (
    tester,
  ) async {
    final ticket = await prepare();
    transport.media = const <Object>[];
    // Nothing was submitted, so nothing is recorded: the review simply fails.
    await expectLater(
      getController().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.creates, isEmpty);
    expect(container.read(provisioningProvider).records, isEmpty);
  });

  check('a denied creation is rejected and never retried', (tester) async {
    transport.createFailureProblem = ConnectionProblem.permission;
    await getController().submit(await prepare());
    expect(record().phase, OperationPhase.rejected);
    expect(transport.creates, hasLength(1));
  });

  check('a lost response stays durable, uncertain and is never replayed', (
    tester,
  ) async {
    transport.createFailureProblem = ConnectionProblem.unreachable;
    await getController().submit(await prepare());
    expect(record().phase, OperationPhase.uncertain);
    expect(journal.records.single.phase, OperationPhase.uncertain);
    transport.createFailureProblem = null;
    await getController().restore();
    await expectLater(prepare(), throwsA(isA<ConnectionFailure>()));
    await tester.pump(const Duration(seconds: 4));
    expect(transport.creates, hasLength(1));
  });

  check('a failed create task keeps its reference without raw server text', (
    tester,
  ) async {
    await getController().submit(await prepare());
    transport.taskPhase = OperationPhase.failed;
    await getController().check(record().id);
    expect(record().phase, OperationPhase.failed);
    expect(record().message, isNot(contains('confidential')));
    await getController().resolve(record().id);
    expect(record().phase, OperationPhase.failed);
  });

  check('an unreadable task stays uncertain until the user reviews it', (
    tester,
  ) async {
    await getController().submit(await prepare());
    transport.statusFailureProblem = ConnectionProblem.permission;
    transport.statusReads.clear();
    await getController().check(record().id);
    expect(record().phase, OperationPhase.uncertain);
    await getController().resolve(record().id);
    expect(record().phase, OperationPhase.resolved);
    expect(record().message, contains('did not verify'));
  });

  check('forgetting a removed connection rejects a late acceptance', (
    tester,
  ) async {
    transport.pendingCreate = Completer<Object?>();
    final pending = getController().submit(await prepare());
    await tester.pump();
    await container.read(liveConnectionProvider.notifier).disconnect();
    expect(
      await getController().forgetConnection(fixtureConnection().id),
      true,
    );
    transport.pendingCreate!.complete(ProvisionFixtureTransport.upid(900));
    await pending;
    expect(container.read(provisioningProvider).records, isEmpty);
    expect(journal.records, isEmpty);
  });

  check('a journal failure stops the POST entirely', (tester) async {
    journal.failSave = true;
    await getController().submit(await prepare());
    expect(transport.creates, isEmpty);
    expect(container.read(provisioningProvider).ready, false);
  });

  check('an expired review is refused and must be reviewed again', (
    tester,
  ) async {
    final ticket = await prepare();
    await tester.pump(const Duration(seconds: 31));
    await expectLater(
      getController().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.creates, isEmpty);
    await getController().submit(await prepare());
    expect(transport.creates, hasLength(1));
  });
}
