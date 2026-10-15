import 'dart:async';
import 'dart:convert';
import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/brief/application/service_discovery.dart';
import 'package:proxmie/features/brief/application/service_links.dart';
import 'package:proxmie/features/brief/data/guest_network_transport.dart';
import 'package:proxmie/features/brief/data/service_probe.dart';
import 'package:proxmie/features/brief/domain/service_discovery.dart';
import 'package:proxmie/features/brief/presentation/service_discovery_section.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../scripts/fixtures.dart';

class NetworkFixture extends InventoryFixtureTransport
    implements GuestNetworkTransport {
  NetworkFixture() {
    data = [
      for (final row in resourceFixture())
        {
          ...row,
          if (row['id'] == 'qemu/100') 'name': 'adguard-100',
          if (row['id'] == 'lxc/101') 'status': 'running',
        },
    ];
  }
  final requested = <int>[];
  final interfaces = <int, Object?>{};
  bool agentMissing = false;
  @override
  Future<Object?> guestInterfaces(
    ServerAddress address,
    RequestAuthentication authentication,
    CertificateDetails certificate,
    CancelToken cancellation,
    LiveGuest guest,
  ) async {
    requested.add(guest.id);
    if (interfaces.containsKey(guest.id)) return interfaces[guest.id];
    if (guest.id == 100) {
      if (agentMissing) {
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'Guest agent unavailable.',
        );
      }
      return {
        'result': [
          {
            'name': 'eth0',
            'ip-addresses': [
              {'ip-address': '192.0.2.10'},
            ],
          },
        ],
      };
    }
    return [
      {'name': 'eth0', 'inet': '192.0.2.11/24'},
    ];
  }
}

class ProbeFixture implements ServiceProbe {
  final calls = <(String, int)>[];
  final openPorts = {8096};
  final unverifiedHosts = <String>{};
  final schemes = <String, String>{};
  String scheme = 'http';
  Completer<void>? gate;
  int active = 0, maxActive = 0;
  @override
  Future<ServiceEndpoint?> probe(
    String host,
    int port,
    CancelToken cancellation,
  ) async {
    calls.add((host, port));
    active++;
    if (active > maxActive) maxActive = active;
    try {
      if (gate != null) await gate!.future;
      if (cancellation.isCancelled) return null;
      return openPorts.contains(port)
          ? ServiceEndpoint(
              host,
              port,
              schemes[host] ?? scheme,
              verified: !unverifiedHosts.contains(host),
            )
          : null;
    } finally {
      active--;
    }
  }
}

