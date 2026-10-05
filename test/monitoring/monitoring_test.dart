import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart'
    show companionPrefProvider;
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/monitoring/application/observer_controllers.dart';
import 'package:proxmie/features/monitoring/data/observer_client.dart';
import 'package:proxmie/features/monitoring/domain/observer_models.dart';
import 'package:proxmie/features/monitoring/presentation/observer_monitoring_page.dart';

import '../connections/helpers.dart';

class MemoryPrefStore implements CompanionPrefStore {
  MemoryPrefStore([Map<String, String>? seed]) : values = {...?seed};
  final Map<String, String> values;
  @override
  Future<String?> load(String key) async => values[key];
  @override
  Future<void> save(String key, String value) async => values[key] = value;
}

class FixedConnection extends LiveConnectionController {
  FixedConnection(this.value);
  final LiveConnectionState value;
  @override
  LiveConnectionState build() => value;
}

class FakeObserverTransport implements ObserverTransport {
  FakeObserverTransport(this.responder);
  final Future<Object?> Function(Uri url, String token) responder;
  Uri? lastUrl;
  String? lastToken;
  @override
  Future<Object?> readStatus(Uri url, String token) {
    lastUrl = url;
    lastToken = token;
    return responder(url, token);
  }
}

final saved = fixtureConnection();
final other = SavedConnection(
  id: 'server-${List.filled(32, 'b').join()}',
  name: 'Other server',
  primary: ServerAddress.parse('https://other.example:8006'),
  kind: AddressKind.other,
  localBackup: ServerAddress.parse('https://backup.example:8006'),
  tokenId: fixtureToken().id,
  primaryFingerprint: fixturePin,
);

const observerToken = 'status-token-0123456789';
const observerUrl = 'http://192.168.1.7:8791';

String configPrefKey(String connectionId) =>
    'proxmie.observer.config.v1.$connectionId';

Map<String, Object?> statusPayload({
  bool healthy = true,
  List<Map<String, Object?>> uncovered = const [],
  List<Object?> events = const [
    {
      'at': '2026-10-05T09:12:00Z',
      'message': 'Backup finished OK · vzdump 100',
    },
  ],
}) => {
  'version': '1.0.0',
  'healthy': healthy,
  'last_poll_at': '2026-10-05T09:13:00Z',
  'last_success_at': '2026-10-05T09:13:00Z',
  'last_error': healthy ? null : 'upstream timeout',
  'consecutive_failures': healthy ? 0 : 3,
  'nodes': ['pve1'],
  'uncovered_nodes': uncovered,
  'pending_deliveries': 0,
  'recent_events': events,
};

ProviderContainer containerFor(
  MemoryPrefStore store,
  ObserverTransport transport, {
  SavedConnection? connection,
}) {
  final container = ProviderContainer(
    overrides: [
      companionPrefProvider.overrideWithValue(store),
      observerTransportProvider.overrideWithValue(transport),
      liveConnectionProvider.overrideWith(
        () => FixedConnection(
          LiveConnectionState(
            saved: connection ?? saved,
            phase: LivePhase.connected,
          ),
        ),
      ),
    ],
  );
  addTearDown(container.dispose);
  container.read(observerConfigProvider);
  return container;
}

