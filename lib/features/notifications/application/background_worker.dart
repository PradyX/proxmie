import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:workmanager_android/workmanager_android.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/core/utils/logger.dart';
import 'package:proxmie/features/connections/application/headless_mode.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import '../data/android_task_dispatcher.dart';
import '../data/background_check_store.dart';
import '../data/background_scheduler.dart';
import 'local_delivery_controller.dart';
import 'notification_history_controller.dart';

@pragma('vm:entry-point')
void callbackDispatcher() {
  if (PlatformCapabilities.current.periodicWorker) {
    installAndroidTaskHandler(
      (task) => task == monitoringTaskName
          ? runBackgroundMonitoring()
          : Future.value(true),
    );
  }
}

/// An unattended read-only check; only verified new history commits can alert.
Future<bool> runBackgroundMonitoring({ProviderContainer? testContainer}) async {
  final container =
      testContainer ??
      ProviderContainer(
        overrides: [headlessModeProvider.overrideWithValue(true)],
      );
  String? owner;
  BackgroundCheckOutcome outcome = BackgroundCheckOutcome.failed;
  try {
    final preferences = await container.read(localDeliveryStoreProvider).load();
    owner = preferences.connectionId;
    // Disabled work must not restore credentials or contact the server.
    if (!preferences.backgroundEnabled || owner == null) return true;
    final connection = container.read(liveConnectionProvider.notifier);
    await connection.restore().timeout(const Duration(seconds: 25));
    final live = container.read(liveConnectionProvider);
    if (live.saved?.id != owner || !live.connected) {
      outcome = live.failure?.problem == ConnectionProblem.unreachable
          ? BackgroundCheckOutcome.unreachable
          : BackgroundCheckOutcome.signIn;
      return true;
    }
    final delivery = container.read(localDeliveryProvider.notifier);
    await delivery.restore();
    if (!container.read(localDeliveryProvider).ready) {
      outcome = BackgroundCheckOutcome.settings;
      return false;
    }
    final history = container.read(notificationHistoryProvider.notifier);
    await history.restore();
    if (!container.read(notificationHistoryProvider).ready) {
      outcome = BackgroundCheckOutcome.settings;
      return false;
    }
    history.setVisible(true);
    final inventory = container.read(liveInventoryProvider.notifier);
    final backups = container.read(backupObserverProvider.notifier);
    inventory.setMonitoring('background_worker', true);
    backups.setVisible(true);
    await _waitUntil(() {
      final state = container.read(liveInventoryProvider);
      return !state.loading &&
          (state.snapshot != null || state.failure != null);
    });
    if (!container.read(liveInventoryProvider).fresh) {
      outcome = BackgroundCheckOutcome.unreachable;
    } else {
      await _waitUntil(() {
        final state = container.read(backupObserverProvider);
        return container.read(notificationHistoryProvider).failure ||
            (!state.loading &&
                (state.checkedAt != null || state.failure != null));
      });
      final state = container.read(backupObserverProvider);
      outcome = state.fresh && state.coverage.every((c) => c.complete)
          ? BackgroundCheckOutcome.checked
          : BackgroundCheckOutcome.partial;
    }
    await history.flush();
    await delivery.flush();
    if (container.read(notificationHistoryProvider).failure ||
        container.read(localDeliveryProvider).problem != null) {
      outcome = BackgroundCheckOutcome.settings;
    }
    AppLogger.info('Background notification check: ${outcome.name}');
    return outcome == BackgroundCheckOutcome.checked ||
        outcome == BackgroundCheckOutcome.partial;
  } catch (_) {
    // Native/API errors can carry private payloads; persist only a closed outcome.
    return false;
  } finally {
    if (owner != null) {
      try {
        final latest = await container.read(localDeliveryStoreProvider).load();
        if (latest.backgroundEnabled && latest.connectionId == owner) {
          await container
              .read(backgroundCheckStoreProvider)
              .save(BackgroundCheckReport(owner, DateTime.now(), outcome));
        }
      } catch (_) {}
    }
    if (testContainer == null) container.dispose();
  }
}

Future<void> _waitUntil(bool Function() settled) async {
  final deadline = DateTime.now().add(const Duration(seconds: 30));
  // Let the scheduled provider refresh start before testing its settled state.
  await Future<void>.delayed(Duration.zero);
  while (!settled()) {
    if (DateTime.now().isAfter(deadline)) {
      throw TimeoutException('Background read timed out');
    }
    await Future<void>.delayed(const Duration(milliseconds: 100));
  }
}

class BackgroundWorker {
  static Future<void> schedulePeriodic(int minutes) =>
      AndroidBackgroundScheduler().schedule(minutes);
  static Future<void> cancel() => AndroidBackgroundScheduler().cancel();
  static Future<void> initialize() async {
    if (PlatformCapabilities.current.periodicWorker) {
      await WorkmanagerAndroid().initialize(callbackDispatcher);
    }
  }
}
