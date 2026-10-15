import 'package:proxmie/features/guest_management/presentation/guest_editor_panel.dart';
import 'package:proxmie/features/guest_reuse/presentation/clone_guest_page.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/guest_filters.dart';
import '../application/live_inventory_controller.dart';
import '../domain/live_inventory.dart';
import '../domain/saved_guest_filter.dart';
import 'package:proxmie/features/console/presentation/console_entry_panel.dart';
import 'package:proxmie/features/storage/presentation/guest_backups_panel.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/brief/presentation/lab_brief_panel.dart';
import 'package:proxmie/features/journal/application/node_journal_controller.dart';
import 'package:proxmie/features/maintenance/presentation/maintenance_panel.dart';
import 'service_canvas_overview.dart';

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

class LiveInventoryFrame extends ConsumerWidget {
  const LiveInventoryFrame({
    super.key,
    required this.title,
    required this.subtitle,
    required this.builder,
    this.back,
    this.heading,
  });
  final String title, subtitle;
  final String? back;
  final Widget? heading;
  final Widget Function(LiveInventory data, bool fresh) builder;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final resource = ref.watch(liveInventoryProvider);
    final live = ref.watch(liveConnectionProvider);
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
                _ when back!.startsWith('/home/storage/') => 'This storage',
                _ => 'VMs & LXCs',
              }),
            ),
          ),
        heading ?? PageHeading(title: title, subtitle: subtitle),
        if (live.connected && missingAudit.isNotEmpty) ...[
          MessagePanel(
            title: 'Your account’s access is limited.',
            message:
                'Proxmox reported no ${missingAudit.join(' or ')} grant. For full read-only visibility, assign PVEAuditor at / with Propagate to the user, and to its token if using one. Keep token Privilege Separation enabled. Open Connected and refresh to recheck access.',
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
              ConnectionProblem.authentication => 'Your sign-in needs a look.',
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
            title: live.saved == null && !live.busy
                ? 'Let’s find your way home.'
                : resource.loading || live.busy
                ? 'Getting to know your lab…'
                : 'Ready when you are.',
            message: live.saved == null && !live.busy
                ? 'Connect your Proxmox server to see your nodes, VMs, LXCs and storage.'
                : resource.loading || live.busy
                ? 'Reading the nodes, VMs and LXCs visible to your sign-in.'
                : 'Reconnect to read your server’s inventory. Your saved connection stays on this device.',
            busy: resource.loading || live.busy,
            action: live.saved == null && !live.busy
                ? FilledButton(
                    onPressed: () => context.go('/'),
                    child: const Text('Connect your server'),
                  )
                : null,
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
            'Only resources visible to this sign-in are included. Missing metrics can mean limited permissions or unavailable server statistics; they are never assumed to be zero. Proxmox may return cached statistics even after a successful refresh.',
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
    title: t.home.title,
    subtitle: '',
    heading: const ServiceCanvasHeading(),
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
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ServiceCanvasResourceStrip(
            children: [
              ServiceCanvasMetric(
                label: t.serviceCanvas.visibleNodes,
                value: '$online / ${data.nodes.length} online',
                detail: '$offline offline · $unknown unknown',
                onTap: () => context.go('/nodes'),
              ),
              ServiceCanvasMetric(
                label: t.serviceCanvas.guests,
                value: '${data.running} running',
                detail:
                    '${data.stopped} stopped · ${data.unknown} unknown · ${data.guests.where((g) => g.template).length} templates',
                onTap: () => context.go('/guests'),
              ),
              ServiceCanvasMetric(
                label: t.serviceCanvas.nodeCpu,
                value: percent(totals.cpu),
                detail: 'Online nodes · weighted by CPU count',
                onTap: () => context.go('/nodes'),
                fraction: totals.cpu,
                showDetail: false,
              ),
              ServiceCanvasMetric(
                label: t.serviceCanvas.nodeMemory,
                value: _canvasMemory(totals),
                detail: 'Online nodes with complete memory data',
                onTap: () => context.go('/nodes'),
                fraction: totals.memoryFraction,
                showDetail: false,
              ),
            ],
          ),
          const SizedBox(height: 32),
          const LabBriefPanel(),
          const SizedBox(height: 28),
          const Divider(),
          const SizedBox(height: 20),
          LayoutBuilder(
            builder: (context, box) {
              final storage = Align(
                alignment: Alignment.centerLeft,
                child: TextButton.icon(
                  onPressed: () => context.go('/home/storage'),
                  icon: const Icon(Icons.storage_outlined),
                  label: Text(t.serviceCanvas.storageAndBackups),
                ),
              );
              const maintenance = MaintenancePanel(compact: true);
              final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
              return box.maxWidth >= 640 * scale
                  ? Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(child: storage),
                        const SizedBox(width: 32),
                        const Expanded(child: maintenance),
                      ],
                    )
                  : Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        storage,
                        const SizedBox(height: 20),
                        maintenance,
                      ],
                    );
            },
          ),
          if (data.nodes.isEmpty && data.guests.isEmpty) ...[
            const SizedBox(height: 16),
            const MessagePanel(
              title: 'No resources are visible yet.',
              message:
                  'A successful empty read does not prove the cluster is empty. Check VM.Audit and Sys.Audit for your sign-in using Connection help.',
            ),
          ],
        ],
      );
    },
  );
}