void main() {
  test(
    'actual guest address shapes filter non-routable and malformed addresses',
    () {
      expect(
        guestAddresses([
          {
            'name': 'eth0',
            'inet': '192.0.2.10/24',
            'inet6': 'fd7a::123/64',
            'ip-addresses': [
              {'ip-address': '192.0.2.10'},
              {'ip-address': '127.0.0.9'},
              {'ip-address': '0.0.0.0'},
              {'ip-address': '224.0.0.1'},
              {'ip-address': '169.254.1.3'},
              {'ip-address': 'fe80::1'},
              {'ip-address': '::1'},
              {'ip-address': '::ffff:127.0.0.1'},
              {'ip-address': 'bad.example;id'},
            ],
          },
          {'name': 'lo', 'inet': '192.0.2.5'},
        ]),
        ['192.0.2.10', 'fd7a::123'],
      );
      expect(
        guestAddresses({
          'result': [
            {
              'name': 'eth0',
              'ip-addresses': [
                {'ip-address': '192.0.2.20'},
              ],
            },
          ],
        }),
        ['192.0.2.20'],
      );
      expect(guestAddresses({'result': 'invalid'}), isEmpty);
    },
  );

  late ProviderContainer container;
  late NetworkFixture transport;
  late ProbeFixture probe;
  late MemoryCatalogStore cache;
  Future<void> boot(WidgetTester tester) async {
    transport = NetworkFixture();
    probe = ProbeFixture();
    final data = upstreamFixture();
    (data['scripts'] as List).firstWhere(
      (row) => row['slug'] == 'adguard',
    )['description'] = 'Web UI: http://example.invalid:23456/setup';
    cache = MemoryCatalogStore()
      ..raw = jsonEncode(
        CatalogParser.fromPage(fixturePage(data: data), catalogTime).toJson(),
      );
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
        inventoryRefreshPolicyProvider.overrideWithValue(
          const RefreshPolicy(
            interval: Duration(seconds: 30),
            freshFor: Duration(days: 1),
          ),
        ),
        serviceProbeProvider.overrideWithValue(probe),
        catalogStoreProvider.overrideWithValue(cache),
        companionPrefProvider.overrideWithValue(CatalogPrefStore()),
      ],
    );
    container.read(companionProvider);
    await container.read(liveConnectionProvider.notifier).restore();
    container
        .read(liveInventoryProvider.notifier)
        .setMonitoring(Object(), true);
    container.listen(serviceDiscoveryProvider, (_, _) {});
    await tester.pump();
    await tester.pump();
    expect(container.read(liveInventoryProvider).fresh, true);
  }

  void check(String name, Future<void> Function(WidgetTester) body) =>
      testWidgets(name, (tester) async {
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
    'all running guests use cached labels and port hints without catalog fetch',
    (tester) async {
      final before = cache.raw;
      await container.read(serviceDiscoveryProvider.notifier).start();
      final state = container.read(serviceDiscoveryProvider);
      expect(transport.requested.toSet(), {100, 101});
      expect(state.results, hasLength(2));
      expect(
        state.results.firstWhere((r) => r.guest.id == 100).label,
        'AdGuard Home',
      );
      expect(probe.calls, contains(('192.0.2.10', 23456)));
      expect(
        probe.calls.every((c) => {'192.0.2.10', '192.0.2.11'}.contains(c.$1)),
        true,
      );
      expect(state.checked, state.total);
      expect(state.busy, false);
      expect(cache.raw, before);
      expect(container.exists(scriptCatalogProvider), false);
    },
  );

  check('missing guest agent remains explicit while other guests are checked', (
    tester,
  ) async {
    transport.agentMissing = true;
    await container.read(serviceDiscoveryProvider.notifier).start();
    final state = container.read(serviceDiscoveryProvider);
    expect(state.notes.single, contains('Guest agent unavailable'));
    expect(state.results.single.guest.id, 101);
  });

  void multipleAddresses() {
    transport.interfaces[100] = {
      'result': [
        {
          'name': 'eth0',
          'ip-addresses': [
            {'ip-address': '100.109.94.127'},
            {'ip-address': '192.168.1.78'},
            {'ip-address': 'fd7a:115c:a1e0::3c01:5e7f'},
          ],
        },
      ],
    };
  }

  check('one guest service groups its IPv4 and IPv6 addresses', (tester) async {
    multipleAddresses();
    await container.read(serviceDiscoveryProvider.notifier).start();
    final results = container.read(serviceDiscoveryProvider).results;
    expect(results, hasLength(2));
    final service = results.singleWhere((result) => result.guest.id == 100);
    expect(service.endpoints.map((endpoint) => endpoint.host), [
      '100.109.94.127',
      '192.168.1.78',
      'fd7a:115c:a1e0::3c01:5e7f',
    ]);
  });

  check('different guest ports remain separate services', (tester) async {
    multipleAddresses();
    probe.openPorts.add(8080);
    await container.read(serviceDiscoveryProvider.notifier).start();
    final results = container.read(serviceDiscoveryProvider).results;
    expect(results, hasLength(4));
    final services = results.where((result) => result.guest.id == 100);
    expect(services.map((service) => service.endpoint.port).toSet(), {
      8080,
      8096,
    });
    expect(services.every((service) => service.endpoints.length == 3), true);
  });

  check('different schemes on one guest port remain separate', (tester) async {
    multipleAddresses();
    probe.schemes['192.168.1.78'] = 'https';
    await container.read(serviceDiscoveryProvider.notifier).start();
    final services = container
        .read(serviceDiscoveryProvider)
        .results
        .where((result) => result.guest.id == 100);
    expect(services, hasLength(2));
    expect(services.map((service) => service.endpoint.scheme).toSet(), {
      'http',
      'https',
    });
  });

  for (final (host, scheme, unverified) in [
    ('fd7a:115c:a1e0::3c01:5e7f', 'http', false),
    ('100.109.94.127', 'https', true),
  ]) {
    check('grouped result reviews and saves $host with its TLS status', (
      tester,
    ) async {
      multipleAddresses();
      probe.scheme = scheme;
      if (unverified) probe.unverifiedHosts.add(host);
      await container.read(serviceDiscoveryProvider.notifier).start();
      final service = container
          .read(serviceDiscoveryProvider)
          .results
          .singleWhere((result) => result.guest.id == 100);
      expect(service.endpoint.verified, true);
      if (unverified) expect(service.endpoint.host, '192.168.1.78');
      tester.view.physicalSize = const Size(320, 900);
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const MaterialApp(
            home: Scaffold(
              body: SingleChildScrollView(child: ServiceDiscoverySection()),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('AdGuard Home'), findsOneWidget);
      expect(find.byTooltip('Review service'), findsNWidgets(2));
      expect(find.textContaining('Other addresses: 2'), findsOneWidget);
      await tester.ensureVisible(find.byTooltip('Review service').first);
      await tester.tap(find.byTooltip('Review service').first);
      await tester.pumpAndSettle();
      final selector = find.byKey(const Key('service-discovered-address'));
      await tester.ensureVisible(selector);
      await tester.tap(selector);
      await tester.pumpAndSettle();
      await tester.tap(find.text(host).last);
      await tester.pumpAndSettle();
      final location = host.contains(':') ? '[$host]' : host;
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-url')))
            .controller!
            .text,
        location,
      );
      expect(find.text('$scheme://$location:8096'), findsOneWidget);
      expect(
        find.byKey(const Key('service-discovered-address-warning')),
        unverified ? findsOneWidget : findsNothing,
      );
      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.byKey(const Key('service-link-submit')));
      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();
      expect(
        container.read(serviceLinksProvider).single.url,
        '$scheme://$location:8096',
      );
      expect(tester.takeException(), isNull);
    });
  }

  check('disconnect cancels bounded probes and discards late results', (
    tester,
  ) async {
    probe.gate = Completer<void>();
    final scanning = container.read(serviceDiscoveryProvider.notifier).start();
    await tester.pump();
    await tester.pump();
    expect(probe.calls, hasLength(ServiceDiscoveryController.concurrency));
    expect(probe.maxActive, ServiceDiscoveryController.concurrency);
    await container.read(liveConnectionProvider.notifier).disconnect();
    probe.gate!.complete();
    await scanning;
    expect(container.read(serviceDiscoveryProvider).results, isEmpty);
    expect(container.read(serviceDiscoveryProvider).busy, false);
    expect(probe.calls, hasLength(ServiceDiscoveryController.concurrency));
  });

  check('stop retains partial results and an explicit retry uses a new scan', (
    tester,
  ) async {
    probe.gate = Completer<void>();
    final scanning = container.read(serviceDiscoveryProvider.notifier).start();
    await tester.pump();
    await tester.pump();
    container.read(serviceDiscoveryProvider.notifier).cancel();
    probe.gate!.complete();
    await scanning;
    expect(
      container.read(serviceDiscoveryProvider).message,
      contains('partial'),
    );
    probe.gate = null;
    await container.read(serviceDiscoveryProvider.notifier).start();
    expect(container.read(serviceDiscoveryProvider).results, hasLength(2));
  });

  check(
    'review fills the actual service IP and port and fits large phone text',
    (tester) async {
      await container.read(serviceDiscoveryProvider.notifier).start();
      tester.view.physicalSize = const Size(390, 1000);
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const MaterialApp(
            home: Scaffold(
              body: SingleChildScrollView(child: ServiceDiscoverySection()),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.byTooltip('Review service').first);
      await tester.tap(find.byTooltip('Review service').first);
      await tester.pumpAndSettle();
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-name')))
            .controller!
            .text,
        'AdGuard Home',
      );
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-url')))
            .controller!
            .text,
        '192.0.2.10',
      );
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-port')))
            .controller!
            .text,
        '8096',
      );
      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Custom name',
      );
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-url')))
            .controller!
            .text,
        '192.0.2.10',
      );
      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.byKey(const Key('service-link-submit')));
      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();
      final saved = container.read(serviceLinksProvider).single;
      expect(saved.label, 'Custom name');
      expect(saved.url, 'http://192.0.2.10:8096');
      expect(tester.takeException(), isNull);
    },
  );
}
