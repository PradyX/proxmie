import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import '../guest_reuse/fixtures.dart' show MemoryReuseStore;
import 'package:proxmie/features/scripts/application/upstream_runs.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/data/catalog_repository.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';
import 'package:proxmie/features/scripts/presentation/script_install_page.dart';

import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../provisioning/fixtures.dart';
import '../operations/fixtures.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'fixtures.dart';
import 'installation_fixtures.dart';

void main() {
  late ProviderContainer container;
  late MemoryInstallationStore store;
  late FixtureInstallationShell shell;
  late List<String> events;
  late InventoryFixtureTransport transport;
  var opens = 0;
  final lease = Object();
  InstallationController controller() =>
      container.read(installationsProvider.notifier);
  Future<void> boot(
    WidgetTester tester, {
    bool token = false,
    String? journal,
    bool expanded = false,
  }) async {
    events = [];
    opens = 0;
    store = MemoryInstallationStore(events: events)..raw = journal;
    shell = FixtureInstallationShell(events);
    transport = InventoryFixtureTransport()
      ..response = {
        'version': {'version': '9.2.3', 'release': '9.2'},
        'permissions': {
          '/': {'Sys.Audit': 1, 'VM.Audit': 1, 'Sys.Console': 1},
        },
      }
      ..data = resourceFixture()
          .map(
            (r) => r['type'] == 'storage'
                ? {...r, 'content': 'rootdir,images,vztmpl,iso,backup'}
                : r,
          )
          .toList();
    if (expanded) {
      transport.data = (transport.data as List)
          .map((r) => r['id'] == 'lxc/101' ? {...r, 'status': 'running'} : r)
          .toList();
    }
    final catalog = upstreamFixture();
    final rows = catalog['scripts'] as List;
    final prototype = Map<String, dynamic>.from(
      rows.firstWhere((r) => r['slug'] == 'adguard') as Map,
    );
    for (final (slug, type, path) in [
      ('glances', 'addon', 'tools/addon/glances.sh'),
      ('scaling-governor', 'pve', 'tools/pve/scaling-governor.sh'),
    ]) {
      rows.add({
        ...prototype,
        'id': slug,
        'slug': slug,
        'name': slug,
        'execute_in': ['pve', 'lxc'],
        'expand': {
          ...prototype['expand'] as Map,
          'type': {'type': type},
        },
        'install_command':
            'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/$path',
      });
    }
    final saved = token
        ? fixtureConnection()
        : SavedConnection.fromJson({
            ...fixtureConnection().toJson(),
            'authenticationMethod': 'password',
            'tokenId': '',
            'username': 'root@pam',
          });
    container = ProviderContainer(
      overrides: [
        guestReuseStoreProvider.overrideWithValue(MemoryReuseStore()),
        companionPrefProvider.overrideWithValue(CatalogPrefStore()),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()
            ..saved = saved
            ..token = token
                ? fixtureToken()
                : PasswordCredential('root@pam', 'synthetic-fixture-password'),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        platformCapabilitiesProvider.overrideWithValue(
          PlatformCapabilities.forOperatingSystem('android'),
        ),
        installationStoreProvider.overrideWithValue(store),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        provisioningStoreProvider.overrideWithValue(MemoryProvisioningStore()),
        installationShellOpenerProvider.overrideWithValue((v, a, n) async {
          opens++;
          return shell;
        }),
        catalogRepositoryProvider.overrideWithValue(
          FixtureCatalogRepository()
            ..response = CatalogResponse(html: fixturePage(data: catalog)),
        ),
        catalogStoreProvider.overrideWithValue(MemoryCatalogStore()),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
      ],
    );
    await container.read(liveConnectionProvider.notifier).restore();
    container.read(companionProvider);
    container.read(scriptCatalogProvider);
    container.read(liveInventoryProvider);
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    await controller().load();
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
          controller().prepare(InstallationAdapters.all.first, installSettings),
          throwsA(isA<ConnectionFailure>()),
        );
        expect(opens, 0);
      } finally {
        container.dispose();
        await tester.pump();
      }
    },
  );

  void check(
    String name,
    Future<void> Function(WidgetTester) body, {
    bool token = false,
    String? journal,
  }) => testWidgets(name, (tester) async {
    try {
      await boot(tester, token: token, journal: journal);
      await body(tester);
    } finally {
      await tester.pumpWidget(const SizedBox());
      container.dispose();
      await tester.pump();
    }
  });
  testWidgets('addon preflight explains disk reserve and submits nothing', (
    tester,
  ) async {
    try {
      await boot(tester, expanded: true);
      shell.pendingPreflight = Completer<String>()
        ..complete(
          '{"preflight":"blocked","reason":"guest-space","architecture":"x86_64"}',
        );
      await expectLater(
        controller().prepare(
          InstallationAdapters.bySlug('glances')!,
          InstallationSettings.addon(
            node: 'alpha',
            vmid: 101,
            hostname: 'Garden',
            targetDigest: 'a' * 64,
            backupConfirmed: true,
          ),
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (failure) => failure.message,
            'message',
            contains('more than 1 GiB'),
          ),
        ),
      );
      expect(events, isNot(contains('launch')));
      expect(store.raw, isNull);
      expect(shell.closed, isTrue);
    } finally {
      container.dispose();
      await tester.pump();
    }
  });
  check('addon target inspection preserves an existing installation', (
    tester,
  ) async {
    shell.targetFacts =
        '{"preflight":"blocked","reason":"existing-glances","architecture":"x86_64"}';
    await expectLater(
      controller().inspectTarget('alpha', ScriptTarget.guestAddon, vmid: 101),
      throwsA(
        isA<ConnectionFailure>().having(
          (failure) => failure.message,
          'message',
          contains('already present'),
        ),
      ),
    );
    expect(store.raw, isNull);
    expect(events, isNot(contains('launch')));
    expect(shell.closed, isTrue);
  });
  for (final slug in ['haos-vm', 'glances', 'scaling-governor']) {
    testWidgets(
      '$slug uses its own target form and exact review at 200 percent text',
      (tester) async {
        try {
          await boot(tester, expanded: true);
          transport.nextIdValue = '900';
          transport.networksValue = [
            {'iface': 'vmbr0', 'type': 'bridge', 'active': 1},
          ];
          shell.targetFacts = jsonEncode({
            'digest': 'a' * 64,
            'hostname': 'Garden',
            'governors': ['performance', 'powersave'],
            'currentGovernors': ['performance'],
            'policyCount': 2,
          });
          tester.view.physicalSize = const Size(390, 900);
          tester.view.devicePixelRatio = 1;
          tester.platformDispatcher.textScaleFactorTestValue = 2;
          await tester.pumpWidget(
            UncontrolledProviderScope(
              container: container,
              child: MaterialApp(
                home: Scaffold(
                  body: SingleChildScrollView(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: ScriptInstallPage(slug: slug),
                    ),
                  ),
                ),
              ),
            ),
          );
          Future<void> choose(String label, String value) async {
            final field = find.widgetWithText(
              DropdownButtonFormField<String>,
              label,
            );
            await tester.ensureVisible(field);
            await tester.tap(field);
            await tester.pumpAndSettle();
            await tester.tap(find.text(value).last);
            await tester.pumpAndSettle();
          }

          await choose('Node', 'alpha');
          await tester.pumpAndSettle();
          if (slug == 'haos-vm') {
            await tester.enterText(
              find.byKey(const Key('installer-Guest ID')),
              '900',
            );
            await choose('Disk storage', 'local');
            await choose('Network bridge', 'vmbr0');
            expect(find.text('Debian 13 amd64 template'), findsNothing);
            expect(find.byKey(const Key('installer-IPv4')), findsNothing);
          } else if (slug == 'glances') {
            expect(find.byKey(const Key('installer-Guest ID')), findsNothing);
            await choose('Existing running LXC', 'LXC 101 · Garden');
            final backup = find.byType(CheckboxListTile);
            await tester.ensureVisible(backup);
            await tester.tap(backup);
            await tester.pumpAndSettle();
          } else {
            expect(find.byKey(const Key('installer-Guest ID')), findsNothing);
            expect(find.text('Disk storage'), findsNothing);
            final read = find.text('Read CPU policies');
            await tester.ensureVisible(read);
            await tester.tap(read);
            await tester.pumpAndSettle();
            await choose('Governor', 'powersave');
          }
          final review = find.text('Check and review installation');
          await tester.ensureVisible(review);
          await tester.tap(review);
          await tester.pumpAndSettle();
          expect(find.text('Review exact installation'), findsOneWidget);
          expect(events, isNot(contains('launch')));
          expect(tester.takeException(), isNull);
        } finally {
          await tester.pumpWidget(const SizedBox());
          container.dispose();
          await tester.pump();
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
          tester.platformDispatcher.clearTextScaleFactorTestValue();
        }
      },
    );
  }
  final adapter = InstallationAdapters.all.first;
  check(
    'configuration and exact review fit a narrow large-text screen without submitting',
    (tester) async {
      transport.nextIdValue = '900';
      transport.networksValue = [
        {'iface': 'vmbr0', 'type': 'bridge', 'active': 1},
      ];
      transport.storageContentValue = [
        {'volid': installSettings.template, 'content': 'vztmpl'},
      ];
      tester.view.physicalSize = const Size(390, 900);
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      try {
        await tester.pumpWidget(
          UncontrolledProviderScope(
            container: container,
            child: const MaterialApp(
              home: Scaffold(
                body: SingleChildScrollView(
                  child: Padding(
                    padding: EdgeInsets.all(16),
                    child: ScriptInstallPage(slug: 'adguard'),
                  ),
                ),
              ),
            ),
          ),
        );
        Future<void> choice(String label, String value) async {
          final field = find.widgetWithText(
            DropdownButtonFormField<String>,
            label,
          );
          await tester.ensureVisible(field);
          await tester.tap(field);
          await tester.pumpAndSettle();
          await tester.tap(find.text(value).last);
          await tester.pumpAndSettle();
        }

        await choice('Node', 'alpha');
        await tester.pumpAndSettle();
        await tester.enterText(
          find.byKey(const Key('installer-Guest ID')),
          '900',
        );
        await choice(
          'Debian 13 amd64 template',
          installSettings.template.split('/').last,
        );
        await choice('Disk storage', 'local');
        await choice('Network bridge', 'vmbr0');
        final review = find.text('Check and review installation');
        await tester.ensureVisible(review);
        await tester.tap(review);
        await tester.pumpAndSettle();
        expect(find.text('Review exact installation'), findsOneWidget);
        expect(find.text('Install in new LXC 900'), findsOneWidget);
        expect(events, isNot(contains('launch')));
        expect(tester.takeException(), isNull);
        await tester.enterText(
          find.byKey(const Key('installer-Hostname')),
          'changed',
        );
        await tester.pumpAndSettle();
        expect(find.text('Review exact installation'), findsNothing);
      } finally {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      }
    },
  );
  check(
    'reservation verified before one detached launch; duplicate tap rejected',
    (tester) async {
      final ticket = await controller().prepare(adapter, installSettings);
      final pending = Completer<String>();
      shell.pendingLaunch = pending;
      final submission = controller().submit(ticket);
      await tester.pump();
      await expectLater(
        controller().submit(ticket),
        throwsA(isA<ConnectionFailure>()),
      );
      pending.complete('{"accepted":true}');
      await submission;
      expect(
        events.indexOf('store:reserved'),
        lessThan(events.indexOf('launch')),
      );
      expect(events.where((e) => e == 'launch'), hasLength(1));
      expect(
        container.read(installationsProvider).records.single.phase,
        InstallationPhase.running,
      );
      expect(transport.lastCreateBody, isNull);
      expect(shell.closed, true);
    },
  );
  check('API token cannot prepare node execution', (tester) async {
    await expectLater(
      controller().prepare(adapter, installSettings),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(opens, 0);
    expect(events, isEmpty);
  }, token: true);
  check('occupied ID is preserved before shell or mutation', (tester) async {
    final used = InstallationSettings.fromJson({
      ...installSettings.toJson(),
      'vmid': 100,
    });
    await expectLater(
      controller().prepare(adapter, used),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(opens, 0);
    expect(events, isEmpty);
  });
  check('failed durable reservation never submits', (tester) async {
    final ticket = await controller().prepare(adapter, installSettings);
    store.failSave = true;
    await expectLater(
      controller().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(events, isNot(contains('launch')));
  });
  check('lost submission response is uncertain and blocks retry', (
    tester,
  ) async {
    final ticket = await controller().prepare(adapter, installSettings);
    shell.failLaunch = true;
    await expectLater(
      controller().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(
      container.read(installationsProvider).records.single.phase,
      InstallationPhase.uncertain,
    );
    await expectLater(
      controller().prepare(adapter, installSettings),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(events.where((e) => e == 'launch'), hasLength(1));
  });
  check('configuration invalidation during preflight closes late session', (
    tester,
  ) async {
    shell.pendingPreflight = Completer<String>();
    final pending = controller().prepare(adapter, installSettings);
    await tester.pump();
    controller().clearReview();
    shell.pendingPreflight!.complete(
      '{"preflight":"ok","architecture":"x86_64"}',
    );
    await expectLater(pending, throwsA(isA<ConnectionFailure>()));
    expect(shell.closed, true);
    expect(events, isNot(contains('launch')));
  });
  check('connection change invalidates reviewed submission', (tester) async {
    final ticket = await controller().prepare(adapter, installSettings);
    await container.read(liveConnectionProvider.notifier).disconnect();
    await expectLater(
      controller().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(events, isNot(contains('launch')));
  });
  check('expired review cannot be submitted', (tester) async {
    final ticket = await controller().prepare(adapter, installSettings);
    await tester.pump(const Duration(minutes: 3));
    await expectLater(
      controller().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(events, isNot(contains('launch')));
  });
  check(
    'relaunch restores uncertainty without opening shell or replay',
    (tester) async {
      expect(
        container.read(installationsProvider).records.single.phase,
        InstallationPhase.uncertain,
      );
      expect(opens, 0);
      expect(events, isEmpty);
      final record = container.read(installationsProvider).records.single;
      shell.status = jsonEncode({
        'id': record.id,
        'settings': record.settings.digest,
        'code': record.runnerDigest,
        'vmid': record.settings.vmid,
        'phase': 'complete',
        'step': 'complete',
        'verified': true,
      });
      await controller().reconcile(record);
      expect(
        container.read(installationsProvider).records.single.phase,
        InstallationPhase.complete,
      );
      expect(events, isNot(contains('launch')));
    },
    journal: SecureInstallationStore.encode([
      installRecord(phase: InstallationPhase.running),
    ]),
  );
  check('corrupt records stay intact and disable installation', (tester) async {
    expect(container.read(installationsProvider).ready, false);
    await expectLater(
      controller().prepare(adapter, installSettings),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(store.raw, '{"schemaVersion":99}');
    expect(opens, 0);
  }, journal: '{"schemaVersion":99}');
  check('explicit interruption review retains target block without replay', (
    tester,
  ) async {
    final record = container.read(installationsProvider).records.single;
    await controller().acknowledge(record);
    expect(
      container.read(installationsProvider).records.single.phase,
      InstallationPhase.reviewed,
    );
    await expectLater(
      controller().prepare(adapter, installSettings),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(opens, 0);
    expect(await controller().forgetConnection(record.connectionId), true);
    expect(await store.load(), isEmpty);
  }, journal: SecureInstallationStore.encode([installRecord()]));
}