String _canvasMemory(ResourceMetrics metrics) {
  if (metrics.memory == null || metrics.maxMemory == null) {
    return memory(metrics);
  }
  final used = bytes(metrics.memory).split(' ');
  final limit = bytes(metrics.maxMemory).split(' ');
  return used.length == 2 && limit.length == 2 && used.last == limit.last
      ? '${used.first} / ${limit.join(' ')}'
      : memory(metrics);
}

class _ResourceStatus extends StatelessWidget {
  const _ResourceStatus(
    this.label,
    this.fresh, {
    this.warning = false,
    this.compact = false,
  });
  final String label;
  final bool fresh, warning, compact;
  @override
  Widget build(BuildContext context) {
    if (compact) {
      final colors = Theme.of(context).colorScheme;
      final color = !fresh || warning
          ? colors.onSurfaceVariant
          : switch (label) {
              'running' => colors.connectionOnline,
              'stopped' => colors.resourceStopped,
              _ => colors.onSurfaceVariant,
            };
      return Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(
            !fresh
                ? Icons.history
                : warning
                ? Icons.info_outline
                : Icons.circle,
            size: 12,
            color: color,
          ),
          const SizedBox(width: 6),
          Flexible(
            child: Text(
              fresh ? label : 'Last-known $label',
              style: Theme.of(
                context,
              ).textTheme.labelMedium?.copyWith(color: color),
            ),
          ),
        ],
      );
    }
    return StatusTag(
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
                'This node is absent from the selected server’s current inventory. It may be removed or outside this sign-in’s access.',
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
            const SizedBox(height: 16),
            JournalStatusTile(node: node.name),
            const SizedBox(height: 20),
            CompanionPanel(
              title: '${guests.length} visible VMs & LXCs on this node',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (guests.isEmpty)
                    const Text(
                      'No VMs or LXCs are visible to this sign-in on this host.',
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

/// Node journal card in the metric-tile style. It shows only the account —
/// how many reviewed findings the bounded read grouped, never their text.
/// The details live in the journal viewer; here nothing is claimed when no
/// read has happened, permission is missing, or the read failed.
class JournalStatusTile extends ConsumerStatefulWidget {
  const JournalStatusTile({super.key, required this.node});
  final String node;

  @override
  ConsumerState<JournalStatusTile> createState() => _JournalStatusTileState();
}

class _JournalStatusTileState extends ConsumerState<JournalStatusTile> {
  String? _loadedNode;

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(nodeJournalProvider);
    final live = ref.watch(liveConnectionProvider);
    // Load once per node visit, matching the viewer page's behavior; every
    // later read stays explicit.
    if (_loadedNode != widget.node &&
        !state.loading &&
        live.connected &&
        live.saved != null) {
      _loadedNode = widget.node;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) ref.read(nodeJournalProvider.notifier).load(widget.node);
      });
    }
    final theme = Theme.of(context);
    final iconColor = theme.colorScheme.primary;
    final (value, detail) = switch (state) {
      JournalState(loading: true) => (
        'Checking…',
        'Reading the bounded window',
      ),
      JournalState(monitored: false, permissionChecked: true) => (
        'Not monitored',
        'This sign-in cannot read the journal — not zero errors',
      ),
      JournalState(failure: != null) => (
        'Unavailable',
        'The last read failed; coverage stays unknown',
      ),
      JournalState(monitored: true, findings: []) => (
        '0 issues',
        'Nothing matched reviewed rules in this window',
      ),
      JournalState(monitored: true, findings: var findings) => (
        '${findings.fold<int>(0, (sum, f) => sum + f.count)} messages',
        '${findings.length} grouped ${findings.length == 1 ? 'issue' : 'issues'} '
            '· open the journal for details',
      ),
      _ => ('Unknown', 'The journal has not been read yet'),
    };
    final attention = state.monitored && state.findings.isNotEmpty;
    return TileGrid(
      maxColumns: 4,
      children: [
        CompanionPanel(
          child: InkWell(
            borderRadius: BorderRadius.circular(10),
            onTap: () => context.push(
              '/nodes/${Uri.encodeComponent(widget.node)}/journal',
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(
                      attention
                          ? Icons.report_outlined
                          : Icons.receipt_long_outlined,
                      color: attention ? theme.colorScheme.error : iconColor,
                      size: 22,
                    ),
                    const Spacer(),
                    Icon(Icons.chevron_right, size: 18, color: theme.hintColor),
                  ],
                ),
                const SizedBox(height: 14),
                Text('Journal', style: theme.textTheme.labelLarge),
                const SizedBox(height: 6),
                Text(value, style: theme.textTheme.headlineSmall),
                const SizedBox(height: 8),
                Text(
                  detail,
                  style: TextStyle(color: theme.colorScheme.onSurfaceVariant),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

class _GuestLink extends StatelessWidget {
  const _GuestLink({
    required this.guest,
    required this.fresh,
    this.expandedOnly = false,
  });
  final LiveGuest guest;
  final bool fresh, expandedOnly;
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
          if (!expandedOnly) ...[
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  child: Wrap(
                    spacing: 12,
                    runSpacing: 8,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      Text(
                        guest.name,
                        style: Theme.of(context).textTheme.titleMedium,
                      ),
                      _ResourceStatus(
                        guest.template ? 'template' : guest.status.name,
                        fresh,
                        warning:
                            !guest.template &&
                            guest.status == GuestStatus.unknown,
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                GuestActionsPanel(
                  key: ValueKey('card-actions/${guest.key}'),
                  guest: guest,
                  fresh: fresh,
                  compact: true,
                ),
              ],
            ),
            const SizedBox(height: 8),
            Text('${guest.kind.shortLabel} ${guest.id} · ${guest.node}'),
          ],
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
          if (expandedOnly)
            Wrap(
              spacing: 12,
              runSpacing: 12,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                OutlinedButton(
                  onPressed: () => context.push('/guests/${guest.routeId}'),
                  child: Text('${guest.kind.shortLabel} details'),
                ),
                GuestActionsPanel(
                  key: ValueKey('card-actions/${guest.key}'),
                  guest: guest,
                  fresh: fresh,
                  compact: true,
                ),
              ],
            )
          else
            OutlinedButton(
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
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) => SizedBox(
      width: (136 * MediaQuery.textScalerOf(context).scale(16) / 16)
          .clamp(0.0, constraints.maxWidth)
          .toDouble(),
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
    ),
  );
}

class _GuestListColumns extends StatelessWidget {
  const _GuestListColumns({
    required this.identity,
    required this.state,
    required this.cpu,
    required this.memory,
    required this.trailing,
    this.disk,
  });
  final Widget identity, state, cpu, memory, trailing;
  final Widget? disk;

  @override
  Widget build(BuildContext context) => Row(
    children: [
      Expanded(flex: 5, child: identity),
      const SizedBox(width: 16),
      Expanded(flex: 3, child: state),
      const SizedBox(width: 16),
      Expanded(flex: 2, child: cpu),
      const SizedBox(width: 16),
      Expanded(flex: 3, child: memory),
      if (disk != null) ...[
        const SizedBox(width: 16),
        Expanded(flex: 2, child: disk!),
      ],
      const SizedBox(width: 12),
      SizedBox(width: 24, child: trailing),
    ],
  );
}

class _GuestInventoryRow extends StatelessWidget {
  const _GuestInventoryRow({
    super.key,
    required this.guest,
    required this.fresh,
    required this.expanded,
    required this.wide,
    required this.showDisk,
    required this.onToggle,
  });
  final LiveGuest guest;
  final bool fresh, expanded, wide, showDisk;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final active = !guest.template && guest.status == GuestStatus.running;
    final metrics = guest.metrics;
    final cpu = active
        ? percent(metrics.cpu)
        : metrics.cpus == null
        ? 'Unavailable'
        : '${metrics.cpus} ${metrics.cpus == 1 ? 'CPU' : 'CPUs'}';
    final ram = bytes(active ? metrics.memory : metrics.maxMemory);
    final status = _ResourceStatus(
      guest.template ? 'template' : guest.status.name,
      fresh,
      warning: !guest.template && guest.status == GuestStatus.unknown,
      compact: true,
    );
    final name = Text(guest.name, style: theme.textTheme.titleSmall);
    final meta = Text(
      '${guest.kind.shortLabel} ${guest.id} · ${guest.node}',
      style: theme.textTheme.bodySmall?.copyWith(
        color: colors.onSurfaceVariant,
      ),
    );
    final type = Container(
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: colors.surfaceContainer,
        borderRadius: BorderRadius.circular(12),
      ),
      child: Icon(
        guest.kind == GuestKind.vm
            ? Icons.desktop_windows_outlined
            : Icons.view_in_ar_outlined,
        size: 20,
        color: colors.onSurfaceVariant,
      ),
    );
    final arrow = Icon(
      expanded ? Icons.expand_more : Icons.chevron_right,
      color: colors.onSurfaceVariant,
    );
    Widget value(String text, String caption, {double? fraction}) => Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(text, style: theme.textTheme.bodyMedium),
        const SizedBox(height: 3),
        Text(
          caption,
          style: theme.textTheme.bodySmall?.copyWith(
            color: colors.onSurfaceVariant,
          ),
        ),
        if (fraction != null) ...[
          const SizedBox(height: 6),
          LinearProgressIndicator(
            value: fraction.clamp(0, 1),
            minHeight: 3,
            borderRadius: BorderRadius.circular(8),
          ),
        ],
      ],
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Semantics(
          expanded: expanded,
          child: Tooltip(
            message: expanded
                ? t.guestInventory.collapse(name: guest.name)
                : t.guestInventory.expand(name: guest.name),
            child: InkWell(
              key: ValueKey('guest-disclosure/${guest.key}'),
              onTap: onToggle,
              borderRadius: BorderRadius.circular(14),
              child: Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: 12,
                  vertical: 18,
                ),
                child: wide
                    ? _GuestListColumns(
                        identity: Row(
                          children: [
                            type,
                            const SizedBox(width: 12),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  name,
                                  const SizedBox(height: 4),
                                  meta,
                                ],
                              ),
                            ),
                          ],
                        ),
                        state: status,
                        cpu: value(
                          cpu,
                          active
                              ? t.guestInventory.cpu
                              : t.guestInventory.configured,
                        ),
                        memory: value(
                          ram,
                          active
                              ? 'of ${bytes(metrics.maxMemory)}'
                              : t.guestInventory.allocated,
                          fraction: active ? metrics.memoryFraction : null,
                        ),
                        disk: showDisk
                            ? value(
                                bytes(metrics.maxDisk),
                                t.guestInventory.rootDisk,
                              )
                            : null,
                        trailing: arrow,
                      )
                    : Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          type,
                          const SizedBox(width: 12),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Wrap(
                                  spacing: 10,
                                  runSpacing: 6,
                                  crossAxisAlignment: WrapCrossAlignment.center,
                                  children: [name, status],
                                ),
                                const SizedBox(height: 4),
                                meta,
                                const SizedBox(height: 10),
                                Wrap(
                                  spacing: 18,
                                  runSpacing: 6,
                                  children: [
                                    Text(
                                      '${t.guestInventory.cpu} $cpu',
                                      style: theme.textTheme.bodySmall,
                                    ),
                                    Text(
                                      '${t.guestInventory.memory} $ram',
                                      style: theme.textTheme.bodySmall,
                                    ),
                                  ],
                                ),
                              ],
                            ),
                          ),
                          const SizedBox(width: 8),
                          arrow,
                        ],
                      ),
              ),
            ),
          ),
        ),
        if (expanded)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: DecoratedBox(
              key: ValueKey('guest-expanded/${guest.key}'),
              decoration: BoxDecoration(
                color: colors.surfaceContainerLow,
                borderRadius: BorderRadius.circular(14),
              ),
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: _GuestLink(
                  guest: guest,
                  fresh: fresh,
                  expandedOnly: true,
                ),
              ),
            ),
          ),
        Divider(height: 1, color: colors.outlineVariant),
      ],
    );
  }
}

