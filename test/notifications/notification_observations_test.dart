import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../operations/fixtures.dart';

class FixedConnection extends LiveConnectionController {
  FixedConnection(this.value);
  final LiveConnectionState value;
  @override
  LiveConnectionState build() => value;
}

class FixedInventory extends LiveInventoryController {
  FixedInventory(this.value);
  final LiveInventoryState value;
  @override
  LiveInventoryState build() => value;
}

class FixedOperations extends OperationController {
  FixedOperations(this.value);
  final OperationsState value;
  @override
  OperationsState build() => value;
}

void main() {
  final saved = fixtureConnection();
  final now = DateTime.utc(2026, 10, 3, 12);
  ConnectionVerification verification({String? route, bool audited = true}) =>
      ConnectionVerification(
        version: '9.2.3',
        release: '9.2',
        activeUrl: route ?? saved.primary.url,
        certificate: fixtureCertificate,
        checkedAt: now,
        permissions: audited
            ? {
                '/': {'Sys.Audit', 'VM.Audit'},
              }
            : {},
      );
  final snapshot = ResourceParser().parse(
    resourceFixture(),
    connectionId: saved.id,
    sourceUrl: saved.primary.url,
    checkedAt: now,
  );
  ObservationBatch? read({
    LiveConnectionState? live,
    LiveInventoryState? inventory,
    OperationsState operations = const OperationsState(ready: true),
  }) {
    final container = ProviderContainer(
      overrides: [
        liveConnectionProvider.overrideWith(
          () => FixedConnection(
            live ??
                LiveConnectionState(
                  saved: saved,
                  phase: LivePhase.connected,
                  verification: verification(),
                ),
          ),
        ),
        liveInventoryProvider.overrideWith(
          () => FixedInventory(
            inventory ?? LiveInventoryState(snapshot: snapshot, fresh: true),
          ),
        ),
        operationsProvider.overrideWith(() => FixedOperations(operations)),
        notificationClockProvider.overrideWithValue(() => now),
      ],
    );
    addTearDown(container.dispose);
    return container.read(notificationObservationsProvider);
  }

  test(
    'reads only existing verified observations, without guest-state or backup collection',
    () {
      final batch = read()!;
      expect(batch.connectionId, saved.id);
      expect(batch.operationsReady, isTrue);
      final nodes = batch.observations.where(
        (o) => o.source.startsWith('node:'),
      );
      expect(
        nodes,
        hasLength(
          snapshot.nodes.where((n) => n.status.name != 'unknown').length,
        ),
      );
      expect(
        nodes.every((o) => o.evidence == EventEvidence.inventoryObservation),
        isTrue,
      );
      expect(nodes.every((o) => o.occurredAt == null), isTrue);
      expect(
        batch.observations.any(
          (o) =>
              o.source.startsWith('guest:') || o.source.startsWith('backup:'),
        ),
        isFalse,
      );
      expect(batch.observations.first.code, EventCode.connected);
    },
  );
  test(
    'stale, unowned or previous-route inventory cannot report node transitions',
    () {
      for (final inventory in [
        LiveInventoryState(snapshot: snapshot, fresh: false),
        LiveInventoryState(
          snapshot: ResourceParser().parse(
            resourceFixture(),
            connectionId: 'server-${List.filled(32, 'f').join()}',
            sourceUrl: saved.primary.url,
            checkedAt: now,
          ),
          fresh: true,
        ),
        LiveInventoryState(
          snapshot: ResourceParser().parse(
            resourceFixture(),
            connectionId: saved.id,
            sourceUrl: saved.localBackup!.url,
            checkedAt: now,
          ),
          fresh: true,
        ),
      ]) {
        expect(
          read(
            inventory: inventory,
          )!.observations.where((o) => o.source.startsWith('node:')),
          isEmpty,
        );
      }
    },
  );
  test(
    'busy or removed profiles have no batch; disconnect retains only safe app and owned task state',
    () {
      expect(
        read(
          live: LiveConnectionState(saved: saved, phase: LivePhase.connecting),
        ),
        isNull,
      );
      expect(read(live: const LiveConnectionState()), isNull);
      final batch = read(
        live: LiveConnectionState(saved: saved, phase: LivePhase.disconnected),
      )!;
      expect(
        batch.observations.any((o) => o.source.startsWith('node:')),
        isFalse,
      );
      expect(batch.observations.first.code, EventCode.disconnected);
    },
  );
  test(
    'missing permissions remain explicit without copying responses into event metadata',
    () {
      final batch = read(
        live: LiveConnectionState(
          saved: saved,
          phase: LivePhase.connected,
          verification: verification(audited: false),
        ),
      )!;
      expect(
        batch.observations.singleWhere((o) => o.source == 'audit').code,
        EventCode.auditLimited,
      );
    },
  );
  test(
    'task completion and explicit review have distinct evidence and recorded times',
    () {
      for (final phase in [
        OperationPhase.succeeded,
        OperationPhase.resolved,
        OperationPhase.uncertain,
      ]) {
        final entry = fixtureOperation(phase: phase);
        final batch = read(
          operations: OperationsState(
            ready: true,
            entries: [
              entry,
              GuestOperation(
                id: 'op-${List.filled(32, 'e').join()}',
                target: GuestTarget(
                  'server-${List.filled(32, 'e').join()}',
                  entry.target.node,
                  entry.target.kind,
                  entry.target.id,
                ),
                guestName: entry.guestName,
                serverName: entry.serverName,
                action: entry.action,
                phase: entry.phase,
                submittedAt: entry.submittedAt,
                fingerprint: entry.fingerprint,
                routes: entry.routes,
              ),
            ],
          ),
        )!;
        final tasks = batch.observations.where(
          (o) => o.source.startsWith('operation:'),
        );
        expect(tasks, hasLength(1));
        expect(tasks.single.evidence, switch (phase) {
          OperationPhase.succeeded => EventEvidence.taskResult,
          OperationPhase.resolved => EventEvidence.userReview,
          _ => EventEvidence.appObservation,
        });
        expect(tasks.single.occurredAt, entry.checkedAt ?? entry.submittedAt);
        expect(tasks.single.scope.guestRoute, '/guests/vm-100');
      }
    },
  );
}
