import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/live_inventory_controller.dart';
import '../domain/live_inventory.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';

String percent(double? value) =>
    value == null ? 'Unavailable' : '${(value * 100).toStringAsFixed(1)}%';
String bytes(int? value) {
  if (value == null) return 'Unavailable';
  if (value < 1024) return '$value B';
  const units = ['KiB', 'MiB', 'GiB', 'TiB', 'PiB'];
  var amount = value / 1024;
  var unit = 0;
  while (amount >= 1024 && unit < units.length - 1) {
    amount /= 1024;
    unit++;
  }
  return '${amount.toStringAsFixed(1)} ${units[unit]}';
}

String uptime(int? seconds) {
  if (seconds == null) return 'Unavailable';
  final days = seconds ~/ 86400,
      hours = seconds % 86400 ~/ 3600,
      minutes = seconds % 3600 ~/ 60;
  return '${days > 0 ? '${days}d ' : ''}${hours}h ${minutes}m';
}

String memory(ResourceMetrics metrics) =>
    metrics.memory == null || metrics.maxMemory == null
    ? 'Unavailable'
    : '${bytes(metrics.memory)} / ${bytes(metrics.maxMemory)}';

String _refreshCadence(Duration interval) {
  if (interval.inSeconds % 60 == 0 && interval.inMinutes > 0) {
    return interval.inMinutes == 1 ? 'minute' : '${interval.inMinutes} minutes';
  }
  return interval.inSeconds == 1 ? 'second' : '${interval.inSeconds} seconds';
}

