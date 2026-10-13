import 'dart:async';
import 'dart:convert';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'fixtures.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import '../connections/helpers.dart';
import '../operations/fixtures.dart';

final owner = fixtureConnection().id;
final other = 'server-${List.filled(32, 'c').join()}';
final epoch = DateTime.utc(2026, 10, 3, 10);
NoticeObservation observation(
  EventCode code,
  int seconds, {
  String source = 'connection',
}) => NoticeObservation(source, code, epoch.add(Duration(seconds: seconds)));
ObservationBatch batch(
  List<NoticeObservation> observations,
  int seconds, {
  String? connection,
  bool ready = true,
}) => ObservationBatch(
  connection ?? owner,
  epoch.add(Duration(seconds: seconds)),
  observations,
  operationsReady: ready,
);
NoticeObservation operation(EventCode code, int seconds) {
  final e = fixtureOperation();
  return NoticeObservation(
    'operation:${e.id}',
    code,
    epoch.add(Duration(seconds: seconds)),
    occurredAt: epoch.add(Duration(seconds: seconds)),
    scope: EventScope(
      node: e.target.node,
      kind: e.target.kind,
      guestId: e.target.id,
      action: e.action,
    ),
    evidence: switch (code) {
      EventCode.succeeded || EventCode.failed => EventEvidence.taskResult,
      EventCode.resolved => EventEvidence.userReview,
      _ => EventEvidence.appObservation,
    },
  );
}

class ObservationDriver extends Notifier<ObservationBatch?> {
  @override
  ObservationBatch? build() => null;
  void publish(ObservationBatch? value) => state = value;
}

final observationDriverProvider =
    NotifierProvider<ObservationDriver, ObservationBatch?>(
      ObservationDriver.new,
    );

