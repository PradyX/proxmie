import 'package:proxmie/features/health/domain/health_policy.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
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

NotificationLedger fixturePhaseEightHistory() {
  final connection = fixtureConnection();
  final now = DateTime.utc(2026, 10, 3, 11);
  var ledger = fixtureNotificationHistory().copyWith(
    preferences: {
      connection.id: const AlertPreferences(
        health: HealthPolicy(storagePressure: true, resourcePressure: true),
      ),
    },
  );
  final source = 'backup:${List.filled(64, 'b').join()}';
  ledger = mergeObservations(
    ledger,
    ObservationBatch(connection.id, now, [
      NoticeObservation(
        source,
        EventCode.backupStarted,
        now,
        evidence: EventEvidence.backupTask,
        initialEvent: true,
        occurredAt: now.subtract(const Duration(minutes: 2)),
        scope: const EventScope(node: 'alpha', guestId: 100),
      ),
    ]),
  );
  final end = now.add(const Duration(minutes: 1));
  return mergeObservations(
    ledger,
    ObservationBatch(connection.id, end, [
      NoticeObservation(
        source,
        EventCode.backupWarning,
        end,
        evidence: EventEvidence.backupTask,
        occurredAt: end,
        scope: const EventScope(
          node: 'alpha',
          guestId: 100,
          durationSeconds: 180,
        ),
      ),
      NoticeObservation(
        'backup:${List.filled(64, 'c').join()}',
        EventCode.backupUnknown,
        end,
        evidence: EventEvidence.backupTask,
        initialEvent: true,
        gap: true,
        scope: const EventScope(node: 'alpha'),
      ),
    ]),
  );
}

/// Developer/UI fixtures suppress transport collection without adding product mode.
class PreviewBackupObserver extends BackupObserver {
  @override
  BackupObserverState build() => BackupObserverState(
    connectionId: fixtureConnection().id,
    sourceUrl: fixtureConnection().primary.url,
    checkedAt: DateTime.utc(2026, 10, 3, 12),
    fresh: true,
  );
  @override
  void setVisible(bool visible) {}
}