class LiveInventoryFrame extends ConsumerWidget {
  const LiveInventoryFrame({
    super.key,
    required this.title,
    required this.subtitle,
    required this.builder,
    this.back,
    this.showConnectionDetails = true,
  });
  final bool showConnectionDetails;
  final String title, subtitle;
  final String? back;
  final Widget Function(LiveInventory data, bool fresh) builder;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final resource = ref.watch(liveInventoryProvider);
    final live = ref.watch(liveConnectionProvider);
    final profile = ref.watch(companionProvider).activeProfile;
    final interval = ref.watch(inventoryRefreshPolicyProvider).interval;
    final data = resource.snapshot;
    final fresh = resource.fresh && live.connected;
    final privileges = live.verification?.permissions.values
        .expand((p) => p)
        .toSet();
    final missingAudit = privileges == null
        ? <String>[]
        : [
            if (!privileges.contains('VM.Audit'))
              'VM.Audit (VM/LXC visibility)',
            if (!privileges.contains('Sys.Audit')) 'Sys.Audit (node metrics)',
          ];
    final recheckAccess =
        missingAudit.isNotEmpty ||
        resource.failure?.problem == ConnectionProblem.permission;
    final refreshButton = OutlinedButton.icon(
      key: const Key('resource-refresh'),
      onPressed: resource.loading || live.busy || !resource.monitoring
          ? null
          : () => ref
                .read(liveInventoryProvider.notifier)
                .refresh(reconnect: !live.connected || recheckAccess),
      icon: resource.loading || live.busy
          ? const SizedBox.square(
              dimension: 18,
              child: CircularProgressIndicator(strokeWidth: 2),
            )
          : const Icon(Icons.refresh),
      label: Text(
        live.connected
            ? recheckAccess
                  ? 'Recheck access'
                  : 'Refresh now'
            : 'Reconnect and refresh',
      ),
    );
    final refreshHint = data == null
        ? 'Refresh your server’s inventory'
        : '${fresh ? 'Updated' : 'Last successful read'} ${data.checkedAt.toLocal().toString().split('.').first}';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (back != null)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => context.go(back!),
              icon: const Icon(Icons.arrow_back),
              label: Text(switch (back) {
                '/nodes' => 'All nodes',
                '/home' => 'Home',
                '/home/storage' => 'All storage',
                _ => 'VMs & LXCs',
              }),
            ),
          ),
        PageHeading(
          title: title,
          subtitle: subtitle,
          action: showConnectionDetails
              ? null
              : Tooltip(message: refreshHint, child: refreshButton),
        ),
        if (showConnectionDetails) ...[
          CompanionPanel(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 12,
                  runSpacing: 10,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(
                      profile?.name ?? 'Your server',
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                    StatusTag(
                      label: live.label,
                      icon: live.connected ? Icons.link : Icons.link_off,
                      warning: !live.connected,
                    ),
                    if (live.connected &&
                        live.verification?.activeUrl ==
                            live.saved?.localBackup?.url)
                      const StatusTag(
                        label: 'Using local backup',
                        icon: Icons.home_outlined,
                      ),
                  ],
                ),
                const SizedBox(height: 10),
                Text(
                  live.connected ? 'Active address' : 'Saved primary',
                  style: Theme.of(context).textTheme.labelMedium,
                ),
                SelectableText(
                  live.verification?.activeUrl ??
                      live.saved?.primary.url ??
                      'Unavailable',
                ),
                if (live.connected) ...[
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 8,
                    children: [
                      Text(
                        'Proxmox VE version',
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                      Text(
                        live.verification!.version,
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                    ],
                  ),
                ],
                if (data != null) ...[
                  Text(
                    '${fresh ? 'Updated' : 'Last successful read'} ${data.checkedAt.toLocal().toString().split('.').first}',
                    key: const Key('resource-timestamp'),
                  ),
                  if (data.sourceUrl != live.verification?.activeUrl)
                    DetailLine('Last data came from', data.sourceUrl),
                ],
                const SizedBox(height: 8),
                Text(
                  resource.monitoring
                      ? 'Auto-refresh · every ${_refreshCadence(interval)} while visible.'
                      : 'Refresh paused. Return to a resource screen to get current data.',
                ),
                const SizedBox(height: 14),
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  children: [
                    refreshButton,
                    TextButton(
                      onPressed: () => context.go('/connections'),
                      child: const Text('Connection settings'),
                    ),
                  ],
                ),
                if (resource.loading || live.busy) ...[
                  const SizedBox(height: 12),
                  const LinearProgressIndicator(),
                ],
              ],
            ),
          ),
          const SizedBox(height: 16),
        ],
        if (live.connected && missingAudit.isNotEmpty) ...[
          MessagePanel(
            title: 'Your token’s access is limited.',
            message:
                'Proxmox reported no ${missingAudit.join(' or ')} grant. For full read-only visibility, assign PVEAuditor at / with Propagate to both the user and its API token. Keep Privilege Separation enabled, then select Recheck access.',
            action: TextButton(
              onPressed: () => showDialog<void>(
                context: context,
                builder: (_) => const ApiConnectionHelpDialog(),
              ),
              child: const Text('Connection help'),
            ),
          ),
          const SizedBox(height: 16),
        ],
        if (resource.failure != null || live.failure != null) ...[
          MessagePanel(
            title: switch ((resource.failure ?? live.failure)?.problem) {
              ConnectionProblem.permission => 'Let’s check your permissions.',
              ConnectionProblem.authentication => 'Your token needs a look.',
              ConnectionProblem.certificate ||
              ConnectionProblem.certificateChanged =>
                'Review the server certificate.',
              _ => 'I couldn’t get a fresh read.',
            },
            message: (resource.failure ?? live.failure)!.message,
            action: TextButton(
              onPressed: () => showDialog<void>(
                context: context,
                builder: (_) => const ApiConnectionHelpDialog(),
              ),
              child: const Text('Connection help'),
            ),
          ),
          const SizedBox(height: 16),
        ],
        if (data == null)
          MessagePanel(
            title: resource.loading || live.busy
                ? 'Getting to know your lab…'
                : 'Ready when you are.',
            message: resource.loading || live.busy
                ? 'Reading the nodes, VMs and LXCs visible to your token.'
                : 'Reconnect to read your server’s inventory. Your saved connection stays on this device.',
            busy: resource.loading || live.busy,
          )
        else ...[
          if (!fresh) ...[
            const MessagePanel(
              title: 'These are last-known values.',
              message:
                  'The last successful inventory is shown below. Current health and VM/LXC state are unconfirmed until the next successful refresh.',
              icon: Icons.history,
            ),
            const SizedBox(height: 16),
          ],
          if (data.partial) ...[
            MessagePanel(
              title: 'Some information couldn’t be read.',
              message:
                  '${data.skippedRows} invalid or duplicate resource records skipped; ${data.invalidMetrics} invalid metrics left unavailable. Counts may be incomplete.',
            ),
            const SizedBox(height: 16),
          ],
          builder(data, fresh),
          const SizedBox(height: 18),
          Text(
            'Only resources visible to this API token are included. Missing metrics can mean limited permissions or unavailable server statistics; they are never assumed to be zero. Proxmox may return cached statistics even after a successful refresh.',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
      ],
    );
  }
}

