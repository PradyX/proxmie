import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:workmanager_android/workmanager_android.dart';
import 'package:workmanager_platform_interface/workmanager_platform_interface.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';

const monitoringTaskName = 'proxmie_background_monitoring';
const immediateMonitoringTaskName = 'proxmie_background_check_now';

abstract interface class BackgroundScheduler {
  Future<void> schedule(int minutes);
  Future<void> checkNow();
  Future<void> cancel();
}

final backgroundSchedulerProvider = Provider<BackgroundScheduler>(
  (ref) => AndroidBackgroundScheduler(),
);

class AndroidBackgroundScheduler implements BackgroundScheduler {
  @override
  Future<void> schedule(int minutes) async {
    if (!PlatformCapabilities.current.periodicWorker) return;
    await WorkmanagerAndroid().registerPeriodicTask(
      monitoringTaskName,
      monitoringTaskName,
      frequency: Duration(
        minutes: minutes <= 15
            ? 15
            : minutes <= 30
            ? 30
            : 60,
      ),
      existingWorkPolicy: ExistingPeriodicWorkPolicy.update,
      constraints: Constraints(networkType: NetworkType.connected),
    );
  }

  @override
  Future<void> checkNow() async {
    if (!PlatformCapabilities.current.periodicWorker) return;
    await WorkmanagerAndroid().registerOneOffTask(
      immediateMonitoringTaskName,
      monitoringTaskName,
      existingWorkPolicy: ExistingWorkPolicy.keep,
      constraints: Constraints(networkType: NetworkType.connected),
    );
  }

  @override
  Future<void> cancel() async {
    if (!PlatformCapabilities.current.periodicWorker) return;
    await WorkmanagerAndroid().cancelByUniqueName(monitoringTaskName);
    await WorkmanagerAndroid().cancelByUniqueName(immediateMonitoringTaskName);
  }
}
