import 'package:proxmie/i18n/strings.g.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/shared/widgets/home_style_scope.dart';
import '../application/guest_filters.dart';
import 'bento_home.dart';
import 'home_widgets.dart';
import '../application/live_inventory_controller.dart';
import '../domain/inventory_format.dart';
import '../domain/live_inventory.dart';
import '../domain/saved_guest_filter.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';
import 'package:proxmie/features/journal/application/node_journal_controller.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'guest_detail_view.dart';
import 'guest_inventory_view.dart';
import 'rack_home.dart';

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
    final canPop =
        back != null && Router.maybeOf(context) != null && context.canPop();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (back != null)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => canPop ? context.pop() : context.go(back!),
              icon: const Icon(Icons.arrow_back),
              label: Text(
                canPop
                    ? 'Back'
                    : switch (back) {
                        '/nodes' => 'All nodes',
                        '/home' => 'Home',
                        '/home/storage' => 'All storage',
                        _ when back!.startsWith('/home/storage/') =>
                          'This storage',
                        _ => 'VMs & LXCs',
                      },
              ),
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

class LiveHomePage extends ConsumerWidget {
  const LiveHomePage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final style = ref.watch(
      appearanceProvider.select((state) => state.preferences.homeStyle),
    );
    return HomeStyleScope(
      style: style,
      child: LiveInventoryFrame(
        title: t.home.title,
        subtitle: '',
        heading: style == HomeStyle.rack
            ? const SizedBox.shrink()
            : const HomeHeadingBar(),
        builder: (data, fresh) => style == HomeStyle.rack
            ? RackHome(data: data)
            : BentoHome(data: data),
      ),
    );
  }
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

class LiveNodesPage extends ConsumerWidget {
  const LiveNodesPage({super.key, this.nodeId});
  final String? nodeId;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final style = ref.watch(
      appearanceProvider.select((state) => state.preferences.homeStyle),
    );
    return HomeStyleScope(
      style: style,
      child: LiveInventoryFrame(
        title: nodeId ?? 'The heart of your lab.',
        subtitle: 'Hosts and the VMs and LXCs they look after.',
        heading: nodeId == null ? null : const SizedBox.shrink(),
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
            final guests = data.guests
                .where((g) => g.node == node.name)
                .toList();
            final mounts = data.storages
                .where((s) => s.target.node == node.name)
                .toList();
            return _NodeDetail(
              node: node,
              guests: guests,
              allGuests: data.guests,
              mounts: mounts,
              fresh: fresh,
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
      ),
    );
  }
}

/// The node as one instrument panel: identity, live vitals, the journal and
/// mounts beside it, then the guests that live here. Rack draws it in hairlines,
/// Bento in soft tiles; the content and the order stay the same.
class _NodeDetail extends StatelessWidget {
  const _NodeDetail({
    required this.node,
    required this.guests,
    required this.allGuests,
    required this.mounts,
    required this.fresh,
  });
  final LiveNode node;
  final List<LiveGuest> guests, allGuests;
  final List<StorageMount> mounts;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final running = guests
        .where((g) => !g.template && g.status == GuestStatus.running)
        .length;
    final stopped = guests
        .where((g) => !g.template && g.status == GuestStatus.stopped)
        .length;
    final visible = allGuests.where((g) => !g.template).length;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _NodeIdentity(
          node: node,
          guests: guests.length,
          running: running,
          stopped: stopped,
          visible: visible,
          fresh: fresh,
        ),
        SizedBox(height: design.gap),
        _NodeVitalBand(metrics: node.metrics),
        SizedBox(height: design.gap),
        _NodeLowerBand(
          journal: JournalStatusTile(node: node.name),
          mounts: mounts,
        ),
        SizedBox(height: design.gap),
        HomePanel(
          title: '${guests.length} visible VMs & LXCs on this node',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Wrap(
                spacing: 10,
                runSpacing: 4,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text(
                    '$running running · $stopped stopped',
                    style: design.unit.copyWith(fontSize: 10.5),
                  ),
                  TextButton(
                    key: const Key('node-guests-list'),
                    onPressed: () => context.go('/guests'),
                    child: Text('View all $visible guests'),
                  ),
                ],
              ),
              if (guests.isEmpty)
                Text(
                  'No VMs or LXCs are visible to this sign-in on this host.',
                  style: design.body.copyWith(color: design.inkMuted),
                ),
              for (var index = 0; index < guests.length; index++) ...[
                if (index > 0)
                  Divider(height: 1, thickness: 1, color: design.hairline),
                _NodeGuestRow(guest: guests[index], fresh: fresh),
              ],
            ],
          ),
        ),
      ],
    );
  }
}

