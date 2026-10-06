import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../application/live_inventory_controller.dart';

class ResourceMonitor extends ConsumerStatefulWidget {
  const ResourceMonitor({
    super.key,
    required this.enabled,
    required this.child,
  });
  final bool enabled;
  final Widget child;
  @override
  ConsumerState<ResourceMonitor> createState() => _ResourceMonitorState();
}

class _ResourceMonitorState extends ConsumerState<ResourceMonitor>
    with WidgetsBindingObserver {
  final _owner = Object();
  late LiveInventoryController _controller;
  bool _visible = true;
  @override
  void initState() {
    super.initState();
    _controller = ref.read(liveInventoryProvider.notifier);
    WidgetsBinding.instance.addObserver(this);
    final lifecycle = WidgetsBinding.instance.lifecycleState;
    _visible =
        lifecycle == null ||
        lifecycle == AppLifecycleState.resumed ||
        lifecycle == AppLifecycleState.inactive;
    _update();
  }

  void _update() => scheduleMicrotask(() {
    if (mounted) _controller.setMonitoring(_owner, widget.enabled && _visible);
  });
  @override
  void didUpdateWidget(covariant ResourceMonitor oldWidget) {
    super.didUpdateWidget(oldWidget);
    _update();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // An inactive desktop window is still visible. Hidden/paused apps stop.
    _visible =
        state == AppLifecycleState.resumed ||
        state == AppLifecycleState.inactive;
    _update();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    final controller = _controller;
    final owner = _owner;
    // Release the monitoring owner after this frame: modifying a provider
    // inside dispose() can notify an element that is still unmounting, while
    // the frame end is safely past the tree teardown.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      controller.setMonitoring(owner, false);
    });
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
