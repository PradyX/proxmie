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
import 'package:proxmie/features/scripts/domain/installation.dart';
import 'package:proxmie/features/scripts/presentation/script_install_page.dart';

import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../provisioning/fixtures.dart';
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
                ? {...r, 'content': 'rootdir,vztmpl,iso,backup'}
                : r,
          )
          .toList();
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
        provisioningStoreProvider.overrideWithValue(MemoryProvisioningStore()),
        installationShellOpenerProvider.overrideWithValue((v, a, n) async {
          opens++;
          return shell;
        }),
        catalogRepositoryProvider.overrideWithValue(FixtureCatalogRepository()),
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