class _GuestInventoryHeading extends ConsumerWidget {
  const _GuestInventoryHeading();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final live = ref.watch(liveConnectionProvider);
    final checked = ref
        .watch(liveInventoryProvider)
        .snapshot
        ?.checkedAt
        .toLocal();
    final localizations = MaterialLocalizations.of(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: 20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(t.guestInventory.title, style: theme.textTheme.headlineMedium),
          if (checked != null) ...[
            const SizedBox(height: 6),
            Text(
              '${live.saved?.name ?? ''} · ${t.serviceCanvas.inventoryRead(date: localizations.formatShortDate(checked), time: localizations.formatTimeOfDay(TimeOfDay.fromDateTime(checked)))}',
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ],
        ],
      ),
    );
  }
}

class LiveGuestsPage extends ConsumerStatefulWidget {
  const LiveGuestsPage({super.key, this.guestId});
  final String? guestId;
  @override
  ConsumerState<LiveGuestsPage> createState() => _LiveGuestsPageState();
}

class _LiveGuestsPageState extends ConsumerState<LiveGuestsPage> {
  final _search = TextEditingController();
  GuestKind? _kind;
  GuestStateFilter _filter = GuestStateFilter.all;
  String? _expandedGuestKey;
  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => LiveInventoryFrame(
    title: widget.guestId == null ? t.guestInventory.title : 'VM / LXC details',
    subtitle: 'Your VMs and LXCs, a little easier to find.',
    heading: widget.guestId == null ? const _GuestInventoryHeading() : null,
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
                  // Status, the pin and the node link are three short
                  // controls: one line holds all of them on any card that has
                  // room, and they wrap rather than squeeze on a narrow one.
                  Wrap(
                    spacing: 12,
                    runSpacing: 8,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      _ResourceStatus(
                        guest.template ? 'template' : guest.status.name,
                        fresh,
                        warning:
                            !guest.template &&
                            guest.status == GuestStatus.unknown,
                      ),
                      _PinToggle(
                        connectionId: guest.connectionId,
                        routeId: guest.routeId,
                      ),
                      TextButton(
                        onPressed: () => context.push(
                          '/nodes/${Uri.encodeComponent(guest.node)}',
                        ),
                        child: const Text('Explore its node'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  // The facts are a grid, not one full-width row each: stacked,
                  // they left most of a wide card empty to the right of every
                  // value. Same label-above-value shape, several per row, and
                  // still a single column on a phone at 200% text.
                  TileGrid(
                    maxColumns: 4,
                    // Three per row on a tablet-width card, up to four on a
                    // desktop, one on a phone: a 180 minimum left the third
                    // fact alone on a half-empty second row.
                    minTileWidth: 150,
                    children: [
                      DetailLine(
                        'Type and ID',
                        '${guest.kind.label} ${guest.id}',
                      ),
                      DetailLine('Node', guest.node),
                      if (guest.pool != null) DetailLine('Pool', guest.pool!),
                      if (guest.tags.isNotEmpty)
                        DetailLine('Tags', guest.tags.join(', ')),
                      if (guest.lock != null)
                        DetailLine('Server lock', guest.lock!),
                    ],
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
            const SizedBox(height: 20),
            GuestEditorPanel(
              key: ValueKey('editor/${guest.key}'),
              guest: guest,
              fresh: fresh,
            ),
            const SizedBox(height: 20),
            CloneEntryPanel(guest: guest, fresh: fresh),
            const SizedBox(height: 20),
            ConsoleEntryPanel(
              key: ValueKey('consoles/${guest.key}'),
              guest: guest,
              fresh: fresh,
            ),
            const SizedBox(height: 20),
            GuestBackupsPanel(
              key: ValueKey('backups/${guest.key}'),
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
                  GuestStateFilter.all => true,
                  GuestStateFilter.templates => g.template,
                  GuestStateFilter.running =>
                    !g.template && g.status == GuestStatus.running,
                  GuestStateFilter.stopped =>
                    !g.template && g.status == GuestStatus.stopped,
                  GuestStateFilter.unknown =>
                    !g.template && g.status == GuestStatus.unknown,
                },
          )
          .toList();
      final search = TextField(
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
      );
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          LayoutBuilder(
            builder: (context, constraints) {
              final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
              if (constraints.maxWidth >= 900 * scale) {
                return IntrinsicHeight(
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Expanded(child: search),
                      const SizedBox(width: 16),
                      const Expanded(child: _GuestInventoryActions()),
                    ],
                  ),
                );
              }
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  search,
                  const SizedBox(height: 12),
                  const _GuestInventoryActions(),
                ],
              );
            },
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
              for (final filter in GuestStateFilter.values)
                ChoiceChip(
                  label: Text(filter.label),
                  selected: _filter == filter,
                  onSelected: (_) => setState(() => _filter = filter),
                ),
            ],
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              for (final saved in ref.watch(guestFiltersProvider))
                InputChip(
                  key: ValueKey('saved-filter/${saved.id}'),
                  avatar: const Icon(Icons.bookmark_outline, size: 18),
                  label: Text(saved.name),
                  selected: _kind == saved.kind && _filter == saved.state,
                  onSelected: (_) => setState(() {
                    _kind = saved.kind;
                    _filter = saved.state;
                  }),
                  onDeleted: () =>
                      ref.read(guestFiltersProvider.notifier).remove(saved.id),
                  deleteButtonTooltipMessage: 'Delete ${saved.name}',
                ),
              ActionChip(
                key: const Key('save-current-filter'),
                avatar: const Icon(Icons.bookmark_add_outlined, size: 18),
                label: const Text('Save current filter'),
                onPressed: () => showDialog<void>(
                  context: context,
                  builder: (_) =>
                      _SaveFilterDialog(kind: _kind, filter: _filter),
                ),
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
                  ? 'Check VM.Audit for your sign-in. VMs and LXCs outside your access are omitted by Proxmox.'
                  : 'Try another name, ID, node or filter.',
            ),
          LayoutBuilder(
            builder: (context, constraints) {
              final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
              final wide = constraints.maxWidth >= 760 * scale;
              final showDisk = constraints.maxWidth >= 1000 * scale;
              Widget label(String value) => Text(
                value,
                style: Theme.of(context).textTheme.bodySmall?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              );
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (wide && filtered.isNotEmpty) ...[
                    Padding(
                      key: const Key('guest-inventory-columns'),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 12,
                      ),
                      child: _GuestListColumns(
                        identity: label(t.guestInventory.nameColumn),
                        state: label(t.guestInventory.stateColumn),
                        cpu: label(t.guestInventory.cpu),
                        memory: label(t.guestInventory.memory),
                        disk: showDisk
                            ? label(t.guestInventory.rootDisk)
                            : null,
                        trailing: const SizedBox(),
                      ),
                    ),
                    const Divider(height: 1),
                  ],
                  for (final guest in filtered)
                    _GuestInventoryRow(
                      key: ValueKey(guest.key),
                      guest: guest,
                      fresh: fresh,
                      expanded: _expandedGuestKey == guest.key,
                      wide: wide,
                      showDisk: showDisk,
                      onToggle: () => setState(() {
                        _expandedGuestKey = _expandedGuestKey == guest.key
                            ? null
                            : guest.key;
                      }),
                    ),
                ],
              );
            },
          ),
        ],
      );
    },
  );
}

