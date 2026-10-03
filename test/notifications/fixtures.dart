import 'dart:async';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import '../connections/helpers.dart';
import '../operations/fixtures.dart';

NotificationLedger fixtureNotificationHistory() {
  final connection = fixtureConnection();
  final operation = fixtureOperation();
  final start = DateTime.utc(2026, 10, 3, 9);
  var ledger = mergeObservations(
    NotificationLedger(
      preferences: {
        connection.id: const AlertPreferences(
          muted: {NoticeCategory.resources},
        ),
      },
    ),
    ObservationBatch(connection.id, start, [
      NoticeObservation('connection', EventCode.connected, start),
      NoticeObservation('audit', EventCode.auditAvailable, start),
      NoticeObservation('inventory', EventCode.inventoryAvailable, start),
    ], operationsReady: true),
  );
  final later = start.add(const Duration(minutes: 10));
  ledger = mergeObservations(
    ledger,
    ObservationBatch(connection.id, later, [
      NoticeObservation('connection', EventCode.connectionFailed, later),
      NoticeObservation('audit', EventCode.auditLimited, later),
      NoticeObservation('inventory', EventCode.inventoryFailed, later),
      NoticeObservation(
        'operation:${operation.id}',
        EventCode.succeeded,
        later,
        occurredAt: start.add(const Duration(minutes: 8)),
        evidence: EventEvidence.taskResult,
        scope: EventScope(
          node: operation.target.node,
          kind: operation.target.kind,
          guestId: operation.target.id,
          action: operation.action,
        ),
      ),
    ]),
  );
  final recovered = later.add(const Duration(minutes: 1));
  return mergeObservations(
    ledger,
    ObservationBatch(connection.id, recovered, [
      NoticeObservation('connection', EventCode.connected, recovered),
    ]),
  );
}

class MemoryNotificationStore implements NotificationStore {
  NotificationLedger ledger = const NotificationLedger();
  bool failLoad = false, failSave = false;
  NotificationStorageProblem loadProblem = NotificationStorageProblem.access;
  int writes = 0, loads = 0;
  Completer<void>? pendingLoad;
  Completer<void>? pendingSave;
  @override
  Future<NotificationLedger> load() async {
    loads++;
    if (pendingLoad != null) await pendingLoad!.future;
    if (failLoad) throw NotificationStorageFailure(loadProblem);
    return SecureNotificationStore.decode(
      SecureNotificationStore.encode(ledger),
    );
  }

  @override
  Future<void> save(NotificationLedger value) async {
    writes++;
    if (pendingSave != null) await pendingSave!.future;
    if (failSave) throw const NotificationStorageFailure();
    ledger = SecureNotificationStore.decode(
      SecureNotificationStore.encode(value),
    );
  }
}
