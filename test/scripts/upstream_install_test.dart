import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import '../guest_reuse/fixtures.dart' show MemoryReuseStore;
import 'dart:async';
import 'dart:convert';

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/foundation.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/provisioning/domain/provisioning.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/application/upstream_runs.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';
import 'package:proxmie/features/scripts/domain/upstream_script.dart';
import 'package:proxmie/features/scripts/presentation/upstream_install_page.dart';
import 'package:proxmie/features/scripts/presentation/installer_recovery_monitor.dart';
import '../connections/helpers.dart';
import '../console/console_session_test.dart';
import '../operations/fixtures.dart';
import '../provisioning/fixtures.dart';
import 'fixtures.dart';
import 'installation_fixtures.dart';

class UpstreamTransport extends ConsoleFixtureTransport
    implements NodeShellTransport {
  UpstreamTransport({bool grant = true}) {
    response = {
      'version': {'version': '9.2.3', 'release': '9.2'},
      'permissions': {
        '/': {
          'Sys.Audit': 1,
          'VM.Audit': 1,
          'VM.Console': 1,
          if (grant) 'Sys.Console': 1,
        },
      },
    };
  }
  int nodeProxies = 0;
  String proxyUser = 'root@pam';
  @override
  Future<Object?> nodeShellProxy(
    ServerAddress address,
    RequestAuthentication authentication,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async {
    nodeProxies++;
    return {'ticket': 'PVEVNC:fixture-ticket', 'port': 5900, 'user': proxyUser};
  }
}

void main() {
  test(
    'canonical source command ignores scraped shell and preserves Debian preference',
    () {
      final data = upstreamFixture();
      final rows = data['scripts'] as List;
      final row = rows.firstWhere((r) => r['slug'] == 'victorialogs') as Map;
      row['install_command'] =
          "var_os='debian' bash -c \"\$(curl https://raw.githubusercontent.com/community-scripts/DevScripts/main/ct/victorialogs.sh)\"; touch /tmp/untrusted";
      final catalog = CatalogParser.fromPage(
        fixturePage(data: data),
        catalogTime,
      );
      final script = UpstreamScript.fromEntry(catalog.entry('victorialogs')!)!;
      expect(
        script.command,
        "var_os='debian' bash -c 'script=\$(curl -fsSL -- \"https://raw.githubusercontent.com/community-scripts/DevScripts/main/ct/victorialogs.sh\") || exit \$?; bash -c \"\$script\"'",
      );
      expect(script.command, isNot(contains('touch')));
      expect(script.allowsGuest, false);
      final restored = CatalogParser.fromCache(jsonEncode(catalog.toJson()));
      expect(
        UpstreamScript.fromEntry(restored.entry('victorialogs')!)!.command,
        script.command,
      );
    },
  );

  test(
    'valid tools and turnkey sources are recognized, injected sources are rejected',
    () {
      for (final path in ['tools/arr-stack.sh', 'turnkey/turnkey.sh']) {
        expect(
          CatalogParser.sourceUrl(
            'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/$path',
          ),
          isNotNull,
        );
      }
      for (final source in [
        'https://evil.example/ct/foo.sh',
        'https://github.com/community-scripts/ProxmoxVE/blob/main/ct/foo.sh?run=1',
        'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/foo.sh#x',
        'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/foo.sh\n;id',
        'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/../ct/foo.sh',
        'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/foo%27.sh',
      ]) {
        expect(CatalogParser.sourceUrl(source), isNull, reason: source);
      }
    },
  );

  test('addon targets allow LXC; creation entrypoints always use node', () {
    final entry = fixtureCatalog().entry('victorialogs')!;
    CommunityScript withSource(
      String path,
      ScriptTarget target,
    ) => CommunityScript(
      id: entry.id,
      slug: entry.slug,
      name: entry.name,
      description: entry.description,
      target: target,
      status: UpstreamScriptStatus.development,
      categories: entry.categories,
      platforms: ['pve'],
      executesOn: ['lxc'],
      architectures: [],
      source: Uri.parse(
        'https://raw.githubusercontent.com/community-scripts/DevScripts/main/$path',
      ),
    );
    expect(
      UpstreamScript.fromEntry(
        withSource('tools/addon/foo.sh', ScriptTarget.guestAddon),
      )!.allowsGuest,
      true,
    );
    for (final path in ['ct/foo.sh', 'vm/foo.sh', 'turnkey/foo.sh']) {
      expect(
        UpstreamScript.fromEntry(
          withSource(path, ScriptTarget.createLxc),
        )!.allowsGuest,
        false,
      );
    }
  });

  late ProviderContainer container;
  late CatalogPrefStore prefs;
  late MemoryInstallationStore installs;
  late MemoryProvisioningStore creates;
  late UpstreamTransport transport;
  late ScriptedSocketFactory sockets;
  late ConsoleTarget node;
  late FixtureInstallationShell resultShell;
  var resultOpens = 0;
  UpstreamRunsController journal() =>
      container.read(upstreamRunsProvider.notifier);
  ConnectionVerification verification() =>
      container.read(liveConnectionProvider).verification!;
  UpstreamScript script() =>
      UpstreamScript.fromEntry(fixtureCatalog().entry('victorialogs')!)!;

  String sentMarker(String kind) {
    if (kind != 'READY') {
      return 'PROXMIE_${kind}_${container.read(upstreamRunsProvider).records.single.id.substring(9)}';
    }
    final input = sockets.socket!.sent
        .map(utf8.decode)
        .firstWhere((s) => s.contains('PROXMIE_${kind}_'));
    return 'PROXMIE_${kind}_${RegExp(r"PROXMIE_" + kind + r"_%s[^a-f0-9]+([a-f0-9]{32})").firstMatch(input.replaceAll("'\\''", "'"))!.group(1)}';
  }

  Future<void> readyShell(WidgetTester tester) async {
    sockets.socket!.push(utf8.encode('\r\n${sentMarker('READY')}\r\n'));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds: 1));
  }

  Future<void> showInstallPage(WidgetTester tester) async {
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const MaterialApp(
          home: Scaffold(
            body: SingleChildScrollView(
              key: PageStorageKey('upstream-install-page'),
              child: UpstreamInstallPage(slug: 'victorialogs'),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> confirmInstall(WidgetTester tester) async {
    await tester.ensureVisible(find.widgetWithText(FilledButton, 'Install'));
    await tester.tap(find.widgetWithText(FilledButton, 'Install'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilledButton, 'Install').last);
    await tester.pump();
    await tester.pump();
  }

  Future<void> boot(
    WidgetTester tester, {
    bool token = false,
    bool grant = true,
    String? raw,
  }) async {
    prefs = CatalogPrefStore();
    if (raw != null) prefs.values[UpstreamRunsController.key] = raw;
    installs = MemoryInstallationStore();
    resultShell = FixtureInstallationShell([]);
    resultOpens = 0;
    creates = MemoryProvisioningStore();
    transport = UpstreamTransport(grant: grant);
    sockets = ScriptedSocketFactory();
    final saved = token
        ? fixtureConnection()
        : SavedConnection.fromJson({
            ...fixtureConnection().toJson(),
            'authenticationMethod': 'password',
            'tokenId': '',
            'username': 'root@pam',
          });
    node = ConsoleTarget.node(saved.id, 'alpha');
    container = ProviderContainer(
      overrides: [
        guestReuseStoreProvider.overrideWithValue(MemoryReuseStore()),
        platformCapabilitiesProvider.overrideWithValue(
          PlatformCapabilities.forOperatingSystem('android'),
        ),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()
            ..saved = saved
            ..token = token
                ? fixtureToken()
                : PasswordCredential('root@pam', 'synthetic-fixture-password'),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        consoleSocketFactoryProvider.overrideWithValue(sockets),
        companionPrefProvider.overrideWithValue(prefs),
        installationStoreProvider.overrideWithValue(installs),
        installationShellOpenerProvider.overrideWithValue((v, a, n) async {
          resultOpens++;
          return resultShell;
        }),
        provisioningStoreProvider.overrideWithValue(creates),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        catalogRepositoryProvider.overrideWithValue(FixtureCatalogRepository()),
        catalogStoreProvider.overrideWithValue(MemoryCatalogStore()),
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
    container
        .read(liveInventoryProvider.notifier)
        .setMonitoring(Object(), true);
    container.read(scriptCatalogProvider);
    container.listen(consoleSessionProvider(node), (_, _) {});
    await journal().load();
    await tester.pump();
    await tester.pump();
    expect(container.read(liveConnectionProvider).connected, true);
  }

  void check(
    String name,
    Future<void> Function(WidgetTester) body, {
    bool token = false,
    bool grant = true,
    String? raw,
  }) => testWidgets(name, (tester) async {
    try {
      await boot(tester, token: token, grant: grant, raw: raw);
      await body(tester);
    } finally {
      if (find.byType(UpstreamInstallPage).evaluate().isNotEmpty) {
        await tester.pumpWidget(const SizedBox());
      }
      container.dispose();
      await tester.pump(const Duration(milliseconds: 1));
    }
  });

  check(
    'node shell needs password root identity, never uses an API-token proxy',
    (tester) async {
      final console = container.read(consoleSessionProvider(node).notifier);
      expect(
        container.read(consoleSessionProvider(node)).blockedReason,
        contains('root@pam password'),
      );
      await console.open();
      expect(transport.nodeProxies, 0);
      expect(sockets.opens, 0);
    },
    token: true,
  );

  check('node shell checks Sys.Console before proxy request', (tester) async {
    expect(
      container.read(consoleSessionProvider(node)).blockedReason,
      contains('Sys.Console'),
    );
    await container.read(consoleSessionProvider(node).notifier).open();
    expect(transport.nodeProxies, 0);
  }, grant: false);

  check(
    'node websocket is pinned; split handshake accepts input without replay',
    (tester) async {
      final console = container.read(consoleSessionProvider(node).notifier);
      final output = <String>[];
      final subscription = const Utf8Decoder()
          .bind(console.incoming)
          .listen(output.add);
      final opening = console.open();
      await tester.pump();
      await tester.pump();
      expect(sockets.uri!.path, '/api2/json/nodes/alpha/vncwebsocket');
      expect(sockets.uri!.host, 'primary.example');
      expect(sockets.certificate, verification().certificate);
      expect(
        sockets.socket!.sent.single,
        utf8.encode('root@pam:PVEVNC:fixture-ticket\n'),
      );
      sockets.socket!.push([0x4f]);
      await tester.pump();
      expect(
        container.read(consoleSessionProvider(node)).phase,
        ConsolePhase.connecting,
      );
      sockets.socket!.push([0x4b, ...utf8.encode('prompt')]);
      await tester.pump();
      await opening;
      expect(output.join(), 'prompt');
      expect(console.submitText('answer\n'), true);
      expect(sockets.socket!.sent.last, utf8.encode('0:7:answer\n'));
      sockets.socket!.end();
      await tester.pump();
      expect(console.submitText('again\n'), false);
      expect(sockets.opens, 1);
      unawaited(subscription.cancel());
    },
  );

  check('wrong proxy identity is rejected before websocket opens', (
    tester,
  ) async {
    transport.proxyUser = 'other@pam';
    await container.read(consoleSessionProvider(node).notifier).open();
    expect(sockets.opens, 0);
    expect(
      container.read(consoleSessionProvider(node)).phase,
      ConsolePhase.failed,
    );
  });

  check(
    'durable attempt blocks duplicates; restart loads identity without execution',
    (tester) async {
      final run = await journal().reserve(node, script(), verification());
      await journal().verifySubmission(run, verification());
      final raw = prefs.values[UpstreamRunsController.key]!;
      expect(raw, isNot(contains('password')));
      await expectLater(
        journal().reserve(node, script(), verification()),
        throwsA(isA<ConnectionFailure>()),
      );
      container.invalidate(upstreamRunsProvider);
      await journal().load();
      expect(container.read(upstreamRunsProvider).records.single.id, run.id);
      expect(
        container
            .read(upstreamRunsProvider)
            .pendingOn(node.connectionId, node.node),
        true,
      );
      expect(transport.nodeProxies, 0);
      expect(sockets.opens, 0);
      await journal().acknowledge(run.id);
      expect(
        container.read(upstreamRunsProvider).records.single.reviewed,
        true,
      );
      final next = await journal().reserve(node, script(), verification());
      expect(next.id, isNot(run.id));
      expect(await journal().forgetConnection(node.connectionId), true);
      expect(
        UpstreamRunsController.decode(
          prefs.values[UpstreamRunsController.key]!,
        ),
        isEmpty,
      );
      await expectLater(
        journal().reserve(node, script(), verification()),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );

  for (final failure in ['write', 'readback']) {
    check('reservation $failure failure permits no submission', (tester) async {
      prefs.failWrites = failure == 'write';
      prefs.ignoreWrites = failure == 'readback';
      await expectLater(
        journal().reserve(node, script(), verification()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(container.read(upstreamRunsProvider).ready, false);
      expect(transport.nodeProxies, 0);
    });
  }

  check('corrupt/future journal is preserved and prevents installs', (
    tester,
  ) async {
    expect(container.read(upstreamRunsProvider).ready, false);
    await expectLater(
      journal().reserve(node, script(), verification()),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(
      prefs.values[UpstreamRunsController.key],
      '{"schemaVersion":5,"records":[]}',
    );
    expect(prefs.writes, 0);
  }, raw: '{"schemaVersion":5,"records":[]}');

  check('legacy attempts stay unknown and migrate without rewriting on load', (
    tester,
  ) async {
    final run = await journal().reserve(node, script(), verification());
    final row = run.toJson()
      ..remove('evidence')
      ..remove('exitCode');
    final legacy = jsonEncode({
      'schemaVersion': 1,
      'records': [row],
    });
    prefs.values[UpstreamRunsController.key] = legacy;
    container.invalidate(upstreamRunsProvider);
    await journal().load();
    expect(prefs.values[UpstreamRunsController.key], legacy);
    final restored = container.read(upstreamRunsProvider).records.single;
    expect(restored.evidence, UpstreamRunEvidence.reserved);
    expect(restored.exitCode, isNull);
    expect(restored.reviewed, false);
    await journal().acknowledge(run.id);
    final data = jsonDecode(prefs.values[UpstreamRunsController.key]!) as Map;
    expect(data['schemaVersion'], 4);
    expect(
      UpstreamRunsController.decode(jsonEncode(data)).single.reviewed,
      true,
    );
  });

  check(
    'shell evidence survives restart, remains monotonic and blocks replay',
    (tester) async {
      final run = await journal().reserve(node, script(), verification());
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.started,
      );
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.exited,
        exitCode: 22,
      );
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.started,
      );
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.exited,
        exitCode: 0,
      );
      container.invalidate(upstreamRunsProvider);
      await journal().load();
      final restored = container.read(upstreamRunsProvider).records.single;
      expect(restored.evidence, UpstreamRunEvidence.exited);
      expect(restored.exitCode, 22);
      expect(restored.reviewed, false);
      await expectLater(
        journal().reserve(node, script(), verification()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(sockets.opens, 0);
      await journal().acknowledge(run.id);
      expect(container.read(upstreamRunsProvider).records.single.exitCode, 22);
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.started,
      );
      expect(
        container.read(upstreamRunsProvider).records.single.reviewed,
        true,
      );
    },
  );

  check(
    'invalid exit evidence and changed connection cannot alter the record',
    (tester) async {
      final verified = verification();
      final run = await journal().reserve(node, script(), verified);
      final before = prefs.values[UpstreamRunsController.key];
      for (final code in [-1, 256]) {
        await expectLater(
          journal().observe(
            run.id,
            verified,
            UpstreamRunEvidence.exited,
            exitCode: code,
          ),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      await container.read(liveConnectionProvider.notifier).disconnect();
      await expectLater(
        journal().observe(run.id, verified, UpstreamRunEvidence.started),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(prefs.values[UpstreamRunsController.key], before);
    },
  );

  check('failed evidence readback preserves reservation and disables writes', (
    tester,
  ) async {
    final run = await journal().reserve(node, script(), verification());
    prefs.ignoreWrites = true;
    await expectLater(
      journal().observe(run.id, verification(), UpstreamRunEvidence.started),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(container.read(upstreamRunsProvider).ready, false);
    expect(container.read(upstreamRunsProvider).records.single.id, run.id);
    expect(
      UpstreamRunsController.decode(
        prefs.values[UpstreamRunsController.key]!,
      ).single.evidence,
      UpstreamRunEvidence.reserved,
    );
  });

  check('corrupt saved exit evidence is rejected and preserved', (
    tester,
  ) async {
    final run = await journal().reserve(node, script(), verification());
    for (final fields in [
      {'evidence': 'exited', 'exitCode': 256},
      {'evidence': 'exited', 'exitCode': '0'},
      {'evidence': 'started', 'exitCode': 0},
      {'evidence': 'installed', 'exitCode': null},
    ]) {
      final raw = jsonEncode({
        'schemaVersion': 2,
        'records': [
          {...run.toJson(), ...fields},
        ],
      });
      prefs.values[UpstreamRunsController.key] = raw;
      container.invalidate(upstreamRunsProvider);
      await journal().load();
      expect(container.read(upstreamRunsProvider).ready, false);
      expect(prefs.values[UpstreamRunsController.key], raw);
    }
  });

  check('late observations cannot recreate a forgotten connection record', (
    tester,
  ) async {
    final run = await journal().reserve(node, script(), verification());
    final verified = verification();
    expect(await journal().forgetConnection(node.connectionId), true);
    await journal().observe(
      run.id,
      verified,
      UpstreamRunEvidence.exited,
      exitCode: 0,
    );
    expect(container.read(upstreamRunsProvider).records, isEmpty);
    expect(
      UpstreamRunsController.decode(prefs.values[UpstreamRunsController.key]!),
      isEmpty,
    );
  });

  check(
    'explicit reconciliation recovers a missed exit without replay or review',
    (tester) async {
      final run = await journal().reserve(node, script(), verification());
      expect(run.resultVersion, 1);
      expect(resultOpens, 0);
      resultShell.status = jsonEncode({
        'id': run.id,
        'digest': run.resultDigest,
        'phase': 'exited',
        'exitCode': 7,
      });
      await journal().reconcile(run);
      final saved = container.read(upstreamRunsProvider).records.single;
      expect(saved.evidence, UpstreamRunEvidence.exited);
      expect(saved.exitCode, 7);
      expect(saved.reviewed, false);
      expect(resultOpens, 1);
      expect(resultShell.closed, true);
      expect(resultShell.commands.single, contains('os.O_NOFOLLOW'));
      expect(resultShell.commands.single, isNot(contains('curl')));
      await expectLater(
        journal().reserve(node, script(), verification()),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );

  check('mismatched receipt and certificate preserve unknown attempt', (
    tester,
  ) async {
    final run = await journal().reserve(node, script(), verification());
    resultShell.status = jsonEncode({
      'id': run.id,
      'digest': 'c' * 64,
      'phase': 'exited',
      'exitCode': 0,
    });
    await expectLater(
      journal().reconcile(run),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(
      container.read(upstreamRunsProvider).records.single.evidence,
      UpstreamRunEvidence.reserved,
    );
    final altered = UpstreamRun(
      id: run.id,
      target: run.target,
      slug: run.slug,
      source: run.source,
      fingerprint: 'c' * 64,
      at: run.at,
      resultVersion: 1,
    );
    await expectLater(
      journal().reconcile(altered),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(resultOpens, 1);
  });

  check('creation scripts cannot reserve an existing guest terminal', (
    tester,
  ) async {
    await expectLater(
      journal().reserve(
        ConsoleTarget(
          node.connectionId,
          'alpha',
          GuestKind.container,
          101,
          ConsoleMode.terminal,
        ),
        script(),
        verification(),
      ),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(prefs.writes, 0);
  });

  check(
    'pending structured installation blocks upstream, including post-reservation races',
    (tester) async {
      installs.raw = SecureInstallationStore.encode([installRecord()]);
      await expectLater(
        journal().reserve(node, script(), verification()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(prefs.writes, 0);
      installs.raw = null;
      final run = await journal().reserve(node, script(), verification());
      installs.raw = SecureInstallationStore.encode([
        installRecord(phase: InstallationPhase.reserved),
      ]);
      await expectLater(
        journal().verifySubmission(run, verification()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        container
            .read(upstreamRunsProvider)
            .pendingOn(node.connectionId, node.node),
        true,
      );
    },
  );

  check('pending guest creation blocks upstream on same node', (tester) async {
    creates.records = [
      ProvisionRecord(
        id: 'prov-${'b' * 32}',
        connectionId: node.connectionId,
        node: 'alpha',
        kind: ProvisionKind.lxc,
        vmid: 900,
        name: 'test',
        serverName: 'Lab',
        phase: OperationPhase.uncertain,
        submittedAt: catalogTime,
        fingerprint: verification().certificate.fingerprint,
        routes: [verification().activeUrl],
      ),
    ];
    await expectLater(
      journal().reserve(node, script(), verification()),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(prefs.writes, 0);
  });

  check(
    '50-record retention prunes oldest reviewed attempt, keeps unresolved work',
    (tester) async {
      final rows = [
        for (var i = 0; i < 50; i++)
          UpstreamRun(
            id: 'upstream-${i.toRadixString(16).padLeft(32, '0')}',
            target: ConsoleTarget.node(node.connectionId, 'beta'),
            slug: script().entry.slug,
            source: script().source,
            fingerprint: verification().certificate.fingerprint,
            at: catalogTime.add(Duration(minutes: i)),
            reviewed: i != 0,
          ).toJson(),
      ];
      prefs.values[UpstreamRunsController.key] = jsonEncode({
        'schemaVersion': 1,
        'records': rows,
      });
      container.invalidate(upstreamRunsProvider);
      await journal().load();
      await journal().reserve(node, script(), verification());
      final records = container.read(upstreamRunsProvider).records;
      expect(records, hasLength(50));
      expect(records.any((r) => r.id == rows[0]['id'] && !r.reviewed), true);
      expect(records.any((r) => r.id == rows[1]['id']), false);
    },
  );

  check(
    'generic UI confirms and sends once; disconnect retains pending review',
    (tester) async {
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const MaterialApp(
            home: Scaffold(
              body: SingleChildScrollView(
                child: UpstreamInstallPage(slug: 'victorialogs'),
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(transport.nodeProxies, 0);
      expect(find.text('Copy script'), findsOneWidget);
      await tester.tap(find.widgetWithText(FilledButton, 'Install'));
      await tester.pumpAndSettle();
      expect(find.textContaining('Node alpha'), findsOneWidget);
      expect(transport.nodeProxies, 0);
      await tester.tap(find.widgetWithText(FilledButton, 'Install').last);
      await tester.pump();
      await tester.pump();
      sockets.socket!.push(utf8.encode('OK'));
      await tester.pumpAndSettle();
      expect(container.read(upstreamRunsProvider).records, isEmpty);
      expect(
        sockets.socket!.sent.map(utf8.decode).where((s) => s.contains('curl')),
        isEmpty,
      );
      await readyShell(tester);
      expect(container.read(upstreamRunsProvider).records, hasLength(1));
      final input = sockets.socket!.sent
          .map(utf8.decode)
          .where((s) => s.contains('new-session'))
          .toList();
      expect(input, hasLength(1));
      expect(utf8.decode(sockets.socket!.sent.last), endsWith('\r'));
      expect(find.text('Starting installer'), findsOneWidget);
      sockets.socket!.push(utf8.encode('\r\n${sentMarker('STARTED')}\r\n'));
      await tester.pumpAndSettle();
      expect(find.text('Installer is running'), findsOneWidget);
      expect(find.text('I checked the result'), findsNothing);
      sockets.socket!.end();
      await tester.pumpAndSettle();
      expect(find.text('Installer connection lost'), findsOneWidget);
      expect(sockets.opens, 1);
      expect(find.text('Installation complete'), findsNothing);
    },
  );

  check('unresponsive shell creates no attempt and sends no installer', (
    tester,
  ) async {
    await showInstallPage(tester);
    await confirmInstall(tester);
    sockets.socket!.push(utf8.encode('OKlogin: '));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(minutes: 7, seconds: 1));
    await tester.pumpAndSettle();
    expect(
      find.textContaining('No installer command was sent'),
      findsOneWidget,
    );
    expect(container.read(upstreamRunsProvider).records, isEmpty);
    expect(prefs.writes, 0);
    expect(
      sockets.socket!.sent.map(utf8.decode).where((s) => s.contains('curl')),
      isEmpty,
    );
  });

  for (final exitCode in [0, 22]) {
    check('script exit $exitCode displays outcome without claiming installed', (
      tester,
    ) async {
      await showInstallPage(tester);
      await confirmInstall(tester);
      sockets.socket!.push(utf8.encode('OK'));
      await tester.pumpAndSettle();
      await readyShell(tester);
      sockets.socket!.push(utf8.encode('\r\n${sentMarker('STARTED')}\r\n'));
      await tester.pumpAndSettle();
      sockets.socket!.push(
        utf8.encode('\r\n${sentMarker('EXIT')}:$exitCode\r\n'),
      );
      await tester.pumpAndSettle();
      expect(
        find.text(
          exitCode == 0
              ? 'Script finished — check the result'
              : 'Installer reported an error',
        ),
        findsOneWidget,
      );
      expect(find.text('I checked the result'), findsOneWidget);
      expect(find.text('Installation complete'), findsNothing);
      expect(
        container.read(upstreamRunsProvider).records.single.reviewed,
        false,
      );
      // Closing the completed terminal does not erase the observed exit code.
      sockets.socket!.end();
      await tester.pumpAndSettle();
      expect(find.text('Previous install outcome unknown'), findsNothing);
      await tester.pumpWidget(const SizedBox());
      container.invalidate(upstreamRunsProvider);
      await journal().load();
      await showInstallPage(tester);
      expect(
        find.textContaining('script exited with code $exitCode'),
        findsOneWidget,
      );
      expect(
        container.read(upstreamRunsProvider).records.single.exitCode,
        exitCode,
      );
      expect(sockets.opens, 2);
      expect(find.text('Installation complete'), findsNothing);
    });
  }

  check(
    'saved result action recovers status without opening an interactive console',
    (tester) async {
      final run = await journal().reserve(node, script(), verification());
      resultShell.status = jsonEncode({
        'id': run.id,
        'digest': run.resultDigest,
        'phase': 'exited',
        'exitCode': 7,
      });
      await showInstallPage(tester);
      await tester.ensureVisible(find.text('Check saved result'));
      await tester.tap(find.text('Check saved result'));
      await tester.pumpAndSettle();
      expect(find.text('Installer reported an error'), findsOneWidget);
      expect(find.text('Check saved result'), findsNothing);
      expect(find.text('I checked the result'), findsOneWidget);
      expect(resultOpens, 1);
      expect(sockets.opens, 0);
      expect(
        container.read(upstreamRunsProvider).records.single.reviewed,
        false,
      );
    },
  );

  check('reopened review terminal shows fresh shell and never resends', (
    tester,
  ) async {
    final run = await journal().reserve(node, script(), verification());
    container.invalidate(upstreamRunsProvider);
    await journal().load();
    await showInstallPage(tester);
    expect(find.text('Previous install outcome unknown'), findsOneWidget);
    expect(
      find.textContaining('cannot restore the old output'),
      findsOneWidget,
    );
    await tester.ensureVisible(find.text('Open new terminal'));
    await tester.tap(find.text('Open new terminal'));
    await tester.pump();
    await tester.pump();
    sockets.socket!.push(utf8.encode('OKroot@node:# '));
    await tester.pumpAndSettle();
    expect(
      find.textContaining('This is a fresh shell session'),
      findsOneWidget,
    );
    expect(
      sockets.socket!.sent.map(utf8.decode).where((s) => s.contains('curl')),
      isEmpty,
    );
    expect(sockets.opens, 1);
    expect(container.read(upstreamRunsProvider).records.single.id, run.id);
    expect(container.read(upstreamRunsProvider).records.single.reviewed, false);
  });

  check('closing during shell readiness cancels launch without reservation', (
    tester,
  ) async {
    await showInstallPage(tester);
    await confirmInstall(tester);
    sockets.socket!.push(utf8.encode('OK'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Close terminal'));
    await tester.tap(find.text('Close terminal'));
    await tester.pumpAndSettle();
    expect(container.read(upstreamRunsProvider).records, isEmpty);
    expect(
      sockets.socket!.sent.map(utf8.decode).where((s) => s.contains('curl')),
      isEmpty,
    );
    expect(tester.takeException(), isNull);
  });

  check('saved-attempt recovery fits a narrow phone at 200 percent text', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(360, 900);
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = 2;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await journal().reserve(node, script(), verification());
    await showInstallPage(tester);
    await tester.ensureVisible(find.text('I checked the result'));
    await tester.pumpAndSettle();
    expect(find.text('Previous install outcome unknown'), findsOneWidget);
    expect(find.text('Open new terminal'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  check(
    'tmux attempt automatically reattaches after background and page recreation without installation replay',
    (tester) async {
      final run = await journal().reserve(
        node,
        script(),
        verification(),
        persistentTerminal: true,
      );
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.started,
      );
      Future<void> reattach() async {
        await tester.pump();
        await tester.pump();
        sockets.socket!.push(utf8.encode('OK'));
        await tester.pumpAndSettle();
        await readyShell(tester);
        sockets.socket!.push(
          utf8.encode(
            '\nPROXMIE_STARTED_${run.id.substring(9)}\nChoose resources: ',
          ),
        );
        await tester.pumpAndSettle();
        final sent = sockets.socket!.sent.map(utf8.decode).join();
        expect(sent, contains('attach-session -d -t =${run.sessionName}'));
        expect(sent, isNot(contains('new-session')));
        expect(sent, isNot(contains('curl')));
        expect(sent, isNot(contains('apt-get')));
      }

      await showInstallPage(tester);
      await reattach();
      expect(find.text('Installer is running'), findsOneWidget);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      await tester.pumpAndSettle();
      expect(sockets.socket!.closed, false);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
      await tester.pumpAndSettle();
      expect(sockets.socket!.closed, true);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      await reattach();
      expect(sockets.opens, 2);
      await tester.pumpWidget(const SizedBox());
      container.invalidate(upstreamRunsProvider);
      await journal().load();
      await showInstallPage(tester);
      await reattach();
      expect(sockets.opens, 3);
      final saved = container.read(upstreamRunsProvider).records.single;
      expect(saved.id, run.id);
      expect(saved.sessionName, run.sessionName);
      expect(saved.reviewed, false);
    },
  );

  check('missing saved tmux session does not create or replay it', (
    tester,
  ) async {
    final run = await journal().reserve(
      node,
      script(),
      verification(),
      persistentTerminal: true,
    );
    await showInstallPage(tester);
    sockets.socket!.push(utf8.encode('OK'));
    await tester.pumpAndSettle();
    await readyShell(tester);
    sockets.socket!.push(
      utf8.encode('\nPROXMIE_MISSING_${run.id.substring(9)}\n'),
    );
    await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds: 30));
    expect(sockets.opens, 1);
    expect(find.text('Installer connection lost'), findsOneWidget);
    final sent = sockets.socket!.sent.map(utf8.decode).join();
    expect(sent, isNot(contains('new-session')));
    expect(sent, isNot(contains('curl')));
    expect(container.read(upstreamRunsProvider).records.single.reviewed, false);
  });

  check('saved LXC tmux attaches through the node to the exact guest', (
    tester,
  ) async {
    final entry = script().entry;
    final addon = CommunityScript(
      id: entry.id,
      slug: entry.slug,
      name: entry.name,
      description: entry.description,
      target: ScriptTarget.guestAddon,
      status: entry.status,
      categories: entry.categories,
      platforms: ['pve'],
      executesOn: ['lxc'],
      architectures: [],
      source: Uri.parse(
        'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/tools/addon/foo.sh',
      ),
    );
    final target = ConsoleTarget(
      node.connectionId,
      node.node,
      GuestKind.container,
      101,
      ConsoleMode.terminal,
    );
    final run = await journal().reserve(
      target,
      UpstreamScript.fromEntry(addon)!,
      verification(),
      persistentTerminal: true,
    );
    await showInstallPage(tester);
    sockets.socket!.push(utf8.encode('OK'));
    await tester.pumpAndSettle();
    await readyShell(tester);
    final sent = sockets.socket!.sent.map(utf8.decode).join();
    expect(transport.nodeProxies, 1);
    expect(sent, contains('pct exec 101 -- bash -c'));
    expect(sent, contains(run.sessionName!));
    expect(sent, isNot(contains('curl')));
  });

  check(
    'visible tmux terminal observes saved completion without parsing screen text',
    (tester) async {
      final run = await journal().reserve(
        node,
        script(),
        verification(),
        persistentTerminal: true,
      );
      await showInstallPage(tester);
      sockets.socket!.push(utf8.encode('OK'));
      await tester.pumpAndSettle();
      await readyShell(tester);
      sockets.socket!.push(
        utf8.encode('\nPROXMIE_STARTED_${run.id.substring(9)}\n'),
      );
      await tester.pumpAndSettle();
      resultShell.status = jsonEncode({
        'id': run.id,
        'digest': run.resultDigest,
        'phase': 'exited',
        'exitCode': 7,
      });
      await tester.pump(const Duration(seconds: 11));
      await tester.pumpAndSettle();
      expect(find.text('Installer reported an error'), findsOneWidget);
      expect(container.read(upstreamRunsProvider).records.single.exitCode, 7);
      expect(sockets.opens, 1);
    },
  );

  check(
    'tmux identity is durable and older receipt identities remain unchanged',
    (tester) async {
      final run = await journal().reserve(
        node,
        script(),
        verification(),
        persistentTerminal: true,
      );
      final saved = UpstreamRunsController.decode(
        prefs.values[UpstreamRunsController.key]!,
      ).single;
      expect(saved.tmuxVersion, 1);
      expect(saved.sessionName, run.sessionName);
      expect(saved.resultDigest, run.resultDigest);
      final legacy = UpstreamRunsController.decode(
        jsonEncode({
          'schemaVersion': 3,
          'records': [run.toJson()],
        }),
      ).single;
      expect(legacy.tmuxVersion, 0);
      expect(legacy.sessionName, isNull);
      expect(legacy.resultDigest, isNot(run.resultDigest));
      final invalid = jsonEncode({
        'schemaVersion': 4,
        'records': [
          {...run.toJson(), 'tmuxVersion': 2},
        ],
      });
      expect(
        () => UpstreamRunsController.decode(invalid),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );

  check(
    'startup returns to the pending installer and preserves a user navigation route',
    (tester) async {
      final run = await journal().reserve(
        node,
        script(),
        verification(),
        persistentTerminal: true,
      );
      await journal().observe(
        run.id,
        verification(),
        UpstreamRunEvidence.started,
      );
      for (final initial in ['/home', '/settings']) {
        final router = GoRouter(
          initialLocation: initial,
          routes: [
            GoRoute(path: '/home', builder: (_, _) => const Text('Home')),
            GoRoute(
              path: '/settings',
              builder: (_, _) => const Text('Settings'),
            ),
            GoRoute(
              path: '/scripts/:slug/install',
              builder: (_, _) => const Text('Installer'),
            ),
          ],
        );
        await tester.pumpWidget(
          UncontrolledProviderScope(
            container: container,
            child: MaterialApp.router(
              routerConfig: router,
              builder: (_, child) => InstallerRecoveryMonitor(
                key: ValueKey(initial),
                router: router,
                child: child!,
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
        expect(
          router.routeInformationProvider.value.uri.path,
          initial == '/home' ? '/scripts/${run.slug}/install' : initial,
        );
        await tester.pumpWidget(const SizedBox());
        router.dispose();
      }
    },
  );

  check(
    'Enter sends CR and the keyboard button reopens a hidden Android keyboard',
    (tester) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      try {
        await showInstallPage(tester);
        await confirmInstall(tester);
        sockets.socket!.push(utf8.encode('OK'));
        await tester.pumpAndSettle();
        await readyShell(tester);
        await tester.ensureVisible(find.byKey(const Key('console-key-Enter')));
        await tester.tap(find.byKey(const Key('console-key-Enter')));
        expect(utf8.decode(sockets.socket!.sent.last), '0:1:\r');
        await tester.ensureVisible(
          find.byKey(const Key('console-key-Keyboard')),
        );
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('console-key-Keyboard')));
        await tester.pumpAndSettle();
        expect(tester.testTextInput.isVisible, true);
        tester.testTextInput.hide();
        await tester.pumpAndSettle();
        await tester.ensureVisible(
          find.byKey(const Key('console-key-Keyboard')),
        );
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('console-key-Keyboard')));
        await tester.pumpAndSettle();
        expect(tester.testTextInput.isVisible, true);
      } finally {
        debugDefaultTargetPlatformOverride = null;
      }
    },
  );

  check(
    'existing LXC requires user login before install and reuses its terminal',
    (tester) async {
      final catalog = fixtureCatalog();
      final original = catalog.entry('victorialogs')!;
      final addon = CommunityScript(
        id: original.id,
        slug: original.slug,
        name: original.name,
        description: original.description,
        target: ScriptTarget.guestAddon,
        status: UpstreamScriptStatus.development,
        categories: original.categories,
        platforms: ['pve'],
        executesOn: ['lxc'],
        architectures: [],
        source: Uri.parse(
          'https://github.com/community-scripts/DevScripts/blob/main/tools/addon/nebula-sync.sh',
        ),
      );
      final cache = ScriptCatalog(
        categories: catalog.categories,
        scripts: [addon],
        fetchedAt: DateTime.now(),
      );
      (container.read(catalogStoreProvider) as MemoryCatalogStore).raw =
          jsonEncode(cache.toJson());
      container.invalidate(scriptCatalogProvider);
      container.read(scriptCatalogProvider);
      await tester.pumpAndSettle();
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const MaterialApp(
            home: Scaffold(
              body: SingleChildScrollView(
                child: UpstreamInstallPage(slug: 'victorialogs'),
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byType(DropdownButtonFormField<bool>));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Existing LXC').last);
      await tester.pumpAndSettle();
      await tester.tap(find.byType(DropdownButtonFormField<int>));
      await tester.pumpAndSettle();
      await tester.tap(find.textContaining('101 · Garden').last);
      await tester.pumpAndSettle();
      expect(
        tester
            .widget<FilledButton>(find.widgetWithText(FilledButton, 'Install'))
            .onPressed,
        isNull,
      );
      await tester.tap(find.text('Open LXC terminal'));
      await tester.pump();
      await tester.pump();
      sockets.socket!.push(utf8.encode('OKguest login: '));
      await tester.pumpAndSettle();
      expect(prefs.writes, 0);
      expect(
        sockets.socket!.sent.where((b) => utf8.decode(b).startsWith('0:')),
        isEmpty,
      );
      final guest = ConsoleTarget(
        node.connectionId,
        'alpha',
        GuestKind.container,
        101,
        ConsoleMode.terminal,
      );
      container.read(consoleSessionProvider(guest).notifier).sendText('root\n');
      expect(sockets.socket!.sent.last, utf8.encode('0:5:root\n'));
      sockets.socket!.push(utf8.encode('root@guest:# '));
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.widgetWithText(FilledButton, 'Install'));
      await tester.tap(find.widgetWithText(FilledButton, 'Install'));
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(FilledButton, 'Install').last);
      await tester.pumpAndSettle();
      expect(container.read(upstreamRunsProvider).records, isEmpty);
      await readyShell(tester);
      expect(sockets.opens, 1);
      expect(transport.nodeProxies, 0);
      expect(container.read(upstreamRunsProvider).records.single.target, guest);
      expect(
        sockets.socket!.sent
            .map(utf8.decode)
            .where((s) => s.contains('new-session')),
        hasLength(1),
      );
    },
  );
}