class LiveHomePage extends StatelessWidget {
  const LiveHomePage({super.key});
  @override
  Widget build(BuildContext context) => LiveInventoryFrame(
    title: 'Hey, welcome home.',
    showConnectionDetails: false,
    subtitle:
        'A little perspective on your lab. And a hand with what comes next.',
    builder: (data, fresh) {
      final online = data.nodes
          .where((n) => n.status == NodeStatus.online)
          .length;
      final offline = data.nodes
          .where((n) => n.status == NodeStatus.offline)
          .length;
      final unknown = data.nodes
          .where((n) => n.status == NodeStatus.unknown)
          .length;
      final totals = data.onlineTotals;
      final attention = data.guests
          .where(
            (g) =>
                !g.template &&
                g.status == GuestStatus.running &&
                g.metrics.memoryFraction != null &&
                g.metrics.memoryFraction! >= .85,
          )
          .toList();
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          TileGrid(
            children: [
              MetricTile(
                label: 'Visible nodes',
                value: '$online / ${data.nodes.length} online',
                detail: '$offline offline · $unknown unknown',
                icon: Icons.dns_outlined,
              ),
              MetricTile(
                label: 'VMs & LXCs',
                value: '${data.running} running',
                detail:
                    '${data.stopped} stopped · ${data.unknown} unknown · ${data.guests.where((g) => g.template).length} templates',
                icon: Icons.widgets_outlined,
              ),
              MetricTile(
                label: 'Node CPU',
                value: percent(totals.cpu),
                detail: 'Online nodes · weighted by CPU count',
                icon: Icons.speed,
                fraction: totals.cpu,
              ),
              MetricTile(
                label: 'Node memory',
                value: memory(totals),
                detail: 'Online nodes with complete memory data',
                icon: Icons.memory,
                fraction: totals.memoryFraction,
              ),
            ],
          ),
          const SizedBox(height: 24),
          CompanionPanel(
            title: fresh
                ? 'A hand with what comes next.'
                : 'Pick up where you left off.',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (fresh && offline > 0)
                  Text(
                    '$offline visible ${offline == 1 ? 'node is' : 'nodes are'} reporting offline. Open Nodes to inspect the affected hosts.',
                  ),
                if (fresh && unknown > 0)
                  Text(
                    '$unknown visible ${unknown == 1 ? 'node has' : 'nodes have'} an unknown status. Their health is unconfirmed.',
                  ),
                if (fresh && attention.isNotEmpty) ...[
                  Text(
                    '${attention.first.name} is using ${percent(attention.first.metrics.memoryFraction)} of its configured memory.',
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    'Proxmie flags reported memory at 85% or above as a heads-up. This alone does not diagnose a problem.',
                  ),
                  TextButton(
                    onPressed: () =>
                        context.push('/guests/${attention.first.routeId}'),
                    child: const Text('Take a closer look'),
                  ),
                ] else if (offline == 0 && unknown == 0)
                  const Text(
                    'Find a VM or LXC, inspect a host, or check the details behind a metric.',
                  ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  children: [
                    FilledButton.icon(
                      onPressed: () => context.go('/nodes'),
                      icon: const Icon(Icons.dns_outlined),
                      label: const Text('Explore nodes'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () => context.go('/guests'),
                      icon: const Icon(Icons.search),
                      label: const Text('Find a VM or LXC'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () => context.go('/home/storage'),
                      icon: const Icon(Icons.storage_outlined),
                      label: const Text('Storage and backups'),
                    ),
                  ],
                ),
              ],
            ),
          ),
          if (data.nodes.isEmpty && data.guests.isEmpty) ...[
            const SizedBox(height: 16),
            const MessagePanel(
              title: 'No resources are visible yet.',
              message:
                  'A successful empty read does not prove the cluster is empty. Check VM.Audit and Sys.Audit for both the token and its user using Connection help.',
            ),
          ],
        ],
      );
    },
  );
}

