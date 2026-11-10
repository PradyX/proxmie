import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/inventory/presentation/resource_refresh_button.dart';

/// Compact active route context for the securely saved server.
class ConnectionStatusButton extends ConsumerWidget {
  const ConnectionStatusButton({super.key, this.showRefresh = true});
  final bool showRefresh;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final profile = session.activeProfile;
    final live = ref.watch(liveConnectionProvider);
    final colors = Theme.of(context).colorScheme;
    final connected = live.connected;
    final local =
        live.connected &&
        live.verification?.activeUrl == profile?.localBackup?.url;
    final busy = live.busy;
    final label = profile == null ? 'Not connected' : live.label;
    final largeText =
        MediaQuery.textScalerOf(context).scale(16) / 16 >= 1.5;
    final displayLabel = !largeText
        ? label
        : connected
        ? 'Linked'
        : busy
        ? 'Busy'
        : 'Server';
    final url = profile == null
        ? null
        : local
        ? profile.localBackup?.url
        : profile.primary.url;
    return MenuAnchor(
      style: MenuStyle(
        maximumSize: WidgetStatePropertyAll(
          Size(
            math.min(360, MediaQuery.sizeOf(context).width - 32),
            double.infinity,
          ),
        ),
      ),
      menuChildren: [
        Padding(
          padding: const EdgeInsets.all(18),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                profile?.name ?? 'No server selected',
                style: Theme.of(context).textTheme.titleMedium,
              ),
              const SizedBox(height: 10),
              if (url != null) ...[
                Text(
                  connected
                      ? local
                            ? 'Active · local backup'
                            : 'Active · primary'
                      : 'Saved primary address',
                  style: Theme.of(context).textTheme.labelMedium,
                ),
                const SizedBox(height: 6),
                SelectableText(url, semanticsLabel: url),
                const SizedBox(height: 12),
              ],
              Text(
                profile == null
                    ? 'Add your Proxmox server to get started.'
                    : live.connected
                    ? 'Verified Proxmox VE connection.'
                    : 'Saved connection · currently ${live.label.toLowerCase()}.',
                style: Theme.of(
                  context,
                ).textTheme.bodySmall?.copyWith(color: colors.onSurfaceVariant),
              ),
              if (profile != null && showRefresh) ...[
                const SizedBox(height: 16),
                const ResourceRefreshButton(),
              ],
            ],
          ),
        ),
      ],
      builder: (context, controller, child) => Tooltip(
        message: '$label · server connection details',
        child: ConstrainedBox(
          constraints: BoxConstraints(
            maxWidth: math.min(230, MediaQuery.sizeOf(context).width * .55),
          ),
          child: TextButton(
            key: const Key('connection-status'),
            style: TextButton.styleFrom(foregroundColor: colors.onSurface),
            onPressed: () =>
                controller.isOpen ? controller.close() : controller.open(),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                ExcludeSemantics(
                  child: Container(
                    width: 8,
                    height: 8,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      color: connected
                          ? colors.connectionOnline
                          : busy
                          ? colors.primary
                          : colors.outline,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                Flexible(
                  child: Text(
                    displayLabel,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
