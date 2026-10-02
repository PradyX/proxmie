import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/theme.dart';
import '../domain/companion_models.dart';
import 'companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';

/// Compact active route context; demo and verified connections stay distinct.
class ConnectionStatusButton extends ConsumerWidget {
  const ConnectionStatusButton({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final profile = session.activeProfile;
    final scenario = session.scenario;
    final live = ref.watch(liveConnectionProvider);
    final real = profile?.isDemo == false;
    final colors = Theme.of(context).colorScheme;
    final connected = real
        ? live.connected
        : profile != null && scenario.isCurrent;
    final local = real
        ? live.verification?.activeUrl == profile?.localBackup?.url
        : scenario == DemoScenario.localConnected;
    final busy = real
        ? live.busy
        : scenario == DemoScenario.loading ||
              scenario == DemoScenario.tryingLocal;
    final label = profile == null
        ? 'Not connected'
        : real
        ? live.label
        : connected
        ? 'Connected'
        : busy
        ? 'Connecting'
        : switch (scenario) {
            DemoScenario.authenticationFailed => 'Sign-in needed',
            DemoScenario.permissionDenied => 'Access limited',
            DemoScenario.trustFailed => 'Review address',
            _ => 'Disconnected',
          };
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
                real
                    ? (live.connected
                          ? 'Verified Proxmox VE connection.'
                          : 'Saved connection · currently ${live.label.toLowerCase()}.')
                    : 'Demo connection · no server requests.',
                style: Theme.of(
                  context,
                ).textTheme.bodySmall?.copyWith(color: colors.onSurfaceVariant),
              ),
            ],
          ),
        ),
      ],
      builder: (context, controller, child) => Tooltip(
        message: '$label · ${real ? 'server' : 'demo'} connection details',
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
                    label,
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
