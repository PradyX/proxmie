import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/companion_models.dart';
import 'companion_controller.dart';
import 'inventory_gate.dart';

class NodesPage extends ConsumerWidget {
  const NodesPage({super.key, this.nodeId});
  final String? nodeId;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (ref.watch(companionProvider).activeProfile?.isDemo == false) {
      return LiveNodesPage(nodeId: nodeId);
    }
    final data = ref.watch(inventoryProvider);
    final current = ref.watch(companionProvider).scenario.isCurrent;
    final matches =
        data?.nodes.where((node) => node.id == nodeId).toList() ?? [];
    final node = matches.isEmpty ? null : matches.first;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (nodeId != null)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => context.go('/nodes'),
              icon: const Icon(Icons.arrow_back),
              label: const Text('All nodes'),
            ),
          ),
        PageHeading(
          title: nodeId == null
              ? 'The heart of your lab.'
              : node?.name ?? 'Node details',
          subtitle:
              '${ref.watch(companionProvider).activeProfile?.name ?? 'Your server'} · ${ref.watch(companionProvider).activeProfile?.isDemo == false ? 'Node information' : 'Demo node information'}',
        ),
        InventoryGate(
          child: nodeId != null
              ? node == null
                    ? const MessagePanel(
                        title: 'Node not found',
                        message:
                            'This node isn’t part of the selected demo server.',
                      )
                    : _NodeDetails(
                        node: node,
                        guests: data!.guests
                            .where((g) => g.nodeId == node.id)
                            .toList(),
                        current: current,
                        sampleTime: data.sampleTime,
                      )
              : Column(
                  children: [
                    for (final item in data?.nodes ?? <NodeResource>[]) ...[
                      CompanionPanel(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Wrap(
                              spacing: 14,
                              runSpacing: 10,
                              crossAxisAlignment: WrapCrossAlignment.center,
                              children: [
                                const Icon(Icons.dns_outlined),
                                Text(
                                  item.name,
                                  style: Theme.of(context).textTheme.titleLarge,
                                ),
                                StatusTag(
                                  label: current
                                      ? 'Online · demo'
                                      : 'Last-known online',
                                  icon: Icons.check_circle_outline,
                                ),
                              ],
                            ),
                            const SizedBox(height: 14),
                            Text(
                              'CPU ${(item.cpu * 100).round()}% · Memory ${item.memoryUsedGiB} / ${item.memoryTotalGiB.toInt()} GiB',
                            ),
                            const SizedBox(height: 8),
                            Text('Uptime ${item.uptime}'),
                            const SizedBox(height: 14),
                            OutlinedButton(
                              onPressed: () =>
                                  context.push('/nodes/${item.id}'),
                              child: Text('Explore ${item.name}'),
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(height: 16),
                    ],
                  ],
                ),
        ),
      ],
    );
  }
}

class _NodeDetails extends StatelessWidget {
  const _NodeDetails({
    required this.node,
    required this.guests,
    required this.current,
    required this.sampleTime,
  });
  final NodeResource node;
  final List<GuestResource> guests;
  final bool current;
  final String sampleTime;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      TileGrid(
        children: [
          MetricTile(
            label: 'CPU',
            value: '${(node.cpu * 100).round()}%',
            detail: 'Demo utilization',
            icon: Icons.speed,
            fraction: node.cpu,
          ),
          MetricTile(
            label: 'Memory',
            value: '${node.memoryUsedGiB} GiB',
            detail: 'Of ${node.memoryTotalGiB.toInt()} GiB',
            icon: Icons.memory,
            fraction: node.memoryUsedGiB / node.memoryTotalGiB,
          ),
          MetricTile(
            label: 'Storage',
            value: '${node.storageUsedGiB.toInt()} GiB',
            detail: 'Of ${node.storageTotalGiB.toInt()} GiB · sample aggregate',
            icon: Icons.storage,
            fraction: node.storageUsedGiB / node.storageTotalGiB,
          ),
        ],
      ),
      const SizedBox(height: 24),
      CompanionPanel(
        title: 'About this node',
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            DetailLine(
              'Status',
              current
                  ? 'Online in this demo'
                  : 'Last-known online · not verified now',
            ),
            DetailLine('Uptime', node.uptime),
            DetailLine('Software', node.version),
            DetailLine('Snapshot', sampleTime),
          ],
        ),
      ),
      const SizedBox(height: 24),
      CompanionPanel(
        title: 'VMs & LXCs on ${node.name}',
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            for (final guest in guests)
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: Text(guest.name),
                subtitle: Text('${guest.kind.shortLabel} · ${guest.id}'),
                trailing: const Icon(Icons.chevron_right),
                onTap: () => context.push('/guests/${guest.routeId}'),
              ),
          ],
        ),
      ),
    ],
  );
}
