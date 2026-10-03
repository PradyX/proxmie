import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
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
    final lifecycle = WidgetsBinding.instance.lifecycleState;
    final visible =
        lifecycle == null ||
        lifecycle == AppLifecycleState.resumed ||
        lifecycle == AppLifecycleState.inactive;
    final label = busy
        ? 'Refreshing inventory'
        : !resource.monitoring
        ? 'Open Home and refresh'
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
    final lastRead = data == null
        ? null
        : '${resource.fresh && live.connected ? 'Updated' : 'Last successful read'} ${data.checkedAt.toLocal().toString().split('.').first}';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Tooltip(
          message: [
            label,
            ?lastRead,
            'Auto-refresh · $cadence while visible.',
          ].join('\n'),
          child: OutlinedButton.icon(
            key: const Key('resource-refresh'),
            onPressed: busy || !visible || live.saved == null
                ? null
                : () {
                    if (!resource.monitoring) {
                      context.go('/home');
                    } else {
                      ref
                          .read(liveInventoryProvider.notifier)
                          .refresh(reconnect: !live.connected || recheck);
                    }
                  },
            icon: busy
                ? const SizedBox.square(
                    dimension: 18,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : const Icon(Icons.refresh),
            label: Text(label),
          ),
        ),
        if (lastRead != null) ...[
          const SizedBox(height: 10),
          Text(lastRead, style: Theme.of(context).textTheme.bodySmall),
        ],
      ],
    );
  }
}
