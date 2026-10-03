import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../application/live_inventory_controller.dart';

/// One shared inventory refresh, including verified recovery/access rechecks.
class ResourceRefreshButton extends ConsumerWidget {
  const ResourceRefreshButton({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final resource = ref.watch(liveInventoryProvider);
    final live = ref.watch(liveConnectionProvider);
    final privileges = live.verification?.permissions.values
        .expand((p) => p)
        .toSet();
    final recheck =
        resource.failure?.problem == ConnectionProblem.permission ||
        (privileges != null &&
            (!privileges.contains('VM.Audit') ||
                !privileges.contains('Sys.Audit')));
    final busy = resource.loading || live.busy;
    final label = busy
        ? 'Refreshing inventory'
        : !live.connected
        ? 'Reconnect and refresh'
        : recheck
        ? 'Recheck access'
        : 'Refresh now';
    final data = resource.snapshot;
    final interval = ref.watch(inventoryRefreshPolicyProvider).interval;
    final cadence = interval.inSeconds == 60
        ? 'every minute'
        : 'every ${interval.inSeconds} seconds';
    return IconButton(
      key: const Key('resource-refresh'),
      tooltip: [
        label,
        if (data != null)
          '${resource.fresh && live.connected ? 'Updated' : 'Last successful read'} ${data.checkedAt.toLocal().toString().split('.').first}',
        'Auto-refresh · $cadence while visible.',
      ].join('\n'),
      onPressed: busy || !resource.monitoring
          ? null
          : () => ref
                .read(liveInventoryProvider.notifier)
                .refresh(reconnect: !live.connected || recheck),
      icon: busy
          ? const SizedBox.square(
              dimension: 18,
              child: CircularProgressIndicator(strokeWidth: 2),
            )
          : const Icon(Icons.refresh),
    );
  }
}