class _NodeIdentity extends StatelessWidget {
  const _NodeIdentity({
    required this.node,
    required this.guests,
    required this.running,
    required this.stopped,
    required this.visible,
    required this.fresh,
  });
  final LiveNode node;
  final int guests, running, stopped, visible;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final mark = Container(
      width: rack ? 48 : 56,
      height: rack ? 48 : 56,
      decoration: BoxDecoration(
        color: design.tileMuted,
        borderRadius: design.tileRadius,
        border: Border.all(color: design.hairline),
      ),
      child: Icon(
        Icons.dns_outlined,
        size: rack ? 24 : 28,
        color: design.signal,
      ),
    );
    final name = Text(
      node.name,
      style: design.display.copyWith(fontSize: rack ? 30 : 40),
    );
    final status = _ResourceStatus(
      node.status.name,
      fresh,
      warning: node.status != NodeStatus.online,
    );
    final meta = Text(
      '$guests ${guests == 1 ? 'VM/LXC' : 'VMs & LXCs'} · '
      '$running running · $stopped stopped',
      style: design.body.copyWith(color: design.inkMuted),
    );
    return HomePanel(
      child: LayoutBuilder(
        builder: (context, constraints) {
          final compact = constraints.maxWidth < 620;
          final action = FilledButton.icon(
            key: const Key('node-guests-all'),
            onPressed: () => context.go('/guests'),
            icon: const Icon(Icons.grid_view_outlined, size: 18),
            label: Text(
              compact ? 'View all $visible' : 'View all $visible guests',
            ),
          );
          final identity = Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              mark,
              SizedBox(width: rack ? 14 : 16),
              Flexible(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: 12,
                      runSpacing: 8,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [name, status],
                    ),
                    const SizedBox(height: 6),
                    meta,
                  ],
                ),
              ),
            ],
          );
          if (compact) {
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                identity,
                const SizedBox(height: 14),
                Align(alignment: Alignment.centerLeft, child: action),
              ],
            );
          }
          return Row(
            children: [
              Expanded(child: identity),
              const SizedBox(width: 16),
              action,
            ],
          );
        },
      ),
    );
  }
}