class _GuestInventoryActions extends StatelessWidget {
  const _GuestInventoryActions();

  @override
  Widget build(BuildContext context) {
    const style = ButtonStyle(
      minimumSize: WidgetStatePropertyAll(Size(48, 48)),
      padding: WidgetStatePropertyAll(
        EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      ),
    );
    return IntrinsicHeight(
      child: Row(
        spacing: 8,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Expanded(
            child: FilledButton.icon(
              key: const Key('create-guest'),
              style: style,
              onPressed: () => context.push('/guests/create'),
              icon: const Icon(Icons.add),
              label: Text(
                t.guestInventory.createGuest,
                textAlign: TextAlign.center,
              ),
            ),
          ),
          Expanded(
            child: OutlinedButton.icon(
              key: const Key('reuse-guest'),
              style: style,
              onPressed: () => context.push('/guests/clone'),
              icon: const Icon(Icons.copy_all),
              label: Text(
                t.guestInventory.reuseTemplate,
                textAlign: TextAlign.center,
              ),
            ),
          ),
          Expanded(
            child: TextButton.icon(
              key: const Key('guest-activity'),
              style: style,
              onPressed: () => context.push('/guests/activity'),
              icon: const Icon(Icons.history),
              label: Text(t.guestReuse.activity, textAlign: TextAlign.center),
            ),
          ),
        ],
      ),
    );
  }
}