class _ResourceStatus extends StatelessWidget {
  const _ResourceStatus(this.label, this.fresh, {this.warning = false});
  final String label;
  final bool fresh, warning;
  @override
  Widget build(BuildContext context) => StatusTag(
    label: fresh ? label : 'Last-known $label',
    icon: !fresh
        ? Icons.history
        : warning
        ? Icons.info_outline
        : label == 'running' ||
              label == 'stopped' ||
              label == 'online' ||
              label == 'offline'
        ? Icons.circle
        : Icons.circle_outlined,
    iconColor: !fresh || warning
        ? null
        : switch (label) {
            'running' ||
            'online' => Theme.of(context).colorScheme.connectionOnline,
            'stopped' ||
            'offline' => Theme.of(context).colorScheme.resourceStopped,
            _ => null,
          },
    warning: warning || !fresh,
  );
}

class ResourceMetricTiles extends StatelessWidget {
  const ResourceMetricTiles({
    super.key,
    required this.metrics,
    this.node = false,
  });
  final ResourceMetrics metrics;
  final bool node;
  @override
  Widget build(BuildContext context) => TileGrid(
    children: [
      MetricTile(
        label: 'CPU use',
        value: percent(metrics.cpu),
        detail: metrics.cpus == null
            ? 'CPU count unavailable'
            : '${metrics.cpus} ${node ? 'logical CPUs' : 'configured CPUs'}',
        icon: Icons.speed,
        fraction: metrics.cpu,
      ),
      MetricTile(
        label: 'Memory',
        value: memory(metrics),
        detail: 'Server-reported use / capacity',
        icon: Icons.memory,
        fraction: metrics.memoryFraction,
      ),
      MetricTile(
        label: node ? 'Root filesystem' : 'Root disk capacity',
        value: bytes(metrics.maxDisk),
        detail: node
            ? '${bytes(metrics.disk)} used'
            : 'Inventory capacity · excludes other disks',
        icon: Icons.storage_outlined,
      ),
      MetricTile(
        label: 'Uptime',
        value: uptime(metrics.uptime),
        detail: 'Server-reported duration',
        icon: Icons.schedule,
      ),
    ],
  );
}

