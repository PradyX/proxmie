import '../notifications/fixtures.dart' show fixtureNotificationHistory;
import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/health/application/health_observations.dart';
import 'package:proxmie/features/health/domain/health_policy.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../storage/backup_task_parser_test.dart' show backupEpoch;

LiveInventory inventory(
  int minutes, {
  double? cpu = .95,
  String state = 'running',
}) {
  final rows = resourceFixture().where((r) => r['node'] == 'alpha').toList();
  rows.first['cpu'] = cpu;
  rows.firstWhere((r) => r['type'] == 'qemu')['status'] = state;
  return ResourceParser().parse(
    rows,
    connectionId: fixtureConnection().id,
    sourceUrl: fixtureConnection().primary.url,
    checkedAt: backupEpoch.add(Duration(minutes: minutes)),
  );
}

NotificationLedger collect(
  NotificationLedger ledger,
  int minutes,
  HealthPolicy policy, {
  double? cpu = .95,
  String state = 'running',
}) {
  final snapshot = inventory(minutes, cpu: cpu, state: state);
  return mergeObservations(
    ledger,
    ObservationBatch(
      snapshot.connectionId,
      snapshot.checkedAt,
      healthObservations(snapshot, policy, ledger),
    ),
  );
}

void main() {
  test('thresholds and guest state observations default off', () {
    final observations = healthObservations(
      inventory(0),
      const HealthPolicy(),
      const NotificationLedger(),
    );
    expect(
      observations.any(
        (o) => o.source.startsWith('cpu:') || o.source.startsWith('guest:'),
      ),
      false,
    );
  });
  test(
    'distinct sustained reads survive persistence, recover with hysteresis and cooldown',
    () {
      const policy = HealthPolicy(resourcePressure: true, samples: 3);
      var ledger = collect(const NotificationLedger(), 0, policy);
      ledger = collect(ledger, 0, policy);
      expect(ledger.events, isEmpty);
      ledger = collect(ledger, 1, policy);
      ledger = SecureNotificationStore.decode(
        SecureNotificationStore.encode(ledger),
      );
      ledger = collect(ledger, 2, policy);
      expect(
        ledger.events.where((e) => e.code == EventCode.cpuPressure),
        hasLength(1),
      );
      for (var i = 3; i <= 5; i++) {
        ledger = collect(ledger, i, policy, cpu: .85);
      }
      expect(
        ledger.events.where((e) => e.code == EventCode.cpuNormal),
        isEmpty,
      );
      for (var i = 6; i <= 8; i++) {
        ledger = collect(ledger, i, policy, cpu: .79);
      }
      final recovery = ledger.events.firstWhere(
        (e) => e.code == EventCode.cpuNormal,
      );
      expect(recovery.decision, AlertDecision.cooldown);
      for (var i = 9; i <= 11; i++) {
        ledger = collect(ledger, i, policy);
      }
      expect(
        ledger.events.where((e) => e.code == EventCode.cpuPressure),
        hasLength(2),
      );
      expect(ledger.events.first.decision, AlertDecision.cooldown);
    },
  );
  test('missing metrics and long observation gaps break confirmation', () {
    const policy = HealthPolicy(resourcePressure: true, samples: 3);
    var ledger = collect(const NotificationLedger(), 0, policy);
    ledger = collect(ledger, 1, policy, cpu: null);
    ledger = collect(ledger, 2, policy);
    ledger = collect(ledger, 7, policy);
    ledger = collect(ledger, 8, policy);
    expect(
      ledger.events.where((e) => e.code == EventCode.cpuPressure),
      isEmpty,
    );
    ledger = collect(ledger, 9, policy);
    expect(
      ledger.events.where((e) => e.code == EventCode.cpuPressure),
      hasLength(1),
    );
  });
  test(
    'only selected guest changes alert and a missing guest does not become stopped',
    () {
      const policy = HealthPolicy(stateGuests: {'vm-100'}, samples: 2);
      var ledger = collect(const NotificationLedger(), 0, policy, cpu: .2);
      ledger = collect(ledger, 1, policy, state: 'stopped');
      expect(ledger.events, isEmpty);
      ledger = collect(ledger, 2, policy, state: 'stopped');
      final event = ledger.events.single;
      expect(event.code, EventCode.guestStopped);
      expect(event.scope.guestRoute, '/guests/vm-100');
      expect(
        SecureNotificationStore.decode(
          SecureNotificationStore.encode(ledger),
        ).events.single.id,
        event.id,
      );
    },
  );
  test('schema 1 migrates and schema 2 policy rejects invalid values', () {
    final encoded =
        jsonDecode(
              SecureNotificationStore.encode(
                const NotificationLedger(preferences: {}),
              ),
            )
            as Map<String, dynamic>;
    encoded['schemaVersion'] = 1;
    final legacyPopulated = jsonDecode(
      SecureNotificationStore.encode(fixtureNotificationHistory()),
    );
    legacyPopulated['schemaVersion'] = 1;
    for (final event in legacyPopulated['events']) {
      event['scope'].remove('storage');
      event['scope'].remove('durationSeconds');
    }
    for (final c in legacyPopulated['checkpoints']) {
      c.remove('candidate');
      c.remove('samples');
      c.remove('lastEventAt');
    }
    for (final prefs in legacyPopulated['preferences'].values) {
      prefs.remove('health');
      prefs.remove('backupResults');
    }
    final migrated = SecureNotificationStore.decode(
      jsonEncode(legacyPopulated),
    );
    expect(
      migrated.events.map((e) => e.id),
      fixtureNotificationHistory().events.map((e) => e.id),
    );
    expect(migrated.preferences.values.single.health.resourcePressure, false);
    expect(
      SecureNotificationStore.decode(
        SecureNotificationStore.encode(migrated),
      ).events.length,
      5,
    );
    final old = SecureNotificationStore.decode(jsonEncode(encoded));
    expect(jsonDecode(SecureNotificationStore.encode(old))['schemaVersion'], 3);
    final ledger = NotificationLedger(
      preferences: {
        fixtureConnection().id: const AlertPreferences(
          health: HealthPolicy(
            storagePressure: true,
            protectedGuests: {'vm-100'},
          ),
        ),
      },
    );
    final raw = SecureNotificationStore.encode(ledger);
    expect(
      SecureNotificationStore.decode(
        raw,
      ).preferences.values.single.health.protectedGuests,
      {'vm-100'},
    );
    final bad = jsonDecode(raw);
    bad['preferences'][fixtureConnection().id]['health']['samples'] = 0;
    expect(
      () => SecureNotificationStore.decode(jsonEncode(bad)),
      throwsA(isA<NotificationStorageFailure>()),
    );
  });
  test(
    'backup age requires audited complete history and preserves ambiguity',
    () {
      final snapshot = inventory(0);
      const prefs = AlertPreferences(
        health: HealthPolicy(protectedGuests: {'vm-100'}),
      );
      final complete = [
        BackupCoverage(
          node: 'alpha',
          from: backupEpoch.subtract(const Duration(days: 8)),
          through: backupEpoch,
          complete: true,
        ),
      ];
      EventCode code(
        List<ObservedBackup> tasks,
        List<BackupCoverage> coverage,
      ) => backupAgeObservations(
        snapshot,
        prefs,
        tasks,
        coverage,
        backupEpoch,
      ).single.code;
      expect(code([], []), EventCode.backupAgeUnknown);
      expect(code([], complete), EventCode.backupOverdue);
      final success = ObservedBackup(
        taskId: 'synthetic',
        node: 'alpha',
        guestId: 100,
        startedAt: backupEpoch.subtract(const Duration(hours: 1)),
        endedAt: backupEpoch.subtract(const Duration(minutes: 30)),
        result: ObservedBackupResult.succeeded,
        verified: true,
      );
      expect(code([success], complete), EventCode.backupRecent);
      final multi = ObservedBackup(
        taskId: 'synthetic',
        node: 'alpha',
        startedAt: backupEpoch,
        result: ObservedBackupResult.succeeded,
        verified: true,
      );
      expect(code([multi], complete), EventCode.backupAgeUnknown);
    },
  );
}