class _NodeVitalBand extends StatelessWidget {
  const _NodeVitalBand({required this.metrics});
  final ResourceMetrics metrics;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final cells = <Widget>[
      _NodeVital(
        key: const Key('node-vital-cpu'),
        label: 'CPU load',
        value: percent(metrics.cpu),
        detail: metrics.cpus == null
            ? 'CPU count unavailable'
            : '${metrics.cpus} logical CPUs',
        fraction: metrics.cpu,
      ),
      _NodeVital(
        key: const Key('node-vital-memory'),
        label: 'Memory',
        value: memory(metrics),
        detail: 'Server-reported use / capacity',
        fraction: metrics.memoryFraction,
      ),
      _NodeVital(
        key: const Key('node-vital-disk'),
        label: 'Root filesystem',
        value: '${bytes(metrics.disk)} / ${bytes(metrics.maxDisk)}',
        detail: metrics.disk == null
            ? 'Used space unavailable'
            : '${bytes(metrics.disk)} used · root volume',
        fraction: metrics.disk != null && metrics.maxDisk != null
            ? metrics.disk! / metrics.maxDisk!
            : null,
      ),
      _NodeVital(
        key: const Key('node-vital-uptime'),
        label: 'Uptime',
        value: uptime(metrics.uptime),
        detail: 'Server-reported duration',
      ),
    ];
    return HomePanel(
      padding: EdgeInsets.zero,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (!rack)
            Padding(
              padding: const EdgeInsets.fromLTRB(18, 16, 18, 12),
              child: Wrap(
                spacing: 12,
                runSpacing: 4,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text('Node vitals', style: design.title),
                  Text(
                    'Live · server-reported',
                    style: design.label.copyWith(fontSize: 9.5),
                  ),
                ],
              ),
            ),
          LayoutBuilder(
            builder: (context, constraints) {
              final scaled = MediaQuery.textScalerOf(context).scale(12) / 12;
              final columns = constraints.maxWidth >= 640 * scaled
                  ? 4
                  : constraints.maxWidth >= 320 * scaled
                  ? 2
                  : 1;
              final rows = <Widget>[];
              for (var start = 0; start < cells.length; start += columns) {
                final row = <Widget>[];
                for (var column = 0; column < columns; column++) {
                  final index = start + column;
                  if (index >= cells.length) {
                    row.add(const Expanded(child: SizedBox.shrink()));
                    continue;
                  }
                  row.add(
                    Expanded(
                      child: DecoratedBox(
                        decoration: BoxDecoration(
                          border: column == 0
                              ? null
                              : Border(
                                  left: BorderSide(color: design.hairline),
                                ),
                        ),
                        child: Padding(
                          padding: EdgeInsets.fromLTRB(
                            rack ? 16 : 18,
                            rack ? 14 : 18,
                            rack ? 16 : 18,
                            rack ? 15 : 18,
                          ),
                          child: cells[index],
                        ),
                      ),
                    ),
                  );
                }
                if (start > 0) {
                  rows.add(
                    Divider(height: 1, thickness: 1, color: design.hairline),
                  );
                }
                rows.add(
                  IntrinsicHeight(
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: row,
                    ),
                  ),
                );
              }
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: rows,
              );
            },
          ),
        ],
      ),
    );
  }
}

class _NodeVital extends StatelessWidget {
  const _NodeVital({
    super.key,
    required this.label,
    required this.value,
    required this.detail,
    this.fraction,
  });
  final String label, value, detail;
  final double? fraction;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(rack ? label.toUpperCase() : label, style: design.label),
        SizedBox(height: rack ? 12 : 10),
        FittedBox(
          fit: BoxFit.scaleDown,
          alignment: Alignment.centerLeft,
          child: Text(
            value,
            maxLines: 1,
            style: design.numeral.copyWith(fontSize: rack ? 28 : 30),
          ),
        ),
        SizedBox(height: rack ? 12 : 14),
        _Meter(value: fraction, color: design.signal),
        SizedBox(height: 8),
        Text(
          detail,
          style: design.unit.copyWith(
            color: design.inkMuted,
            fontSize: rack ? 10.5 : 11.5,
          ),
        ),
      ],
    );
  }
}

class _Meter extends StatelessWidget {
  const _Meter({this.value, required this.color});
  final double? value;
  final Color color;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Semantics(
      label: 'Reported use',
      value: value == null
          ? 'Unavailable'
          : '${(value! * 100).round()} percent',
      child: ExcludeSemantics(
        child: ClipRRect(
          borderRadius: BorderRadius.circular(99),
          child: Container(
            height: 3,
            color: design.track,
            child: value == null
                ? const SizedBox.shrink()
                : FractionallySizedBox(
                    alignment: Alignment.centerLeft,
                    widthFactor: value!.clamp(0, 1),
                    child: ColoredBox(color: color),
                  ),
          ),
        ),
      ),
    );
  }
}

class _NodeLowerBand extends StatelessWidget {
  const _NodeLowerBand({required this.journal, required this.mounts});
  final Widget journal;
  final List<StorageMount> mounts;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, constraints) {
        final scaled = MediaQuery.textScalerOf(context).scale(12) / 12;
        final stack = constraints.maxWidth < 840 * scaled;
        final compactRows = constraints.maxWidth < 420 * scaled;
        final storage = _NodeStoragePanel(mounts: mounts, compact: compactRows);
        if (stack) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              journal,
              SizedBox(height: design.gap),
              storage,
            ],
          );
        }
        return IntrinsicHeight(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(child: journal),
              SizedBox(width: design.gap),
              Expanded(child: storage),
            ],
          ),
        );
      },
    );
  }
}

