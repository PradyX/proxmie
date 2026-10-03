import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/companion_models.dart';
import 'companion_controller.dart';
import 'inventory_gate.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';

enum _GuestStatus { all, running, stopped }

class GuestsPage extends ConsumerStatefulWidget {
  const GuestsPage({super.key, this.guestId});
  final String? guestId;
  @override
  ConsumerState<GuestsPage> createState() => _GuestsPageState();
}

class _GuestsPageState extends ConsumerState<GuestsPage> {
  final _search = TextEditingController();
  GuestKind? _kind;
  _GuestStatus _status = _GuestStatus.all;
  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (ref.watch(companionProvider).activeProfile?.isDemo == false) {
      return LiveGuestsPage(guestId: widget.guestId);
    }
    final data = ref.watch(inventoryProvider);
    final session = ref.watch(companionProvider);
    final query = _search.text.trim().toLowerCase();
    final filtered =
        data?.guests
            .where(
              (guest) =>
                  (_kind == null || guest.kind == _kind) &&
                  (_status == _GuestStatus.all ||
                      guest.running == (_status == _GuestStatus.running)) &&
                  (guest.name.toLowerCase().contains(query) ||
                      guest.id.toString().contains(query) ||
                      guest.nodeId.toLowerCase().contains(query)),
            )
            .toList() ??
        [];
    final matches =
        data?.guests
            .where((guest) => guest.routeId == widget.guestId)
            .toList() ??
        [];
    final guest = matches.isEmpty ? null : matches.first;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (widget.guestId != null)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => context.go('/guests'),
              icon: const Icon(Icons.arrow_back),
              label: const Text('VMs & LXCs'),
            ),
          ),
        PageHeading(
          title: widget.guestId == null
              ? 'Your VMs & LXCs.'
              : guest?.name ?? 'VM / LXC details',
          subtitle:
              '${session.activeProfile?.name ?? 'Your server'} · ${session.activeProfile?.isDemo == false ? 'VMs & LXCs' : 'Demo VMs & LXCs'}',
        ),
        InventoryGate(
          child: widget.guestId != null
              ? guest == null
                    ? const MessagePanel(
                        title: 'VM or LXC not found',
                        message:
                            'This VM or LXC isn’t part of the selected demo server.',
                      )
                    : _GuestDetails(
                        guest: guest,
                        current: session.scenario.isCurrent,
                        sampleTime: data!.sampleTime,
                      )
              : Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    TextField(
                      controller: _search,
                      key: const Key('guest-search'),
                      decoration: InputDecoration(
                        labelText: 'Find a VM or LXC',
                        hintText: 'Name, ID, or node',
                        prefixIcon: const Icon(Icons.search),
                        suffixIcon: query.isEmpty
                            ? null
                            : IconButton(
                                tooltip: 'Clear search',
                                onPressed: () =>
                                    setState(() => _search.clear()),
                                icon: const Icon(Icons.close),
                              ),
                      ),
                      onChanged: (_) => setState(() {}),
                    ),
                    const SizedBox(height: 16),
                    Wrap(
                      spacing: 10,
                      runSpacing: 10,
                      children: [
                        ChoiceChip(
                          label: const Text('All types'),
                          selected: _kind == null,
                          onSelected: (_) => setState(() => _kind = null),
                        ),
                        ChoiceChip(
                          label: const Text('VMs'),
                          selected: _kind == GuestKind.vm,
                          onSelected: (_) =>
                              setState(() => _kind = GuestKind.vm),
                        ),
                        ChoiceChip(
                          label: const Text('LXCs'),
                          selected: _kind == GuestKind.container,
                          onSelected: (_) =>
                              setState(() => _kind = GuestKind.container),
                        ),
                      ],
                    ),
                    const SizedBox(height: 16),
                    DropdownButtonFormField<_GuestStatus>(
                      itemHeight: null,
                      initialValue: _status,
                      isExpanded: true,
                      decoration: const InputDecoration(labelText: 'Status'),
                      items: const [
                        DropdownMenuItem(
                          value: _GuestStatus.all,
                          child: Text('Any status'),
                        ),
                        DropdownMenuItem(
                          value: _GuestStatus.running,
                          child: Text('Running'),
                        ),
                        DropdownMenuItem(
                          value: _GuestStatus.stopped,
                          child: Text('Stopped'),
                        ),
                      ],
                      onChanged: (value) => setState(() => _status = value!),
                    ),
                    const SizedBox(height: 22),
                    Semantics(
                      liveRegion: true,
                      child: Text(
                        '${filtered.length} ${filtered.length == 1 ? 'result' : 'results'}',
                        style: Theme.of(context).textTheme.labelLarge,
                      ),
                    ),
                    const SizedBox(height: 14),
                    if (filtered.isEmpty)
                      MessagePanel(
                        title: 'No VMs or LXCs match just yet',
                        message: 'Try another name, ID, or filter.',
                        icon: Icons.search_off,
                        action: TextButton(
                          onPressed: () => setState(() {
                            _search.clear();
                            _kind = null;
                            _status = _GuestStatus.all;
                          }),
                          child: const Text('Clear filters'),
                        ),
                      )
                    else
                      for (final item in filtered) ...[
                        CompanionPanel(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Wrap(
                                spacing: 12,
                                runSpacing: 10,
                                crossAxisAlignment: WrapCrossAlignment.center,
                                children: [
                                  Icon(
                                    item.kind == GuestKind.vm
                                        ? Icons.desktop_windows_outlined
                                        : Icons.inventory_2_outlined,
                                  ),
                                  Text(
                                    item.name,
                                    style: Theme.of(
                                      context,
                                    ).textTheme.titleLarge,
                                  ),
                                  StatusTag(
                                    label:
                                        '${session.scenario.isCurrent ? '' : 'Last-known '}${item.running ? 'Running' : 'Stopped'}',
                                    icon: session.scenario.isCurrent
                                        ? Icons.circle
                                        : Icons.history,
                                    iconColor: session.scenario.isCurrent
                                        ? item.running
                                              ? Theme.of(
                                                  context,
                                                ).colorScheme.connectionOnline
                                              : Theme.of(
                                                  context,
                                                ).colorScheme.resourceStopped
                                        : null,
                                  ),
                                ],
                              ),
                              const SizedBox(height: 12),
                              Text(
                                '${item.kind.shortLabel} · ${item.id} · ${item.nodeId}',
                              ),
                              const SizedBox(height: 8),
                              Text(
                                'Memory ${item.memoryUsedGiB} / ${item.memoryTotalGiB.toInt()} GiB · CPU ${(item.cpu * 100).round()}%',
                              ),
                              const SizedBox(height: 14),
                              OutlinedButton(
                                onPressed: () =>
                                    context.push('/guests/${item.routeId}'),
                                child: Text('${item.kind.shortLabel} details'),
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

class _GuestDetails extends ConsumerWidget {
  const _GuestDetails({
    required this.guest,
    required this.current,
    required this.sampleTime,
  });
  final GuestResource guest;
  final bool current;
  final String sampleTime;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      CompanionPanel(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            StatusTag(
              label:
                  '${current ? '' : 'Last-known '}${guest.running ? 'Running' : 'Stopped'}',
              icon: current ? Icons.circle : Icons.history,
              iconColor: current
                  ? guest.running
                        ? Theme.of(context).colorScheme.connectionOnline
                        : Theme.of(context).colorScheme.resourceStopped
                  : null,
            ),
            const SizedBox(height: 14),
            Text(
              '${guest.kind.label} · ${guest.id}',
              style: Theme.of(context).textTheme.titleMedium,
            ),
            const SizedBox(height: 8),
            Text(
              guest.hasMemoryHeadsUp
                  ? 'Memory was ${(guest.memoryFraction * 100).round()}% of the allocation in this sample. Check your workload before making changes.'
                  : 'A closer look at this VM or LXC’s sample resource allocation.',
            ),
          ],
        ),
      ),
      const SizedBox(height: 24),
      TileGrid(
        children: [
          MetricTile(
            label: 'CPU',
            value: '${(guest.cpu * 100).round()}%',
            detail: 'Demo utilization',
            icon: Icons.speed,
            fraction: guest.cpu,
          ),
          MetricTile(
            label: 'Memory',
            value: '${guest.memoryUsedGiB} GiB',
            detail: 'Of ${guest.memoryTotalGiB.toInt()} GiB allocated',
            icon: Icons.memory,
            fraction: guest.memoryUsedGiB / guest.memoryTotalGiB,
          ),
          MetricTile(
            label: 'Disk allocation',
            value: '${guest.diskGiB.toInt()} GiB',
            detail: 'Sample allocation · usage unavailable',
            icon: Icons.storage,
          ),
        ],
      ),
      const SizedBox(height: 24),
      CompanionPanel(
        title: 'A few details',
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            DetailLine('Type and ID', '${guest.kind.label} ${guest.id}'),
            const SizedBox(height: 6),
            TextButton.icon(
              onPressed: () => context.push('/nodes/${guest.nodeId}'),
              icon: const Icon(Icons.dns_outlined),
              label: Text('Node · ${guest.nodeId}'),
            ),
            DetailLine(
              'IP address',
              guest.address ?? 'Unavailable in this sample',
            ),
            DetailLine('Uptime', guest.uptime),
            DetailLine('Snapshot', sampleTime),
          ],
        ),
      ),
      const SizedBox(height: 24),
      GuestActionsPanel(
        demo: true,
        fresh: current,
        guest: LiveGuest(
          connectionId: ref.watch(companionProvider).activeProfile!.id,
          id: guest.id,
          kind: guest.kind,
          node: guest.nodeId,
          name: guest.name,
          status: guest.running ? GuestStatus.running : GuestStatus.stopped,
          template: false,
          metrics: const ResourceMetrics(),
        ),
      ),
    ],
  );
}