class LiveNodesPage extends StatelessWidget {
  const LiveNodesPage({super.key, this.nodeId});
  final String? nodeId;
  @override
  Widget build(BuildContext context) => LiveInventoryFrame(
    title: nodeId ?? 'The heart of your lab.',
    subtitle: 'Hosts and the VMs and LXCs they look after.',
    back: nodeId == null ? null : '/nodes',
    builder: (data, fresh) {
      final matches = data.nodes.where((n) => n.name == nodeId).toList();
      if (nodeId != null) {
        if (matches.isEmpty) {
          return const MessagePanel(
            title: 'Node not visible.',
            message:
                'This node is absent from the selected server’s current inventory. It may be removed or outside this token’s access.',
          );
        }
        final node = matches.first;
        final guests = data.guests.where((g) => g.node == node.name).toList();
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Align(
              alignment: Alignment.centerLeft,
              child: _ResourceStatus(
                node.status.name,
                fresh,
                warning: node.status != NodeStatus.online,
              ),
            ),
            const SizedBox(height: 16),
            ResourceMetricTiles(metrics: node.metrics, node: true),
            const SizedBox(height: 20),
            CompanionPanel(
              title: '${guests.length} visible VMs & LXCs on this node',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (guests.isEmpty)
                    const Text(
                      'No VMs or LXCs are visible to this token on this host.',
                    ),
                  for (final guest in guests)
                    _GuestLink(guest: guest, fresh: fresh),
                ],
              ),
            ),
          ],
        );
      }
      if (data.nodes.isEmpty) {
        return const MessagePanel(
          title: 'No nodes are visible.',
          message:
              'Check your connection’s permissions. A missing node is not assumed to be offline or healthy.',
        );
      }
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final node in data.nodes) ...[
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
                        node.name,
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                      _ResourceStatus(
                        node.status.name,
                        fresh,
                        warning: node.status != NodeStatus.online,
                      ),
                    ],
                  ),
                  const SizedBox(height: 14),
                  Text(
                    'CPU ${percent(node.metrics.cpu)} · Memory ${memory(node.metrics)}',
                  ),
                  const SizedBox(height: 8),
                  Text('Uptime ${uptime(node.metrics.uptime)}'),
                  const SizedBox(height: 14),
                  OutlinedButton(
                    onPressed: () => context.push(
                      '/nodes/${Uri.encodeComponent(node.name)}',
                    ),
                    child: Text('Explore ${node.name}'),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 16),
          ],
        ],
      );
    },
  );
}

class _GuestLink extends StatelessWidget {
  const _GuestLink({required this.guest, required this.fresh});
  final LiveGuest guest;
  final bool fresh;
  @override
  Widget build(BuildContext context) {
    final metrics = guest.metrics;
    final active = !guest.template && guest.status == GuestStatus.running;
    final configuredCpus = metrics.cpus == null
        ? 'CPU count unavailable'
        : '${metrics.cpus} configured ${metrics.cpus == 1 ? 'CPU' : 'CPUs'}';
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 12,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(guest.name, style: Theme.of(context).textTheme.titleMedium),
              _ResourceStatus(
                guest.template ? 'template' : guest.status.name,
                fresh,
                warning: !guest.template && guest.status == GuestStatus.unknown,
              ),
            ],
          ),
          const SizedBox(height: 8),
          Text('${guest.kind.shortLabel} ${guest.id} · ${guest.node}'),
          if (guest.pool != null) Text('Pool · ${guest.pool}'),
          if (guest.lock != null) Text('Server lock: ${guest.lock}'),
          if (guest.tags.isNotEmpty) ...[
            const SizedBox(height: 10),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final tag in guest.tags)
                  StatusTag(label: tag, icon: Icons.sell_outlined),
              ],
            ),
          ],
          const SizedBox(height: 8),
          const Divider(),
          const SizedBox(height: 12),
          Wrap(
            spacing: 16,
            runSpacing: 18,
            children: [
              _GuestStat(
                label: 'CPU',
                value: active
                    ? percent(metrics.cpu)
                    : metrics.cpus == null
                    ? 'Unavailable'
                    : '${metrics.cpus} ${metrics.cpus == 1 ? 'CPU' : 'CPUs'}',
                detail: active ? configuredCpus : 'Configured',
                fraction: active ? metrics.cpu : null,
              ),
              _GuestStat(
                label: 'Memory',
                value: bytes(active ? metrics.memory : metrics.maxMemory),
                detail: active ? 'of ${bytes(metrics.maxMemory)}' : 'Allocated',
                fraction: active ? metrics.memoryFraction : null,
              ),
              _GuestStat(
                label: 'Root disk',
                value: bytes(metrics.maxDisk),
                detail:
                    guest.kind == GuestKind.container && metrics.disk != null
                    ? '${bytes(metrics.disk)} used'
                    : 'Capacity · root image only',
              ),
              _GuestStat(
                label: 'Uptime',
                value: uptime(metrics.uptime),
                detail: 'Since start',
              ),
              _GuestStat(
                label: 'Network received',
                value: bytes(metrics.netIn),
                detail: 'Total since start',
              ),
              _GuestStat(
                label: 'Network sent',
                value: bytes(metrics.netOut),
                detail: 'Total since start',
              ),
            ],
          ),
          if (!active) ...[
            const SizedBox(height: 16),
            Text(
              guest.template
                  ? 'Templates have no current usage.'
                  : guest.status == GuestStatus.unknown
                  ? 'Current usage wasn’t reported by the server.'
                  : 'Current usage is available while running.',
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ],
          const SizedBox(height: 12),
          TextButton(
            onPressed: () => context.push('/guests/${guest.routeId}'),
            child: Text('${guest.kind.shortLabel} details'),
          ),
        ],
      ),
    );
  }
}