class _NodeStoragePanel extends StatelessWidget {
  const _NodeStoragePanel({required this.mounts, this.compact = false});
  final List<StorageMount> mounts;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return HomePanel(
      title: 'Storage',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Wrap(
            spacing: 10,
            runSpacing: 4,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(
                '${mounts.length} ${mounts.length == 1 ? 'mount' : 'mounts'}',
                style: design.unit.copyWith(fontSize: 10.5),
              ),
              TextButton(
                onPressed: () => context.push('/home/storage'),
                child: const Text('All storage'),
              ),
            ],
          ),
          if (mounts.isEmpty)
            Text(
              'No storage mounts are visible for this node.',
              style: design.body.copyWith(color: design.inkMuted),
            ),
          for (var index = 0; index < mounts.length; index++) ...[
            if (index > 0)
              Divider(height: 1, thickness: 1, color: design.hairline),
            _NodeStorageRow(mount: mounts[index], compact: compact),
          ],
        ],
      ),
    );
  }
}

class _NodeStorageRow extends StatelessWidget {
  const _NodeStorageRow({required this.mount, required this.compact});
  final StorageMount mount;
  final bool compact;
  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final used = mount.fraction;
    final content = mount.content.isEmpty
        ? 'Content unavailable'
        : (mount.content.toList()..sort()).join(', ');
    final identity = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          mount.target.storage,
          style: design.title.copyWith(fontSize: 14),
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
        ),
        const SizedBox(height: 3),
        Text(
          content,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: design.mono.copyWith(fontSize: 10.5),
        ),
      ],
    );
    final usage = [
      Text(
        percent(used),
        style: design.mono.copyWith(
          color: design.ink,
          fontWeight: FontWeight.w600,
        ),
      ),
      const SizedBox(height: 4),
      _Meter(value: used, color: design.signal),
      const SizedBox(height: 4),
      Text(
        '${bytes(mount.used)} / ${bytes(mount.total)}',
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: design.unit.copyWith(fontSize: 9.5),
      ),
    ];
    return InkWell(
      onTap: mount.target.valid ? () => context.push(mount.target.route) : null,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 10),
        child: compact
            ? Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Expanded(child: identity),
                      const SizedBox(width: 8),
                      Icon(
                        Icons.chevron_right,
                        size: 16,
                        color: design.inkMuted,
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  ...usage,
                ],
              )
            : Row(
                children: [
                  Expanded(child: identity),
                  const SizedBox(width: 12),
                  SizedBox(
                    width: 132,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      children: usage,
                    ),
                  ),
                  const SizedBox(width: 4),
                  Icon(Icons.chevron_right, size: 16, color: design.inkMuted),
                ],
              ),
      ),
    );
  }
}

