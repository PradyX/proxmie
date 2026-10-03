import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'dart:async';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../application/notification_history_controller.dart';

/// Collection uses existing reads only, and stops when the app is hidden.
class NotificationHistoryMonitor extends ConsumerStatefulWidget {
  const NotificationHistoryMonitor({super.key, required this.child});
  final Widget child;
  @override
  ConsumerState<NotificationHistoryMonitor> createState() =>
      _NotificationHistoryMonitorState();
}

class _NotificationHistoryMonitorState
    extends ConsumerState<NotificationHistoryMonitor>
    with WidgetsBindingObserver {
  late NotificationHistoryController _controller;
  late BackupObserver _observer;
  @override
  void initState() {
    super.initState();
    _controller = ref.read(notificationHistoryProvider.notifier);
    _observer = ref.read(backupObserverProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    _update(WidgetsBinding.instance.lifecycleState);
  }

  void _update(AppLifecycleState? state) => scheduleMicrotask(() {
    if (mounted) {
      final visible =
          state == null ||
          state == AppLifecycleState.resumed ||
          state == AppLifecycleState.inactive;
      _controller.setVisible(visible);
      _observer.setVisible(visible);
    }
  });
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) => _update(state);
  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);

    scheduleMicrotask(() {
      _controller.setVisible(false);
      _observer.setVisible(false);
    });
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