void main() {
  test(
    'successful backup opt-in preserves the warning filter, mutes and quiet hours',
    () {
      const results = AlertPreferences(backupResults: true);
      expect(
        results.decide(EventCode.backupSucceeded, epoch),
        AlertDecision.allowed,
      );
      expect(
        results.decide(EventCode.connected, epoch),
        AlertDecision.belowSeverity,
      );
      expect(
        results.decide(EventCode.backupStarted, epoch),
        AlertDecision.belowSeverity,
      );
      expect(
        results.decide(EventCode.backupFailed, epoch),
        AlertDecision.allowed,
      );
      expect(
        results
            .copyWith(muted: {NoticeCategory.backups})
            .decide(EventCode.backupSucceeded, epoch),
        AlertDecision.categoryMuted,
      );
      expect(
        results
            .copyWith(quietHours: true)
            .decide(EventCode.backupSucceeded, DateTime(2026, 10, 3, 23)),
        AlertDecision.quietHours,
      );
      expect(
        results
            .copyWith(snoozedUntil: epoch.add(const Duration(hours: 1)))
            .decide(EventCode.backupSucceeded, epoch),
        AlertDecision.snoozed,
      );
    },
  );
  test(
    'schema 2 migrates without enabling backup results and schema 3 preserves the opt-in',
    () {
      final ledger = NotificationLedger(
        preferences: {owner: const AlertPreferences(backupResults: true)},
      );
      final roundTrip = SecureNotificationStore.decode(
        SecureNotificationStore.encode(ledger),
      );
      expect(roundTrip.preferences[owner]!.backupResults, true);
      final old =
          jsonDecode(SecureNotificationStore.encode(ledger))
              as Map<String, dynamic>;
      old['schemaVersion'] = 2;
      (old['preferences'][owner] as Map).remove('backupResults');
      expect(
        SecureNotificationStore.decode(
          jsonEncode(old),
        ).preferences[owner]!.backupResults,
        false,
      );
      final malformed =
          jsonDecode(SecureNotificationStore.encode(ledger))
              as Map<String, dynamic>;
      malformed['preferences'][owner]['backupResults'] = 'true';
      expect(
        () => SecureNotificationStore.decode(jsonEncode(malformed)),
        throwsA(isA<NotificationStorageFailure>()),
      );
    },
  );
  TestWidgetsFlutterBinding.ensureInitialized();
  test(
    'initial reads are silent; repeated, delayed and reordered observations converge',
    () {
      var ledger = mergeObservations(
        const NotificationLedger(),
        batch([observation(EventCode.connected, 0)], 0),
      );
      expect(ledger.events, isEmpty);
      final lost = batch([observation(EventCode.connectionFailed, 1)], 1);
      ledger = mergeObservations(ledger, lost);
      ledger = mergeObservations(ledger, lost);
      ledger = mergeObservations(
        ledger,
        batch([observation(EventCode.connected, 0)], 2),
      );
      expect(ledger.events, hasLength(1));
      expect(ledger.checkpoints.single.code, EventCode.connectionFailed);
      expect(ledger.events.single.occurredAt, isNull);
      ledger = SecureNotificationStore.decode(
        SecureNotificationStore.encode(ledger),
      );
      ledger = mergeObservations(ledger, lost);
      ledger = mergeObservations(
        ledger,
        batch([observation(EventCode.connected, 3)], 3),
      );
      expect(ledger.events, hasLength(2));
    },
  );
  test(
    'fallback route change creates one event without duplicate connection events',
    () {
      var ledger = mergeObservations(
        const NotificationLedger(),
        batch([
          observation(EventCode.connected, 0),
          observation(EventCode.primaryRoute, 0, source: 'route'),
        ], 0),
      );
      for (var i = 1; i < 4; i++) {
        ledger = mergeObservations(
          ledger,
          batch([
            observation(EventCode.connected, i),
            observation(EventCode.localRoute, i, source: 'route'),
          ], i),
        );
      }
      expect(ledger.events.single.code, EventCode.localRoute);
    },
  );
  test(
    'operations import as read baseline, later phases retain distinct evidence and timestamps',
    () {
      var ledger = mergeObservations(
        const NotificationLedger(),
        batch([operation(EventCode.accepted, 0)], 10),
      );
      expect(ledger.events.single.read, isTrue);
      expect(ledger.events.single.decision, AlertDecision.baseline);
      ledger = mergeObservations(
        ledger,
        batch([operation(EventCode.succeeded, 11)], 12),
      );
      ledger = mergeObservations(
        ledger,
        batch([operation(EventCode.running, 5)], 13),
      );
      ledger = mergeObservations(
        ledger,
        batch([operation(EventCode.succeeded, 11)], 14),
      );
      expect(ledger.events, hasLength(2));
      final e = ledger.events.first;
      expect(e.code, EventCode.succeeded);
      expect(e.evidence, EventEvidence.taskResult);
      expect(e.occurredAt, epoch.add(const Duration(seconds: 11)));
      expect(e.observedAt, epoch.add(const Duration(seconds: 12)));
      expect(ledger.checkpoints.single.code, EventCode.succeeded);
    },
  );
  test(
    'clearing or dismissing history retains checkpoints and does not resurrect old operations',
    () {
      var ledger = mergeObservations(
        const NotificationLedger(),
        batch([operation(EventCode.succeeded, 0)], 0),
      );
      ledger = ledger.copyWith(events: []);
      ledger = mergeObservations(
        ledger,
        batch([operation(EventCode.running, -1)], 1),
      );
      ledger = mergeObservations(
        ledger,
        batch([operation(EventCode.succeeded, 0)], 2),
      );
      expect(ledger.events, isEmpty);
    },
  );
  test('connection ownership and monitoring gaps remain explicit', () {
    var ledger = mergeObservations(
      const NotificationLedger(),
      batch([observation(EventCode.connected, 0)], 0),
    );
    ledger = mergeObservations(
      ledger,
      batch([observation(EventCode.disconnected, 1)], 1, connection: other),
    );
    ledger = mergeObservations(
      ledger,
      batch([observation(EventCode.connectionFailed, 300)], 300),
    );
    expect(ledger.events.single.connectionId, owner);
    expect(ledger.events.single.gap, isTrue);
    expect(ledger.checkpoints, hasLength(2));
  });
  test(
    'retention removes old events with a hard 200-event bound but preserves source checkpoints',
    () {
      var ledger = mergeObservations(
        const NotificationLedger(),
        batch([observation(EventCode.connected, 0)], 0),
      );
      for (var i = 1; i < 240; i++) {
        ledger = mergeObservations(
          ledger,
          batch([
            observation(
              i.isEven ? EventCode.connected : EventCode.disconnected,
              i,
            ),
          ], i),
        );
      }
      expect(ledger.events, hasLength(200));
      ledger = ledger
          .copyWith(
            preferences: {owner: const AlertPreferences(retentionDays: 7)},
          )
          .retained(epoch.add(const Duration(days: 8)));
      expect(ledger.events, isEmpty);
      expect(ledger.checkpoints, hasLength(1));
    },
  );
  test(
    'quiet hours span midnight, snooze expires and critical bypass is explicit',
    () {
      final quiet = const AlertPreferences(quietHours: true);
      expect(
        quiet.decide(EventCode.connectionFailed, DateTime(2026, 10, 3, 23)),
        AlertDecision.quietHours,
      );
      expect(
        quiet.decide(EventCode.connectionFailed, DateTime(2026, 10, 4, 6)),
        AlertDecision.quietHours,
      );
      expect(
        quiet.decide(EventCode.connectionFailed, DateTime(2026, 10, 4, 7)),
        AlertDecision.allowed,
      );
      final p = quiet.copyWith(
        snoozedUntil: epoch.add(const Duration(hours: 1)),
        maintenanceUntil: epoch.add(const Duration(minutes: 30)),
      );
      expect(
        p.decide(EventCode.certificateReview, epoch),
        AlertDecision.maintenance,
      );
      expect(
        p
            .copyWith(criticalBypass: true)
            .decide(EventCode.certificateReview, epoch),
        AlertDecision.allowed,
      );
      expect(
        p
            .copyWith(criticalBypass: true, muted: {NoticeCategory.connection})
            .decide(EventCode.certificateReview, epoch),
        AlertDecision.categoryMuted,
      );
      expect(
        const AlertPreferences().decide(EventCode.connected, epoch),
        AlertDecision.belowSeverity,
      );
      expect(
        p.decide(
          EventCode.connectionFailed,
          epoch.add(const Duration(minutes: 31)),
        ),
        AlertDecision.snoozed,
      );
      expect(
        p
            .copyWith(quietHours: false)
            .decide(
              EventCode.connectionFailed,
              epoch.add(const Duration(hours: 1)),
            ),
        AlertDecision.allowed,
      );
    },
  );
  test(
    'muted events remain in history and preferences round-trip per connection',
    () {
      var ledger = NotificationLedger(
        preferences: {
          owner: const AlertPreferences(
            muted: {NoticeCategory.connection},
            criticalBypass: true,
          ),
        },
      );
      ledger = mergeObservations(
        ledger,
        batch([observation(EventCode.connected, 0)], 0),
      );
      ledger = mergeObservations(
        ledger,
        batch([observation(EventCode.connectionFailed, 1)], 1),
      );
      final restored = SecureNotificationStore.decode(
        SecureNotificationStore.encode(ledger),
      );
      expect(restored.events.single.decision, AlertDecision.categoryMuted);
      expect(restored.preferences[owner]!.criticalBypass, isTrue);
      expect(restored.preferences[other], isNull);
    },
  );
  test(
    'schema rejects unsafe scopes, extra fields, future versions and duplicate identities',
    () {
      final ledger = mergeObservations(
        const NotificationLedger(),
        batch([operation(EventCode.succeeded, 0)], 0),
      );
      final raw = SecureNotificationStore.encode(ledger);
      for (final mutate in <void Function(Map<String, dynamic>)>[
        (m) => m['schemaVersion'] = 4,
        (m) => (m['events'][0]['scope'] as Map)['node'] = '../../secret',
        (m) =>
            (m['events'][0] as Map)['password'] = 'synthetic-sensitive-value',
        (m) => (m['events'] as List).add(m['events'][0]),
        (m) => m['events'][0]['code'] = 'invented',
        (m) => m['events'][0]['source'] = 'header:secret',
        (m) => m['events'][0]['evidence'] = 'appObservation',
        (m) => m['preferences'] = {
          owner: {'rawLog': 'do not retain'},
        },
      ]) {
        final json = jsonDecode(raw) as Map<String, dynamic>;
        mutate(json);
        expect(
          () => SecureNotificationStore.decode(jsonEncode(json)),
          throwsA(isA<NotificationStorageFailure>()),
        );
      }
      expect(raw, isNot(contains(fixtureOperation().taskId ?? 'UPID:')));
      expect(raw, isNot(contains(fixtureConnection().primary.url)));
      expect(raw, isNot(contains(fixtureToken().id)));
    },
  );
  test(
    'large node inventories retain operation checkpoints after history is cleared',
    () {
      var ledger = mergeObservations(
        const NotificationLedger(),
        batch([operation(EventCode.succeeded, 0)], 0),
      );
      ledger = ledger.copyWith(events: []);
      ledger = mergeObservations(
        ledger,
        batch([
          for (var i = 0; i < 300; i++)
            NoticeObservation(
              'node:node$i',
              EventCode.nodeOnline,
              epoch.add(const Duration(seconds: 1)),
              scope: EventScope(node: 'node$i'),
              evidence: EventEvidence.inventoryObservation,
            ),
        ], 1),
      );
      ledger = mergeObservations(
        ledger,
        batch([operation(EventCode.succeeded, 0)], 2),
      );
      expect(ledger.events, isEmpty);
      expect(ledger.checkpoints, hasLength(NotificationLedger.maxCheckpoints));
    },
  );

  group('history controller', () {
    late MemoryNotificationStore store;
    late ProviderContainer container;
    late NotificationHistoryController controller;
    late ObservationDriver driver;
    var now = epoch;
    Future<void> settle() => Future<void>.delayed(Duration.zero);
    setUp(() async {
      now = epoch;
      store = MemoryNotificationStore();
      container = ProviderContainer(
        overrides: [
          notificationStoreProvider.overrideWithValue(store),
          notificationClockProvider.overrideWithValue(() => now),
          notificationObservationsProvider.overrideWith(
            (ref) => ref.watch(observationDriverProvider),
          ),
        ],
      );
      controller = container.read(notificationHistoryProvider.notifier);
      driver = container.read(observationDriverProvider.notifier);
      await settle();
      controller.setVisible(true);
      driver.publish(batch([observation(EventCode.connected, 0)], 0));
      await settle();
    });
    tearDown(() => container.dispose());
    Future<void> loseConnection() async {
      now = epoch.add(const Duration(seconds: 1));
      driver.publish(batch([observation(EventCode.connectionFailed, 1)], 1));
      await settle();
    }

    test(
      'restores events, preferences and checkpoints in a fresh controller without duplicates',
      () async {
        await loseConnection();
        await controller.preferences(
          owner,
          const AlertPreferences(muted: {NoticeCategory.connection}),
        );
        container.dispose();
        container = ProviderContainer(
          overrides: [
            notificationStoreProvider.overrideWithValue(store),
            notificationClockProvider.overrideWithValue(() => now),
            notificationObservationsProvider.overrideWithValue(
              batch([observation(EventCode.connectionFailed, 1)], 2),
            ),
          ],
        );
        controller = container.read(notificationHistoryProvider.notifier);
        controller.setVisible(true);
        await settle();
        final state = container.read(notificationHistoryProvider);
        expect(state.ready, isTrue);
        expect(state.ledger.events, hasLength(1));
        expect(state.ledger.preferences[owner]!.muted, {
          NoticeCategory.connection,
        });
        expect(store.ledger.events, hasLength(1));
      },
    );
    test(
      'hidden collection pauses; resumed transitions disclose the observation gap',
      () async {
        final writes = store.writes;
        controller.setVisible(false);
        await loseConnection();
        expect(store.writes, writes);
        expect(store.ledger.events, isEmpty);
        controller.setVisible(true);
        await settle();
        expect(store.ledger.events.single.code, EventCode.connectionFailed);
        expect(store.ledger.events.single.gap, isTrue);
      },
    );
    test(
      'marking read, dismissal and clearing persist without replaying old records',
      () async {
        await loseConnection();
        final event = store.ledger.events.single;
        await controller.markRead(owner);
        expect(store.ledger.events.single.read, isTrue);
        await controller.dismiss(event.id);
        driver.publish(batch([observation(EventCode.connectionFailed, 2)], 2));
        await settle();
        expect(store.ledger.events, isEmpty);
        driver.publish(batch([observation(EventCode.connected, 3)], 3));
        await settle();
        expect(store.ledger.events, hasLength(1));
        await controller.clearHistory(owner);
        driver.publish(batch([observation(EventCode.connected, 4)], 4));
        await settle();
        expect(store.ledger.events, isEmpty);
        expect(store.ledger.checkpoints, isNotEmpty);
      },
    );
    test(
      'removal follows pending writes and rejects later observations for the removed owner',
      () async {
        await loseConnection();
        store.pendingSave = Completer<void>();
        final write = controller.preferences(
          owner,
          const AlertPreferences(quietHours: true),
        );
        await settle();
        final remove = controller.forgetConnection(owner);
        driver.publish(batch([observation(EventCode.connected, 2)], 2));
        store.pendingSave!.complete();
        expect(await write, isTrue);
        expect(await remove, isTrue);
        await settle();
        expect(store.ledger.events, isEmpty);
        expect(store.ledger.checkpoints, isEmpty);
        expect(store.ledger.preferences, isEmpty);
        expect(store.ledger.operationBaselines, isEmpty);
        driver.publish(batch([observation(EventCode.connectionFailed, 3)], 3));
        await settle();
        expect(store.ledger.events, isEmpty);
      },
    );
    test(
      'failed verification stops queued writes; retry reloads durable state',
      () async {
        await loseConnection();
        final durable = SecureNotificationStore.encode(store.ledger);
        store.pendingSave = Completer<void>();
        store.failSave = true;
        final first = controller.clearHistory(owner);
        await settle();
        final queued = controller.preferences(
          owner,
          const AlertPreferences(quietHours: true),
        );
        final writes = store.writes;
        store.pendingSave!.complete();
        expect(await first, isFalse);
        expect(await queued, isFalse);
        expect(store.writes, writes);
        expect(container.read(notificationHistoryProvider).failure, isTrue);
        expect(SecureNotificationStore.encode(store.ledger), durable);
        store.failSave = false;
        await controller.restore();
        expect(container.read(notificationHistoryProvider).ready, isTrue);
        expect(
          container.read(notificationHistoryProvider).ledger.events,
          hasLength(1),
        );
      },
    );
    test(
      'concurrent retry is single-flight and blocks writes until loading completes',
      () async {
        await loseConnection();
        store.pendingLoad = Completer<void>();
        final loads = store.loads;
        final first = controller.restore();
        final second = controller.restore();
        await settle();
        expect(store.loads, loads + 1);
        expect(await controller.clearHistory(owner), isFalse);
        store.pendingLoad!.complete();
        await Future.wait([first, second]);
        expect(
          container.read(notificationHistoryProvider).ledger.events,
          hasLength(1),
        );
      },
    );
    test('expired retention is durably pruned on restore', () async {
      await loseConnection();
      controller.setVisible(false);
      now = epoch.add(const Duration(days: 31));
      await controller.restore();
      expect(store.ledger.events, isEmpty);
      expect(store.ledger.checkpoints, isNotEmpty);
    });
    test(
      'unreadable history fails safely, preserving storage and allowing a later retry',
      () async {
        await loseConnection();
        final durable = SecureNotificationStore.encode(store.ledger);
        store.failLoad = true;
        await controller.restore();
        expect(container.read(notificationHistoryProvider).failure, isTrue);
        expect(await controller.clearHistory(owner), isFalse);
        expect(await controller.forgetConnection(owner), isFalse);
        expect(SecureNotificationStore.encode(store.ledger), durable);
        store.failLoad = false;
        await controller.restore();
        expect(container.read(notificationHistoryProvider).ready, isTrue);
      },
    );
  });
  group('secure persistence', () {
    final values = <String, String>{};
    bool discard = false;
    setUp(() {
      values.clear();
      discard = false;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            (call) async {
              final args = call.arguments as Map, key = args['key'] as String;
              if (call.method == 'read') return values[key];
              if (call.method == 'write') {
                if (!discard) values[key] = args['value'] as String;
                return null;
              }
              throw UnsupportedError(call.method);
            },
          );
    });
    tearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            null,
          ),
    );
    test(
      'write/read verification and journal separation survive a fresh store instance',
      () async {
        final journal = SecureOperationStore.encode([fixtureOperation()]);
        values[SecureOperationStore.key] = journal;
        final store = SecureNotificationStore();
        final ledger = mergeObservations(
          const NotificationLedger(),
          batch([operation(EventCode.succeeded, 0)], 0),
        );
        await store.save(ledger);
        expect((await SecureNotificationStore().load()).events, hasLength(1));
        expect(values[SecureOperationStore.key], journal);
        discard = true;
        await expectLater(
          store.save(const NotificationLedger()),
          throwsA(isA<NotificationStorageFailure>()),
        );
        expect((await store.load()).events, hasLength(1));
      },
    );
    test('corrupt and newer records are preserved without reset', () async {
      final store = SecureNotificationStore();
      for (final raw in ['broken', '{"schemaVersion":4}']) {
        values[SecureNotificationStore.key] = raw;
        await expectLater(
          store.load(),
          throwsA(
            isA<NotificationStorageFailure>().having(
              (e) => e.problem,
              'storage problem',
              raw == 'broken'
                  ? NotificationStorageProblem.corrupt
                  : NotificationStorageProblem.newer,
            ),
          ),
        );
        expect(values[SecureNotificationStore.key], raw);
        await expectLater(
          store.save(const NotificationLedger()),
          throwsA(
            isA<NotificationStorageFailure>().having(
              (e) => e.problem,
              'storage problem',
              raw == 'broken'
                  ? NotificationStorageProblem.corrupt
                  : NotificationStorageProblem.newer,
            ),
          ),
        );
        expect(values[SecureNotificationStore.key], raw);
      }
    });
  });
}