/// Pins this guest to the daily lab brief for the active connection. The pin
/// lives only under this connection's key: it never appears while another
/// server is selected or after the connection is removed.
class _PinToggle extends ConsumerWidget {
  const _PinToggle({required this.connectionId, required this.routeId});

  final String connectionId;
  final String routeId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final pinned = ref
        .watch(guestPinsProvider)
        .contains(pinKey(connectionId, routeId));
    return ActionChip(
      key: ValueKey('pin/$connectionId/$routeId'),
      avatar: Icon(pinned ? Icons.push_pin : Icons.push_pin_outlined, size: 18),
      label: Text(
        pinned ? 'Pinned to your Home brief' : 'Pin to your Home brief',
      ),
      onPressed: () =>
          ref.read(guestPinsProvider.notifier).toggle(connectionId, routeId),
    );
  }
}

/// Names the current type + status filter as a reusable preset. It saves the
/// filters only — never the search text, which is transient.
class _SaveFilterDialog extends ConsumerStatefulWidget {
  const _SaveFilterDialog({required this.kind, required this.filter});

  final GuestKind? kind;
  final GuestStateFilter filter;

  @override
  ConsumerState<_SaveFilterDialog> createState() => _SaveFilterDialogState();
}

class _SaveFilterDialogState extends ConsumerState<_SaveFilterDialog> {
  final _name = TextEditingController();
  String? _error;

  @override
  void dispose() {
    _name.dispose();
    super.dispose();
  }

  void _submit() {
    final name = _name.text;
    if (SavedGuestFilter.parse(name: name) == null) {
      setState(
        () => _error = 'Give the filter a name of 40 characters or less.',
      );
      return;
    }
    Navigator.of(context).pop();
    ref
        .read(guestFiltersProvider.notifier)
        .add(name: name, kind: widget.kind, state: widget.filter);
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: const Text('Save this filter'),
      content: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          TextField(
            key: const Key('saved-filter-name'),
            controller: _name,
            autofocus: true,
            decoration: const InputDecoration(
              labelText: 'Name',
              hintText: 'Running databases',
            ),
            onSubmitted: (_) => _submit(),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerLeft,
            child: Text(
              'Saves: ${widget.kind?.pluralLabel ?? 'All types'} · '
              '${widget.filter.label}. Search text is never saved.',
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ),
          if (_error != null) ...[
            const SizedBox(height: 12),
            Align(
              alignment: Alignment.centerLeft,
              child: Text(
                _error!,
                key: const Key('saved-filter-error'),
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ),
          ],
        ],
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Cancel'),
        ),
        FilledButton(onPressed: _submit, child: const Text('Save')),
      ],
    );
  }
}