class _GuestStat extends StatelessWidget {
  const _GuestStat({
    required this.label,
    required this.value,
    required this.detail,
    this.fraction,
  });
  final String label, value, detail;
  final double? fraction;
  @override
  Widget build(BuildContext context) => SizedBox(
    width: 136 * MediaQuery.textScalerOf(context).scale(16) / 16,
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label, style: Theme.of(context).textTheme.labelMedium),
        const SizedBox(height: 6),
        Text(value, style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 4),
        Text(
          detail,
          style: Theme.of(context).textTheme.bodySmall?.copyWith(
            color: Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
        if (fraction != null) ...[
          const SizedBox(height: 8),
          Semantics(
            label: '$label usage',
            value: '${(fraction! * 100).round()} percent',
            child: ExcludeSemantics(
              child: LinearProgressIndicator(
                value: fraction!.clamp(0, 1),
                minHeight: 4,
                borderRadius: BorderRadius.circular(8),
              ),
            ),
          ),
        ],
      ],
    ),
  );
}

enum _Filter { all, running, stopped, templates, unknown }

class LiveGuestsPage extends StatefulWidget {
  const LiveGuestsPage({super.key, this.guestId});
  final String? guestId;
  @override
  State<LiveGuestsPage> createState() => _LiveGuestsPageState();
}

