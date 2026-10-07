import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/notifications/application/local_delivery_controller.dart';
import 'package:proxmie/core/utils/logger.dart';

final macBackgroundMonitorProvider = Provider<MacBackgroundMonitor>((ref) {
  final monitor = MacBackgroundMonitor(ref);
  ref.onDispose(monitor.dispose);
  return monitor;
});

class MacBackgroundMonitor {
  MacBackgroundMonitor(this.ref) {
    if (!ref.read(platformCapabilitiesProvider).whileRunningMonitor) return;
    _subscription = ref.listen(localDeliveryProvider, (previous, current) {
      _updateTimer(current);
    });
  }

  final Ref ref;
  ProviderSubscription? _subscription;
  Timer? _timer;

  void _updateTimer(LocalDeliveryState state) {
    if (!state.preferences.backgroundEnabled) {
      _timer?.cancel();
      _timer = null;
      return;
    }

    final interval = Duration(
      minutes: state.preferences.backgroundIntervalMinutes,
    );
    if (_timer != null && _timer!.isActive) {
      // If the timer is already running, we could leave it or restart it.
      // For simplicity, we restart it.
      _timer!.cancel();
    }

    AppLogger.info(
      'macOS background monitor scheduled every ${interval.inMinutes} minutes',
    );
    _timer = Timer.periodic(interval, (_) => _runCheck());
  }

  Future<void> _runCheck() async {
    AppLogger.info('macOS background monitor running check');
    try {
      final inventoryController = ref.read(liveInventoryProvider.notifier);
      final backupController = ref.read(backupObserverProvider.notifier);

      inventoryController.setMonitoring('mac_background', true);
      backupController.setVisible(true);

      // Wait a moment for refresh
      await Future.delayed(const Duration(seconds: 15));

      inventoryController.setMonitoring('mac_background', false);
      backupController.setVisible(false);
    } catch (e, st) {
      AppLogger.error('macOS background monitor check failed', e, st);
    }
  }

  void dispose() {
    _subscription?.close();
    _timer?.cancel();
  }
}