Future<void> settle() async {
  for (var i = 0; i < 8; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  group('observer config', () {
    test('accepts http(s) hosts including raw LAN addresses', () {
      for (final url in [
        'https://observer.example:8791',
        'http://192.168.1.7:8791',
        'http://observer.lan',
      ]) {
        final config = ObserverConfig.parse(url: url, token: observerToken);
        expect(config, isNotNull, reason: url);
        expect(config!.url, url);
        expect(config.token, observerToken);
      }
    });

    test('rejects addresses and tokens the observer cannot accept', () {
      for (final (url, token) in [
        ('ftp://observer.lan', observerToken),
        ('http://localhost', observerToken),
        ('https://host with space.lan', observerToken),
        ('https://ok.lan/\u0000', observerToken),
        ('https://ok.lan', 'too-short'),
        ('https://ok.lan', 'has\ncontrol-characters-here'),
      ]) {
        expect(
          ObserverConfig.parse(url: url, token: token),
          isNull,
          reason: '$url / $token',
        );
      }
    });

    test('fromMap keeps the stored values', () {
      final config = ObserverConfig(url: observerUrl, token: observerToken);
      final restored = ObserverConfig.fromMap(config.toMap());
      expect(restored!.url, observerUrl);
      expect(restored.token, observerToken);
      expect(ObserverConfig.fromMap('nope'), isNull);
      expect(
        ObserverConfig.fromMap({'url': observerUrl, 'token': 'short'}),
        isNull,
      );
    });

    test('statusUri always ends at /status', () {
      expect(
        ObserverConfig.parse(
          url: observerUrl,
          token: observerToken,
        )!.statusUri.toString(),
        '$observerUrl/status',
      );
      expect(
        ObserverConfig.parse(
          url: '$observerUrl/',
          token: observerToken,
        )!.statusUri.toString(),
        '$observerUrl/status',
      );
      expect(
        ObserverConfig.parse(
          url: '$observerUrl/status',
          token: observerToken,
        )!.statusUri.toString(),
        '$observerUrl/status',
      );
      expect(
        ObserverConfig.parse(
          url: 'https://observer.lan/proxmie',
          token: observerToken,
        )!.statusUri.toString(),
        'https://observer.lan/proxmie/status',
      );
    });
  });

  group('observer status parsing', () {
    test('reads a full report', () {
      final status = ObserverStatus.fromMap(statusPayload());
      expect(status, isNotNull);
      expect(status!.healthy, isTrue);
      expect(status.nodes, ['pve1']);
      expect(status.coversEveryNode, isTrue);
      expect(status.consecutiveFailures, 0);
      expect(
        status.recentEvents.single.message,
        contains('Backup finished OK'),
      );
      expect(status.recentEvents.single.at, isNotNull);
      expect(status.version, '1.0.0');
    });

    test('keeps coverage gaps and failures explicit', () {
      final status = ObserverStatus.fromMap(
        statusPayload(
          healthy: false,
          uncovered: [
            {'node': 'pve2', 'error': 'permission denied'},
          ],
        ),
      )!;
      expect(status.healthy, isFalse);
      expect(status.coversEveryNode, isFalse);
      expect(status.uncoveredNodes.single.node, 'pve2');
      expect(status.lastError, 'upstream timeout');
      expect(status.consecutiveFailures, 3);
    });

    test('rejects a structurally broken report instead of inventing one', () {
      expect(ObserverStatus.fromMap('nope'), isNull);
      expect(
        ObserverStatus.fromMap({
          'nodes': [],
          'uncovered_nodes': [],
          'recent_events': [],
        }),
        isNull,
      );
      expect(
        ObserverStatus.fromMap(statusPayload()..['healthy'] = 'yes'),
        isNull,
      );
      expect(
        ObserverStatus.fromMap(statusPayload()..['nodes'] = 'pve1'),
        isNull,
      );
      expect(
        ObserverStatus.fromMap(
          statusPayload(
            uncovered: [
              {'node': '', 'error': 'x'},
            ],
          ),
        ),
        isNull,
      );
    });

    test('skips malformed events and unknown optionals', () {
      final status = ObserverStatus.fromMap(
        statusPayload(
          events: [
            {'message': 'good event'},
            {'message': ''},
            'not-a-map',
            {'at': '2026-10-05T09:12:00Z'},
          ],
        ),
      )!;
      expect(status.recentEvents.length, 1);
      expect(status.recentEvents.single.message, 'good event');
      expect(status.recentEvents.single.at, isNull);
      expect(status.version, '1.0.0');
    });
  });

  group('observer client', () {
    test(
      'returns a parsed status and passes the token to the transport',
      () async {
        final transport = FakeObserverTransport(
          (url, token) async => statusPayload(),
        );
        final client = ObserverClient(transport);
        final status = await client.fetch(
          ObserverConfig(url: observerUrl, token: observerToken),
        );
        expect(status.healthy, isTrue);
        expect(transport.lastUrl.toString(), '$observerUrl/status');
        expect(transport.lastToken, observerToken);
      },
    );

    test(
      'a broken reply becomes a malformed failure, never an empty success',
      () async {
        final client = ObserverClient(
          FakeObserverTransport((url, token) async => 'not-a-report'),
        );
        await expectLater(
          client.fetch(ObserverConfig(url: observerUrl, token: observerToken)),
          throwsA(
            isA<ObserverFailure>().having(
              (failure) => failure.kind,
              'kind',
              ObserverFailureKind.malformed,
            ),
          ),
        );
      },
    );

    test(
      'transport failures keep their kind and phrase themselves honestly',
      () async {
        final client = ObserverClient(
          FakeObserverTransport(
            (url, token) async => throw const ObserverFailure(
              ObserverFailureKind.unauthorized,
              'status 401',
            ),
          ),
        );
        try {
          await client.fetch(
            ObserverConfig(url: observerUrl, token: observerToken),
          );
          fail('expected a failure');
        } on ObserverFailure catch (error) {
          expect(error.kind, ObserverFailureKind.unauthorized);
          expect(error.userMessage, contains('refused the status token'));
          expect(error.userMessage, isNot(contains(observerToken)));
        }
      },
    );
  });

  group('observer controllers', () {
    test('config saves, reloads and never crosses connections', () async {
      final store = MemoryPrefStore();
      final container = containerFor(
        store,
        FakeObserverTransport((url, token) async => statusPayload()),
      );
      final savedOk = await container
          .read(observerConfigProvider.notifier)
          .save(url: observerUrl, token: observerToken);
      expect(savedOk, isTrue);

      final restored = containerFor(
        store,
        FakeObserverTransport((url, token) async => statusPayload()),
      );
      await settle();
      expect(restored.read(observerConfigProvider)!.url, observerUrl);

      final elsewhere = containerFor(
        store,
        FakeObserverTransport((url, token) async => statusPayload()),
        connection: other,
      );
      await settle();
      expect(
        elsewhere.read(observerConfigProvider),
        isNull,
        reason: 'another connection never sees this observer',
      );
    });

    test('an invalid save changes nothing', () async {
      final store = MemoryPrefStore();
      final container = containerFor(
        store,
        FakeObserverTransport((url, token) async => statusPayload()),
      );
      final savedOk = await container
          .read(observerConfigProvider.notifier)
          .save(url: 'http://localhost', token: 'short');
      expect(savedOk, isFalse);
      expect(container.read(observerConfigProvider), isNull);
      expect(store.values[configPrefKey(saved.id)], isNull);
    });

    test('clear forgets the config locally', () async {
      final store = MemoryPrefStore();
      final container = containerFor(
        store,
        FakeObserverTransport((url, token) async => statusPayload()),
      );
      await container
          .read(observerConfigProvider.notifier)
          .save(url: observerUrl, token: observerToken);
      await container.read(observerConfigProvider.notifier).clear();
      expect(container.read(observerConfigProvider), isNull);
      final raw = await StringListPref(
        store: store,
        key: configPrefKey(saved.id),
      ).load();
      expect(raw, isEmpty);
    });

    test('refresh reports success, failure and the no-config case', () async {
      var payload = statusPayload();
      final transport = FakeObserverTransport((url, token) async => payload);
      final container = containerFor(MemoryPrefStore(), transport);
      await settle();

      await container.read(observerStatusProvider.notifier).refresh();
      expect(
        container.read(observerStatusProvider).failure,
        contains('No observer is configured'),
      );

      await container
          .read(observerConfigProvider.notifier)
          .save(url: observerUrl, token: observerToken);
      await container.read(observerStatusProvider.notifier).refresh();
      final success = container.read(observerStatusProvider);
      expect(success.failure, isNull);
      expect(success.status!.healthy, isTrue);

      payload = Map<String, Object?>.from(statusPayload(healthy: false));
      await container.read(observerStatusProvider.notifier).refresh();
      final reported = container.read(observerStatusProvider);
      expect(reported.status!.healthy, isFalse);
      expect(
        reported.failure,
        isNull,
        reason: 'an unhealthy observer is a result, not a read failure',
      );
    });

    test(
      'a reconnecting app never shows another connection’s status',
      () async {
        final transport = FakeObserverTransport(
          (url, token) async => statusPayload(),
        );
        final container = containerFor(
          MemoryPrefStore({
            configPrefKey(saved.id): jsonEncode({
              'schemaVersion': 1,
              'values': [
                jsonEncode(
                  ObserverConfig(
                    url: observerUrl,
                    token: observerToken,
                  ).toMap(),
                ),
              ],
            }),
          }),
          transport,
        );
        await settle();
        await container.read(observerStatusProvider.notifier).refresh();
        expect(container.read(observerStatusProvider).status, isNotNull);

        final otherContainer = containerFor(
          MemoryPrefStore(),
          transport,
          connection: other,
        );
        await settle();
        expect(
          otherContainer.read(observerStatusProvider).status,
          isNull,
          reason: 'status belongs to the connection that read it',
        );
      },
    );
  });

  group('monitoring page', () {
    Widget harness(MemoryPrefStore store, ObserverTransport transport) =>
        ProviderScope(
          overrides: [
            companionPrefProvider.overrideWithValue(store),
            observerTransportProvider.overrideWithValue(transport),
            liveConnectionProvider.overrideWith(
              () => FixedConnection(
                LiveConnectionState(saved: saved, phase: LivePhase.connected),
              ),
            ),
          ],
          child: const MaterialApp(
            home: Scaffold(
              body: SingleChildScrollView(child: ObserverMonitoringPage()),
            ),
          ),
        );

    testWidgets('configures an observer and shows the first report', (
      tester,
    ) async {
      final store = MemoryPrefStore();
      final transport = FakeObserverTransport(
        (url, token) async => statusPayload(),
      );
      await tester.pumpWidget(harness(store, transport));
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('observer-url')), findsOneWidget);
      await tester.tap(find.text('Save and check'));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('observer-form-error')), findsOneWidget);

      await tester.enterText(
        find.byKey(const Key('observer-url')),
        observerUrl,
      );
      await tester.enterText(
        find.byKey(const Key('observer-token')),
        observerToken,
      );
      await tester.tap(find.text('Save and check'));
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('observer-form-error')), findsNothing);
      expect(find.text('Observer healthy'), findsOneWidget);
      expect(
        find.textContaining('Coverage: every visible node was read'),
        findsOneWidget,
      );
      expect(find.textContaining('Backup finished OK'), findsOneWidget);
      expect(find.text('Remove from this device'), findsOneWidget);
    });

    testWidgets('a failed read keeps its honesty', (tester) async {
      final store = MemoryPrefStore({
        configPrefKey(saved.id): jsonEncode({
          'schemaVersion': 1,
          'values': [
            jsonEncode(
              ObserverConfig(url: observerUrl, token: observerToken).toMap(),
            ),
          ],
        }),
      });
      final transport = FakeObserverTransport(
        (url, token) async => throw const ObserverFailure(
          ObserverFailureKind.unreachable,
          'connection refused',
        ),
      );
      await tester.pumpWidget(harness(store, transport));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Check now'));
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('observer-failure')), findsOneWidget);
      expect(
        find.textContaining('Could not reach the observer'),
        findsOneWidget,
      );
      expect(find.text('Observer healthy'), findsNothing);
      expect(
        find.textContaining('says nothing about your lab'),
        findsOneWidget,
      );
    });
  });
}