class _NodeGuestRow extends StatelessWidget {
  const _NodeGuestRow({required this.guest, required this.fresh});
  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final active = !guest.template && guest.status == GuestStatus.running;
    final metrics = guest.metrics;
    final cpu = active ? percent(metrics.cpu) : '—';
    final memoryText = active ? memory(metrics) : '—';
    final disk = bytes(metrics.maxDisk);
    final identity = Row(
      children: [
        Container(
          width: 32,
          height: 32,
          decoration: BoxDecoration(
            color: design.tileMuted,
            borderRadius: BorderRadius.circular(design.isRack ? 3 : 9),
            border: Border.all(color: design.hairline),
          ),
          child: Icon(
            guest.kind == GuestKind.vm
                ? Icons.desktop_windows_outlined
                : Icons.view_in_ar_outlined,
            size: 17,
            color: design.inkMuted,
          ),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                guest.name,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: design.title.copyWith(fontSize: 14),
              ),
              const SizedBox(height: 2),
              Text(
                '${guest.kind.shortLabel} ${guest.id} · ${guest.node}',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: design.unit.copyWith(fontSize: 10.5),
              ),
            ],
          ),
        ),
      ],
    );
    final stat = _NodeGuestStat(label: 'CPU', value: cpu);
    final ram = _NodeGuestStat(
      label: 'Memory',
      value: active ? memoryText : 'Inactive',
      fraction: active ? metrics.memoryFraction : null,
    );
    final root = _NodeGuestStat(label: 'Root disk', value: disk);
    return InkWell(
      key: ValueKey('node-guest/${guest.key}'),
      onTap: () => context.push('/guests/${guest.routeId}'),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 9),
        child: LayoutBuilder(
          builder: (context, constraints) => constraints.maxWidth < 640
              ? Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    identity,
                    const SizedBox(height: 6),
                    Align(
                      alignment: Alignment.centerLeft,
                      child: _ResourceStatus(
                        guest.template ? 'template' : guest.status.name,
                        fresh,
                        warning:
                            !guest.template &&
                            guest.status == GuestStatus.unknown,
                        compact: true,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(child: stat),
                        Expanded(child: ram),
                        Expanded(child: root),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Align(
                      alignment: Alignment.centerRight,
                      child: GuestActionsPanel(
                        key: ValueKey('node-actions/${guest.key}'),
                        guest: guest,
                        fresh: fresh,
                        compact: true,
                      ),
                    ),
                  ],
                )
              : Row(
                  children: [
                    Expanded(flex: 5, child: identity),
                    Expanded(
                      flex: 2,
                      child: Align(
                        alignment: Alignment.centerLeft,
                        child: _ResourceStatus(
                          guest.template ? 'template' : guest.status.name,
                          fresh,
                          warning:
                              !guest.template &&
                              guest.status == GuestStatus.unknown,
                          compact: true,
                        ),
                      ),
                    ),
                    Expanded(flex: 2, child: stat),
                    Expanded(flex: 3, child: ram),
                    Expanded(flex: 2, child: root),
                    GuestActionsPanel(
                      key: ValueKey('node-actions/${guest.key}'),
                      guest: guest,
                      fresh: fresh,
                      compact: true,
                    ),
                    const SizedBox(width: 2),
                    Icon(Icons.chevron_right, size: 16, color: design.inkMuted),
                  ],
                ),
        ),
      ),
    );
  }
}

class _NodeGuestStat extends StatelessWidget {
  const _NodeGuestStat({
    required this.label,
    required this.value,
    this.fraction,
  });
  final String label, value;
  final double? fraction;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label.toUpperCase(), style: design.label.copyWith(fontSize: 9)),
        const SizedBox(height: 4),
        Text(
          value,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: design.mono.copyWith(color: design.ink, fontSize: 11),
        ),
        if (fraction != null) ...[
          const SizedBox(height: 5),
          _Meter(value: fraction, color: design.signal),
        ],
      ],
    );
  }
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
    final design = HomeDesign.of(context);
    final tone = design.isRack ? HomePanelTone.signal : HomePanelTone.ink;
    final ink = design.isRack ? design.onSignal : design.onInkTile;
    final mutedInk = ink.withValues(alpha: .68);
    return HomePanel(
      title: 'Journal',
      meta: attention ? 'Needs a look' : 'Bounded read',
      tone: tone,
      child: InkWell(
        borderRadius: design.tileRadius,
        onTap: () =>
            context.push('/nodes/${Uri.encodeComponent(widget.node)}/journal'),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 4),
            Text(
              value,
              style: design.display.copyWith(
                color: ink,
                fontSize: design.isRack ? 34 : 40,
              ),
            ),
            const SizedBox(height: 10),
            Text(detail, style: design.body.copyWith(color: mutedInk)),
            const SizedBox(height: 18),
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                onPressed: () => context.push(
                  '/nodes/${Uri.encodeComponent(widget.node)}/journal',
                ),
                style: TextButton.styleFrom(foregroundColor: ink),
                icon: Icon(
                  attention
                      ? Icons.report_outlined
                      : Icons.receipt_long_outlined,
                  size: 17,
                ),
                label: const Text('Open journal'),
              ),
            ),
          ],
        ),
      ),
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
          _GuestStatGrid(
            children: [
              _GuestStat(
                key: const Key('guest-expanded-stat-cpu'),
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
                key: const Key('guest-expanded-stat-memory'),
                label: 'Memory',
                value: bytes(active ? metrics.memory : metrics.maxMemory),
                detail: active ? 'of ${bytes(metrics.maxMemory)}' : 'Allocated',
                fraction: active ? metrics.memoryFraction : null,
              ),
              _GuestStat(
                key: const Key('guest-expanded-stat-disk'),
                label: 'Root disk',
                value: bytes(metrics.maxDisk),
                detail:
                    guest.kind == GuestKind.container && metrics.disk != null
                    ? '${bytes(metrics.disk)} used'
                    : 'Capacity · root image only',
              ),
              _GuestStat(
                key: const Key('guest-expanded-stat-uptime'),
                label: 'Uptime',
                value: uptime(metrics.uptime),
                detail: 'Since start',
              ),
              _GuestStat(
                key: const Key('guest-expanded-stat-network-received'),
                label: 'Network received',
                value: bytes(metrics.netIn),
                detail: 'Total since start',
              ),
              _GuestStat(
                key: const Key('guest-expanded-stat-network-sent'),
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
    super.key,
    required this.label,
    required this.value,
    required this.detail,
    this.fraction,
  });
  final String label, value, detail;
  final double? fraction;
  @override
  Widget build(BuildContext context) => Column(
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
  );
}

