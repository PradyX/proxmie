import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../application/operation_controller.dart';

class OperationMonitor extends ConsumerStatefulWidget {
  const OperationMonitor({super.key, required this.child});
  final Widget child;
  @override
  ConsumerState<OperationMonitor> createState() => _OperationMonitorState();
}

class _OperationMonitorState extends ConsumerState<OperationMonitor>
    with WidgetsBindingObserver {
  final lease = Object();
  late OperationController controller;
  late GuestManagementController management;
  late GuestReuseController reuse;
  @override
  void initState() {
    super.initState();
    controller = ref.read(operationsProvider.notifier);
    management = ref.read(guestManagementProvider.notifier);
    reuse = ref.read(guestReuseProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    _update(WidgetsBinding.instance.lifecycleState);
  }

  void _update(AppLifecycleState? state) => scheduleMicrotask(() {
    if (mounted) {
      reuse.setVisible(
        state == null ||
            state == AppLifecycleState.resumed ||
            state == AppLifecycleState.inactive,
      );
      management.setVisible(
        state == null ||
            state == AppLifecycleState.resumed ||
            state == AppLifecycleState.inactive,
      );
      controller.setVisible(
        lease,
        state == null ||
            state == AppLifecycleState.resumed ||
            state == AppLifecycleState.inactive,
      );
    }
  });
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) => _update(state);
  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    scheduleMicrotask(() {
      controller.setVisible(lease, false);
      management.setVisible(false);
      reuse.setVisible(false);
    });
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
