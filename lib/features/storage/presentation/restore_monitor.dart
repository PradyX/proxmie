import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../application/restore_controller.dart';

/// Restore tracking follows the screen it belongs to: while a storage's page
/// is open, an accepted restore is polled and can be submitted; when the app
/// leaves the foreground nothing is sent, and the record waits to be checked.
class RestoreMonitor extends ConsumerStatefulWidget {
  const RestoreMonitor({super.key, required this.child});
  final Widget child;
  @override
  ConsumerState<RestoreMonitor> createState() => _RestoreMonitorState();
}

class _RestoreMonitorState extends ConsumerState<RestoreMonitor>
    with WidgetsBindingObserver {
  final lease = Object();
  late RestoreController controller;
  @override
  void initState() {
    super.initState();
    controller = ref.read(restoreProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    _update(WidgetsBinding.instance.lifecycleState);
  }

  void _update(AppLifecycleState? state) => scheduleMicrotask(() {
    if (!mounted) return;
    controller.setVisible(
      lease,
      state == null ||
          state == AppLifecycleState.resumed ||
          state == AppLifecycleState.inactive,
    );
  });
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) => _update(state);
  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    // Leaving the screen releases the lease without ending anything the server
    // is doing; a tracking record simply waits to be checked again.
    final editor = controller;
    final held = lease;
    scheduleMicrotask(() => editor.setVisible(held, false));
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
