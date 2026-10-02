import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/companion_models.dart';
import 'companion_controller.dart';
import 'inventory_gate.dart';

class CompanionHomePage extends ConsumerWidget {
  const CompanionHomePage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final profile = session.activeProfile;
    if (profile?.isDemo == false) {
      return const LiveHomePage();
    }
    final data = ref.watch(inventoryProvider);
    final attention = data?.memoryHeadsUp;
    final colors = Theme.of(context).colorScheme;
    final local = session.scenario == DemoScenario.localConnected;
    final current = session.scenario.isCurrent;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const PageHeading(
          title: 'Hey, welcome home.',
          subtitle:
              'A little perspective on your lab. And a hand with what comes next.',
        ),
        if (profile != null) ...[
          CompanionPanel(
            color: colors.secondaryContainer,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(
                      profile.name,
                      style: Theme.of(context).textTheme.headlineSmall
                          ?.copyWith(color: colors.onSecondaryContainer),
                    ),
                    StatusTag(
                      label: current
                          ? local
                                ? 'Using local backup'
                                : 'Connected preview'
                          : session.scenario.label,
                      icon: current ? Icons.link : Icons.info_outline,
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Text(
                  local
                      ? 'Your primary address is unreachable. Your local backup is keeping you connected in this demo.'
                      : current
                      ? 'You’re using your primary address in this demo.'
                      : session.scenario.message,
                  style: TextStyle(color: colors.onSecondaryContainer),
                ),
                const SizedBox(height: 10),
                Text(
                  '${current ? 'Active' : 'Saved primary'} address',
                  style: Theme.of(context).textTheme.labelLarge?.copyWith(
                    color: colors.onSecondaryContainer,
                  ),
                ),
                const SizedBox(height: 4),
                SelectableText(
                  local ? profile.localBackup!.url : profile.primary.url,
                  semanticsLabel: local
                      ? profile.localBackup!.url
                      : profile.primary.url,
                  style: TextStyle(color: colors.onSecondaryContainer),
                ),
                const SizedBox(height: 16),
                OutlinedButton.icon(
                  style: OutlinedButton.styleFrom(
                    foregroundColor: colors.onSecondaryContainer,
                    side: BorderSide(color: colors.onSecondaryContainer),
                  ),
                  onPressed: () => context.go('/connections'),
                  icon: const Icon(Icons.hub_outlined),
                  label: const Text('Your connection'),
                ),
              ],
            ),
          ),
          const SizedBox(height: 24),
        ],
        InventoryGate(
          child: data == null
              ? const SizedBox.shrink()
              : Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    CompanionPanel(
                      title: session.scenario == DemoScenario.stale
                          ? 'When you were last connected'
                          : 'A small heads-up',
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            attention == null
                                ? 'No memory heads-ups in this sample.'
                                : '${attention.name} was using most of its allocated memory.',
                            style: Theme.of(context).textTheme.titleMedium,
                          ),
                          const SizedBox(height: 8),
                          Text(
                            attention == null
                                ? 'Browse your guests or take a closer look at a node.'
                                : current
                                ? 'In this sample, it’s using ${attention.memoryUsedGiB} of ${attention.memoryTotalGiB.toInt()} GiB. Take a look when you have a moment.'
                                : 'The last-known sample was ${attention.memoryUsedGiB} of ${attention.memoryTotalGiB.toInt()} GiB. Reconnect before relying on these values.',
                          ),
                          const SizedBox(height: 16),
                          FilledButton.icon(
                            onPressed: () => context.push(
                              attention == null
                                  ? '/guests'
                                  : '/guests/${attention.routeId}',
                            ),
                            icon: const Icon(Icons.arrow_forward),
                            label: Text(
                              attention == null
                                  ? 'Browse guests'
                                  : 'Take a look at ${attention.name}',
                            ),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 28),
                    Text(
                      'The little overview',
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                    const SizedBox(height: 8),
                    Text(
                      'Demo data · ${data.sampleTime}',
                      style: TextStyle(color: colors.onSurfaceVariant),
                    ),
                    const SizedBox(height: 16),
                    TileGrid(
                      children: [
                        MetricTile(
                          label: 'Nodes',
                          value: '${data.nodes.length}',
                          detail: current
                              ? 'Available in this sample'
                              : 'Last-known inventory',
                          icon: Icons.dns_outlined,
                        ),
                        MetricTile(
                          label: 'Guests',
                          value:
                              '${data.runningGuests} / ${data.guests.length}',
                          detail: current
                              ? 'Running / total in this sample'
                              : 'Last-known running / total',
                          icon: Icons.widgets_outlined,
                        ),
                        MetricTile(
                          label: 'Memory',
                          value:
                              '${data.memoryUsedGiB.toStringAsFixed(1)} / ${data.memoryTotalGiB.toInt()} GiB',
                          detail: 'Across the sample nodes',
                          icon: Icons.memory,
                          fraction: data.memoryTotalGiB == 0
                              ? 0
                              : data.memoryUsedGiB / data.memoryTotalGiB,
                        ),
                        MetricTile(
                          label: 'CPU',
                          value: '${(data.averageCpu * 100).round()}%',
                          detail: 'Sample node average',
                          icon: Icons.speed,
                          fraction: data.averageCpu,
                        ),
                      ],
                    ),
                    const SizedBox(height: 28),
                    Text(
                      'Where would you like to go?',
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                    const SizedBox(height: 16),
                    TileGrid(
                      children: [
                        _DestinationCard(
                          title: 'Your guests',
                          message:
                              'Find a VM or container. Check how it’s doing.',
                          icon: Icons.widgets_outlined,
                          label: 'Browse guests',
                          onTap: () => context.go('/guests'),
                        ),
                        _DestinationCard(
                          title: 'Your nodes',
                          message:
                              'A closer look at the machines behind your lab.',
                          icon: Icons.dns_outlined,
                          label: 'Browse nodes',
                          onTap: () => context.go('/nodes'),
                        ),
                        _DestinationCard(
                          title: 'Storage and backups',
                          message: 'Check your space and find a backup file.',
                          icon: Icons.storage_outlined,
                          label: 'Explore storage',
                          onTap: () => context.go('/home/storage'),
                        ),
                      ],
                    ),
                  ],
                ),
        ),
      ],
    );
  }
}

class _DestinationCard extends StatelessWidget {
  const _DestinationCard({
    required this.title,
    required this.message,
    required this.icon,
    required this.label,
    required this.onTap,
  });
  final String title;
  final String message;
  final IconData icon;
  final String label;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Icon(icon, color: Theme.of(context).colorScheme.primary),
        const SizedBox(height: 14),
        Text(title, style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 8),
        Text(message),
        const SizedBox(height: 16),
        TextButton(onPressed: onTap, child: Text(label)),
      ],
    ),
  );
}