/// Six facts share the expanded card's width instead of stopping at a fixed
/// column and leaving the right half of a wide page empty. Columns step down
/// to three, two, then one as the available width or text scale grows.
class _GuestStatGrid extends StatelessWidget {
  const _GuestStatGrid({required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
    return LayoutBuilder(
      builder: (context, constraints) {
        final width = constraints.maxWidth;
        final columns = width >= (136 * 6 + 16 * 5) * scale
            ? 6
            : width >= (136 * 3 + 16 * 2) * scale
            ? 3
            : width >= (136 * 2 + 16) * scale
            ? 2
            : 1;
        final gap = 16.0 * scale;
        final rows = <Widget>[];
        for (var start = 0; start < children.length; start += columns) {
          final cells = children.skip(start).take(columns).toList();
          rows.add(
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                for (var i = 0; i < columns; i++) ...[
                  if (i > 0) SizedBox(width: gap),
                  Expanded(
                    child: i < cells.length ? cells[i] : const SizedBox(),
                  ),
                ],
              ],
            ),
          );
          if (start + columns < children.length) SizedBox(height: 18 * scale);
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: rows,
        );
      },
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
    heading: widget.guestId == null
        ? const GuestInventoryHeader()
        : const SizedBox.shrink(),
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
        return GuestDetailView(guest: guest, fresh: fresh, data: data);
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
      final design = HomeDesign.of(context);
      final saved = ref.watch(guestFiltersProvider);
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          GuestInventoryFilterBar(
            searchController: _search,
            query: query,
            onSearchChanged: (_) => setState(() {}),
            onClearSearch: () => setState(_search.clear),
            kind: _kind,
            onKindChanged: (value) => setState(() => _kind = value),
            filter: _filter,
            onFilterChanged: (value) => setState(() => _filter = value),
            saved: saved,
            isSavedSelected: (item) =>
                _kind == item.kind && _filter == item.state,
            onSavedSelected: (item) => setState(() {
              _kind = item.kind;
              _filter = item.state;
            }),
            onSavedRemoved: (item) =>
                ref.read(guestFiltersProvider.notifier).remove(item.id),
            onSaveFilter: () => showDialog<void>(
              context: context,
              builder: (_) => _SaveFilterDialog(kind: _kind, filter: _filter),
            ),
            resultLabel:
                '${filtered.length} of ${data.guests.length} visible VMs & LXCs',
          ),
          SizedBox(height: design.gap),
          GuestInventoryRoster(
            guests: filtered,
            total: data.guests.length,
            nodeCount: data.nodes.length,
            fresh: fresh,
            expandedGuestKey: _expandedGuestKey,
            onToggle: (key) => setState(() {
              _expandedGuestKey = _expandedGuestKey == key ? null : key;
            }),
            expandedBuilder: (guest) =>
                _GuestLink(guest: guest, fresh: fresh, expandedOnly: true),
            emptyTitle: data.guests.isEmpty
                ? 'No VMs or LXCs are visible.'
                : 'No matches yet.',
            emptyMessage: data.guests.isEmpty
                ? 'Check VM.Audit for your sign-in. VMs and LXCs outside your access are omitted by Proxmox.'
                : 'Try another name, ID, node or filter.',
          ),
        ],
      );
    },
  );
}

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
