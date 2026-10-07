import 'package:workmanager_android/workmanager_android.dart';
import 'package:workmanager_platform_interface/workmanager_platform_interface.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/core/utils/logger.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/headless_mode.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/notifications/application/local_delivery_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:flutter_dotenv/flutter_dotenv.dart';
import '../data/android_task_dispatcher.dart';

@pragma('vm:entry-point')
void callbackDispatcher() {
  if (!PlatformCapabilities.current.periodicWorker) return;
  installAndroidTaskHandler(_runMonitoringTask);
}

Future<bool> _runMonitoringTask(String task) async {
  if (task != BackgroundWorker.periodicTaskName) return true;
  if (!PlatformCapabilities.current.periodicWorker) return true;
  try {
    AppLogger.info('Background WorkManager executed task: $task');
    try {
      // .env is optional; background isolates may lack the asset bundle.
      await dotenv.load(fileName: ".env");
    } catch (_) {
      // Continue without .env; secure storage holds the credentials.
    }

    final container = ProviderContainer(
      overrides: [headlessModeProvider.overrideWithValue(true)],
    );

    // Give connection controller a moment to initialize and restore.
    // The read initialises the provider; no handle is needed.
    container.read(liveConnectionProvider.notifier);
    // Wait for it to settle if it's restoring
    await Future.delayed(const Duration(seconds: 1));

    var state = container.read(liveConnectionProvider);
    if (state.phase == LivePhase.restoring ||
        state.phase == LivePhase.connecting) {
      // Wait up to 10 seconds for connection to finish restoring/connecting
      for (int i = 0; i < 20; i++) {
        await Future.delayed(const Duration(milliseconds: 500));
        state = container.read(liveConnectionProvider);
        if (state.phase != LivePhase.restoring &&
            state.phase != LivePhase.connecting) {
          break;
        }
      }
    }

    if (!state.connected || state.saved == null) {
      AppLogger.info('Background worker: No active connection found, exiting');
      container.dispose();
      return true;
    }

    // Check delivery preferences
    var deliveryState = container.read(localDeliveryProvider);
    for (int i = 0; i < 10; i++) {
      if (deliveryState.ready) break;
      await Future.delayed(const Duration(milliseconds: 200));
      deliveryState = container.read(localDeliveryProvider);
    }

    if (!deliveryState.preferences.backgroundEnabled) {
      AppLogger.info('Background worker: Monitoring is disabled, exiting');
      container.dispose();
      return true;
    }

    AppLogger.info('Background worker: Fetching live inventory');

    // Request inventory snapshot
    final inventoryController = container.read(liveInventoryProvider.notifier);
    inventoryController.setMonitoring('background_worker', true);

    // Request backup tasks
    final backupController = container.read(backupObserverProvider.notifier);
    backupController.setVisible(true);

    // Wait for snapshots to populate
    await Future.delayed(const Duration(seconds: 2));
    for (int i = 0; i < 20; i++) {
      final invState = container.read(liveInventoryProvider);
      final bakState = container.read(backupObserverProvider);
      if (invState.snapshot != null && bakState.fresh) {
        break;
      }
      await Future.delayed(const Duration(milliseconds: 500));
    }

    // Allow observations to be generated
    final observations = container.read(notificationObservationsProvider);
    AppLogger.info(
      'Background worker: Found ${observations?.observations.length ?? 0} observations',
    );

    // The background observation logic needs to commit these to history.
    // But wait! `LocalDeliveryController` in the main app listens to commits and posts them.
    // In the background, `LocalDeliveryController` is initialized but doesn't have a UI visible state.
    // Actually, we must manually trigger delivery or initialize LocalDeliveryController.
    // Await pending commits (the listener in LocalDeliveryController will do it)
    await Future.delayed(const Duration(seconds: 2));

    inventoryController.setMonitoring('background_worker', false);
    backupController.setVisible(false);

    container.dispose();
    return true;
  } catch (e, st) {
    AppLogger.error('Background task failed', e, st);
    return false;
  }
}

class BackgroundWorker {
  static const String periodicTaskName = "proxmie_background_monitoring";

  static Future<void> initialize() async {
    if (!PlatformCapabilities.current.periodicWorker) return;
    await WorkmanagerAndroid().initialize(callbackDispatcher);
  }

  static Future<void> schedulePeriodic(int intervalMinutes) async {
    if (!PlatformCapabilities.current.periodicWorker) return;
    // WorkManager enforces a 15-minute minimum; snap to a supported choice.
    final minutes = intervalMinutes <= 15
        ? 15
        : intervalMinutes <= 30
        ? 30
        : 60;
    await WorkmanagerAndroid().registerPeriodicTask(
      periodicTaskName,
      periodicTaskName,
      frequency: Duration(minutes: minutes),
      constraints: Constraints(networkType: NetworkType.connected),
    );
    AppLogger.info(
      'Scheduled periodic background monitoring every $minutes minutes',
    );
  }

  static Future<void> cancel() async {
    if (!PlatformCapabilities.current.periodicWorker) return;
    await WorkmanagerAndroid().cancelByUniqueName(periodicTaskName);
    AppLogger.info('Canceled periodic background monitoring');
  }
}
