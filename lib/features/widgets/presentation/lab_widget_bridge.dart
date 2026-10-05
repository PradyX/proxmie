import 'dart:async';
import 'dart:convert';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/notifications/application/notification_feed.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import '../domain/lab_snapshot.dart';
import '../data/lab_widgets.dart';

class LabWidgetBridge extends ConsumerStatefulWidget {
  const LabWidgetBridge({super.key, required this.child});
  final Widget child;
  @override
  ConsumerState<LabWidgetBridge> createState() => _LabWidgetBridgeState();
}

class _LabWidgetBridgeState extends ConsumerState<LabWidgetBridge> {
  final _native = NativeLabWidgets();
  Object? _link;
  String? _published;
  bool _restorationStarted = false;
  Future<void> _tail = Future.value();
  bool get supported => _native.supported;
  @override
  void initState() {
    super.initState();
    if (!supported) return;
    unawaited(
      _native
          .initialize((link) {
            if (mounted) setState(() => _link = link);
          })
          .then((link) {
            if (mounted) setState(() => _link = link);
          })
          .catchError((Object _) {}),
    );
  }

  @override
  void dispose() {
    if (supported) _native.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (!supported) return widget.child;
    final live = ref.watch(liveConnectionProvider);
    final inventory = ref.watch(liveInventoryProvider);
    final feed = ref.watch(notificationFeedProvider);
    final backup = ref.watch(backupObserverProvider);
    // Do not erase a persisted snapshot during secure-store restoration.
    if (live.busy || live.saved != null) _restorationStarted = true;
    if (!live.busy && _restorationStarted) {
      final projection = labSnapshot(
        live,
        inventory,
        feed.attention.length,
        backup: backup,
      );
      // A fresh session that has not read the server yet must not overwrite the
      // persisted last-known record with a data-less placeholder.
      if (!labSnapshotIsPlaceholder(projection, inventory)) {
        final encoded = jsonEncode(projection);
        if (encoded != _published) {
          _published = encoded;
          _tail = _tail.then((_) => _native.publish(encoded)).catchError((
            Object _,
          ) {
            _published = null;
          });
        }
      }
      if (_link != null) {
        final link = _link;
        _link = null;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (!mounted) return;
          final current = ref.read(liveConnectionProvider);
          final route = link is Map && link['guest'] != null
              ? favoriteWidgetRoute(link, current.saved?.id)
              : labWidgetRoute(link, current.saved?.id);
          ref.read(appRouterProvider).go(route);
          // Home owns lifecycle/monitoring. Its next frame resumes the one collector.
          if (route == '/home' && link is Map && link['refresh'] == true) {
            WidgetsBinding.instance.addPostFrameCallback((_) {
              if (mounted) {
                unawaited(
                  ref
                      .read(liveInventoryProvider.notifier)
                      .refresh(reconnect: true),
                );
              }
            });
          }
        });
      }
    }
    return widget.child;
  }
}
