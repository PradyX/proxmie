import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/application/headless_mode.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/notifications/application/background_worker.dart';
import 'package:proxmie/features/notifications/application/local_delivery_controller.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/data/background_check_store.dart';
import 'package:proxmie/features/notifications/domain/local_delivery.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import '../connections/helpers.dart';
import '../operations/fixtures.dart';
import '../storage/backup_observer_test.dart' show ObserverTransport;
import 'fixtures.dart';
import 'local_delivery_test.dart' show FakeAlerts, MemoryDeliveryStore;

class MemoryCheckStore implements BackgroundCheckStore {
  BackgroundCheckReport? report;
  @override
  Future<BackgroundCheckReport?> load() async => report;
  @override
  Future<void> save(BackgroundCheckReport value) async => report = value;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final owner = fixtureConnection().id;
  final now = DateTime.utc(2026, 10, 13, 12);
  late ProviderContainer container;
  late ObserverTransport transport;
  late FakeAlerts alerts;
  late MemoryDeliveryStore preferences;
  late MemoryNotificationStore history;
  late MemoryCheckStore checks;
  void boot({bool background = true, bool enabled = true}) {
    transport = ObserverTransport();
    alerts = FakeAlerts();
    preferences = MemoryDeliveryStore()
      ..preferences = LocalDeliveryPreferences(
        connectionId: owner,
        enabled: enabled,
        backgroundEnabled: background,
        backgroundGeneration: 3,
      );
    history = MemoryNotificationStore();
    checks = MemoryCheckStore();
    container = ProviderContainer(
      overrides: [
        headlessModeProvider.overrideWithValue(true),
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        systemAlertsProvider.overrideWithValue(alerts),
        localDeliveryStoreProvider.overrideWithValue(preferences),
        backgroundCheckStoreProvider.overrideWithValue(checks),
        notificationStoreProvider.overrideWithValue(history),
        operationStoreProvider.overrideWithValue(MemoryOperationStore()),
        notificationClockProvider.overrideWithValue(() => now),
        notificationObservationsProvider.overrideWithValue(
          ObservationBatch(owner, now, [
            NoticeObservation(
              'node:alpha',
              EventCode.nodeOffline,
              now,
              initialEvent: true,
              scope: const EventScope(node: 'alpha'),
            ),
          ]),
        ),
      ],
    );
    addTearDown(container.dispose);
  }

  test(
    'headless worker commits and delivers new events before finishing',
    () async {
      boot();
      expect(await runBackgroundMonitoring(testContainer: container), true);
      expect(transport.resourceReads, isNotEmpty);
      expect(transport.listReads, isNotEmpty);
      expect(
        history.ledger.events.any((e) => e.code == EventCode.nodeOffline),
        true,
      );
      expect(alerts.shown.any((e) => e.code == EventCode.nodeOffline), true);
      expect(checks.report?.outcome, BackgroundCheckOutcome.checked);
      expect(alerts.requests, 0);
    },
  );

  test(
    'disabled worker does not restore credentials or read resources',
    () async {
      boot(background: false);
      expect(await runBackgroundMonitoring(testContainer: container), true);
      expect(transport.inspections, isEmpty);
      expect(transport.resourceReads, isEmpty);
      expect(alerts.shown, isEmpty);
      expect(checks.report, isNull);
    },
  );

  test(
    'disabled system alerts still collect background history quietly',
    () async {
      boot(enabled: false);
      expect(await runBackgroundMonitoring(testContainer: container), true);
      expect(history.ledger.events, isNotEmpty);
      expect(alerts.shown, isEmpty);
    },
  );

  test(
    'unverified history cannot produce a notification or a successful check',
    () async {
      boot();
      history.failSave = true;
      expect(await runBackgroundMonitoring(testContainer: container), false);
      expect(alerts.shown, isEmpty);
      expect(checks.report?.outcome, BackgroundCheckOutcome.settings);
    },
  );
}
