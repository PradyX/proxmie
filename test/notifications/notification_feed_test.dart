import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'fixtures.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/notifications/application/notification_feed.dart';
import 'package:proxmie/features/notifications/domain/companion_notice.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../operations/fixtures.dart';

class TestConnection extends LiveConnectionController {
  TestConnection(this.initial);
  final LiveConnectionState initial;
  @override
  LiveConnectionState build() => initial;
  void update(LiveConnectionState value) => state = value;
}

class TestInventory extends LiveInventoryController {
  TestInventory(this.initial);
  final LiveInventoryState initial;
  @override
  LiveInventoryState build() => initial;
  void update(LiveInventoryState value) => state = value;
}

class TestOperations extends OperationController {
  TestOperations(this.initial);
  final OperationsState initial;
  @override
  OperationsState build() => initial;
}

void main() {
  final saved = fixtureConnection();
  final verification = ConnectionVerification(
    version: '9.2.3',
    release: '9.2',
    permissions: {
      '/': {'VM.Audit', 'Sys.Audit'},
    },
    checkedAt: DateTime.utc(2026),
    activeUrl: saved.primary.url,
    certificate: fixtureCertificate,
  );
  final connected = LiveConnectionState(
    saved: saved,
    phase: LivePhase.connected,
    verification: verification,
  );
  final snapshot = ResourceParser().parse(
    resourceFixture(),
    connectionId: saved.id,
    sourceUrl: saved.primary.url,
    checkedAt: DateTime.utc(2026),
  );

  ProviderContainer create({
    LiveConnectionState? live,
    LiveInventoryState? inventory,
    OperationsState? operations,
  }) => ProviderContainer(
    overrides: [
      notificationStoreProvider.overrideWithValue(MemoryNotificationStore()),
      liveConnectionProvider.overrideWith(
        () => TestConnection(live ?? connected),
      ),
      liveInventoryProvider.overrideWith(
        () => TestInventory(inventory ?? const LiveInventoryState()),
      ),
      operationsProvider.overrideWith(
        () => TestOperations(operations ?? const OperationsState(ready: true)),
      ),
    ],
  );

  test(
    'offline observations require a fresh read from the active verified route',
    () {
      final container = create(
        inventory: LiveInventoryState(snapshot: snapshot, fresh: true),
      );
      addTearDown(container.dispose);
      expect(
        container.read(notificationFeedProvider).attention.single.id,
        'offline-nodes',
      );
      final controller =
          container.read(liveInventoryProvider.notifier) as TestInventory;
      controller.update(LiveInventoryState(snapshot: snapshot));
      expect(
        container.read(notificationFeedProvider).attention.map((n) => n.id),
        ['stale-inventory'],
      );
      controller.update(
        LiveInventoryState(
          snapshot: ResourceParser().parse(
            resourceFixture(),
            connectionId: 'another-server',
            sourceUrl: saved.primary.url,
            checkedAt: DateTime.utc(2026),
          ),
          fresh: true,
        ),
      );
      expect(container.read(notificationFeedProvider).attention, isEmpty);
      controller.update(
        LiveInventoryState(
          snapshot: ResourceParser().parse(
            resourceFixture(),
            connectionId: saved.id,
            sourceUrl: 'https://different.example:8006',
            checkedAt: DateTime.utc(2026),
          ),
          fresh: true,
        ),
      );
      expect(container.read(notificationFeedProvider).attention, isEmpty);
    },
  );

  test(
    'disconnection deduplicates read failures and never reports cached offline nodes as current',
    () {
      const failure = ConnectionFailure(
        ConnectionProblem.unreachable,
        'Reconnect to your server.',
      );
      final container = create(
        live: LiveConnectionState(
          saved: saved,
          phase: LivePhase.failed,
          failure: failure,
        ),
        inventory: LiveInventoryState(snapshot: snapshot, failure: failure),
      );
      addTearDown(container.dispose);
      expect(
        container.read(notificationFeedProvider).attention.map((n) => n.id),
        ['connection'],
      );
    },
  );

  test(
    'unknown, failed, accepted, reviewed and completed task outcomes remain distinct',
    () {
      final entries = [
        for (final phase in [
          OperationPhase.uncertain,
          OperationPhase.failed,
          OperationPhase.accepted,
          OperationPhase.resolved,
          OperationPhase.succeeded,
        ])
          fixtureOperation(phase: phase),
      ];
      final other = GuestOperation(
        id: 'other',
        target: const GuestTarget('other-server', 'alpha', GuestKind.vm, 100),
        guestName: 'Hidden other-server name',
        serverName: 'Other',
        action: GuestAction.start,
        phase: OperationPhase.succeeded,
        submittedAt: DateTime.utc(2026),
        fingerprint: fixturePin,
        routes: [],
      );
      final container = create(
        operations: OperationsState(ready: true, entries: [...entries, other]),
      );
      addTearDown(container.dispose);
      final feed = container.read(notificationFeedProvider);
      expect(feed.attention.single.detail, contains('Outcome unknown'));
      expect(feed.attention.single.message, contains('will not resubmit'));
      expect(feed.updates, hasLength(4));
      expect(
        feed.updates.where((n) => n.tone == NoticeTone.success),
        hasLength(1),
      );
      expect(
        feed.updates.firstWhere((n) => n.detail!.endsWith('Accepted')).message,
        contains('has not completed'),
      );
      expect(
        feed.updates.firstWhere((n) => n.detail!.endsWith('Reviewed')).message,
        contains('does not verify'),
      );
      expect(
        feed.updates.map((n) => n.title),
        isNot(contains('Hidden other-server name')),
      );
      (container.read(liveConnectionProvider.notifier) as TestConnection)
          .update(const LiveConnectionState());
      expect(container.read(notificationFeedProvider).updates, isEmpty);
      expect(container.read(notificationFeedProvider).attention, isEmpty);
    },
  );

  test(
    'verified fallback, missing audit grants and journal failure use the owning app state',
    () {
      final fallback = ConnectionVerification(
        version: verification.version,
        release: verification.release,
        permissions: const {},
        checkedAt: verification.checkedAt,
        activeUrl: saved.localBackup!.url,
        certificate: verification.certificate,
      );
      final container = create(
        live: LiveConnectionState(
          saved: saved,
          phase: LivePhase.connected,
          verification: fallback,
        ),
        operations: const OperationsState(
          failure: ConnectionFailure(
            ConnectionProblem.storage,
            'The journal could not be read.',
          ),
        ),
      );
      addTearDown(container.dispose);
      final feed = container.read(notificationFeedProvider);
      expect(feed.updates.single.id, 'local-route');
      expect(feed.attention.map((n) => n.id), [
        'audit-access',
        'operation-journal',
      ]);
      expect(feed.loadingJournal, isFalse);
    },
  );
}
