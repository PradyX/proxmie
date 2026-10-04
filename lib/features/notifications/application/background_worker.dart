import 'package:flutter/foundation.dart';
import 'package:workmanager/workmanager.dart';
import 'package:proxmie/core/utils/logger.dart';

@pragma('vm:entry-point')
void callbackDispatcher() {
  Workmanager().executeTask((task, inputData) async {
    try {
      AppLogger.info('Background WorkManager executed task: $task');
      // Background collection logic will go here.
      // Need to coordinate with cross_process_lock,
      // load connection, fetch data, save to history_store, post notifications.
      return true;
    } catch (e, st) {
      AppLogger.error('Background task failed', e, st);
      return false;
    }
  });
}

class BackgroundWorker {
  static const String periodicTaskName = "proxmie_background_monitoring";

  static Future<void> initialize() async {
    if (defaultTargetPlatform != TargetPlatform.android &&
        defaultTargetPlatform != TargetPlatform.iOS) {
      return;
    }
    await Workmanager().initialize(callbackDispatcher);
  }

  static Future<void> schedulePeriodic(int intervalMinutes) async {
    if (defaultTargetPlatform != TargetPlatform.android &&
        defaultTargetPlatform != TargetPlatform.iOS) {
      return;
    }
    await Workmanager().registerPeriodicTask(
      periodicTaskName,
      periodicTaskName,
      frequency: Duration(minutes: intervalMinutes),
      constraints: Constraints(networkType: NetworkType.connected),
    );
    AppLogger.info(
      'Scheduled periodic background monitoring every $intervalMinutes minutes',
    );
  }

  static Future<void> cancel() async {
    if (defaultTargetPlatform != TargetPlatform.android &&
        defaultTargetPlatform != TargetPlatform.iOS) {
      return;
    }
    await Workmanager().cancelByUniqueName(periodicTaskName);
    AppLogger.info('Canceled periodic background monitoring');
  }
}