class _LiveGuestsPageState extends State<LiveGuestsPage> {
  final _search = TextEditingController();
  GuestKind? _kind;
  _Filter _filter = _Filter.all;
  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => LiveInventoryFrame(
    title: widget.guestId == null ? 'Your VMs & LXCs.' : 'VM / LXC details',
    subtitle: 'Your VMs and LXCs, a little easier to find.',
    back: widget.guestId == null ? null : '/guests',
    builder: (data, fresh) {
      if (widget.guestId != null) {
        final matches = data.guests
            .where((g) => g.routeId == widget.guestId)
            .toList();
        if (matches.isEmpty) {
          return const MessagePanel(
            title: 'VM or LXC not visible.',
            message:
                'This VM or LXC is absent from the selected server’s inventory. It may have been removed or its permissions changed.',
          );
        }
        final guest = matches.first;
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            CompanionPanel(
              title: guest.name,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  _ResourceStatus(
                    guest.template ? 'template' : guest.status.name,
                    fresh,
                    warning:
                        !guest.template && guest.status == GuestStatus.unknown,
                  ),
                  const SizedBox(height: 16),
                  DetailLine('Type and ID', '${guest.kind.label} ${guest.id}'),
                  DetailLine('Node', guest.node),
                  if (guest.pool != null) DetailLine('Pool', guest.pool!),
                  if (guest.tags.isNotEmpty)
                    DetailLine('Tags', guest.tags.join(', ')),
                  if (guest.lock != null)
                    DetailLine('Server lock', guest.lock!),
                  TextButton(
                    onPressed: () => context.push(
                      '/nodes/${Uri.encodeComponent(guest.node)}',
                    ),
                    child: const Text('Explore its node'),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 20),
            ResourceMetricTiles(metrics: guest.metrics),
            const SizedBox(height: 20),
            CompanionPanel(
              title: 'Network & disk activity',
              child: Wrap(
                spacing: 24,
                runSpacing: 20,
                children: [
                  _GuestStat(
                    label: 'Network received',
                    value: bytes(guest.metrics.netIn),
                    detail: 'Total since start',
                  ),
                  _GuestStat(
                    label: 'Network sent',
                    value: bytes(guest.metrics.netOut),
                    detail: 'Total since start',
                  ),
                  _GuestStat(
                    label: 'Disk read',
                    value: bytes(guest.metrics.diskRead),
                    detail: 'Total since start',
                  ),
                  _GuestStat(
                    label: 'Disk written',
                    value: bytes(guest.metrics.diskWrite),
                    detail: 'Total since start',
                  ),
                ],
              ),
            ),
            const SizedBox(height: 20),
            GuestActionsPanel(
              key: ValueKey('actions/${guest.key}'),
              guest: guest,
              fresh: fresh,
            ),
            const SizedBox(height: 18),
            const Text(
              'This read-only inventory does not provide IP addresses, QEMU agent health or all disk allocations. Stopped, unknown and template entries have no current usage metrics.',
            ),
          ],
        );
      }
      final query = _search.text.trim().toLowerCase();
      final filtered = data.guests
          .where(
            (g) =>
                (_kind == null || g.kind == _kind) &&
                (g.name.toLowerCase().contains(query) ||
                    g.id.toString().contains(query) ||
                    g.node.toLowerCase().contains(query) ||
                    (g.pool?.toLowerCase().contains(query) ?? false) ||
                    g.tags.any((tag) => tag.toLowerCase().contains(query))) &&
                switch (_filter) {
                  _Filter.all => true,
                  _Filter.templates => g.template,
                  _Filter.running =>
                    !g.template && g.status == GuestStatus.running,
                  _Filter.stopped =>
                    !g.template && g.status == GuestStatus.stopped,
                  _Filter.unknown =>
                    !g.template && g.status == GuestStatus.unknown,
                },
          )
          .toList();
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          TextField(
            controller: _search,
            key: const Key('live-guest-search'),
            onChanged: (_) => setState(() {}),
            decoration: InputDecoration(
              labelText: 'Find a VM or LXC',
              hintText: 'Name, ID, node, pool or tag',
              prefixIcon: const Icon(Icons.search),
              suffixIcon: query.isEmpty
                  ? null
                  : IconButton(
                      tooltip: 'Clear search',
                      onPressed: () => setState(_search.clear),
                      icon: const Icon(Icons.close),
                    ),
            ),
          ),
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => context.push('/guests/activity'),
              icon: const Icon(Icons.history),
              label: const Text('Activity'),
            ),
          ),
          const SizedBox(height: 14),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              ChoiceChip(
                label: const Text('All types'),
                selected: _kind == null,
                onSelected: (_) => setState(() => _kind = null),
              ),
              for (final kind in GuestKind.values)
                ChoiceChip(
                  label: Text(kind.pluralLabel),
                  selected: _kind == kind,
                  onSelected: (_) => setState(() => _kind = kind),
                ),
            ],
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final filter in _Filter.values)
                ChoiceChip(
                  label: Text(
                    '${filter.name[0].toUpperCase()}${filter.name.substring(1)}',
                  ),
                  selected: _filter == filter,
                  onSelected: (_) => setState(() => _filter = filter),
                ),
            ],
          ),
          const SizedBox(height: 18),
          Text(
            '${filtered.length} of ${data.guests.length} visible VMs & LXCs',
          ),
          const SizedBox(height: 14),
          if (filtered.isEmpty)
            MessagePanel(
              title: data.guests.isEmpty
                  ? 'No VMs or LXCs are visible.'
                  : 'No matches yet.',
              message: data.guests.isEmpty
                  ? 'Check VM.Audit for both the token and its user. VMs and LXCs outside your access are omitted by Proxmox.'
                  : 'Try another name, ID, node or filter.',
            ),
          TileGrid(
            maxColumns: 2,
            minTileWidth: 440,
            children: [
              for (final guest in filtered)
                CompanionPanel(
                  key: ValueKey(guest.key),
                  child: _GuestLink(guest: guest, fresh: fresh),
                ),
            ],
          ),
        ],
      );
    },
  );
}
