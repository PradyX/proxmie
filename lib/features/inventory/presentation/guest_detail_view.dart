import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/guest_management/presentation/guest_editor_panel.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';
import 'package:proxmie/features/storage/presentation/guest_backups_panel.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';

import '../domain/inventory_format.dart';
import '../domain/live_inventory.dart';
import 'home_widgets.dart';

/// One VM/LXC's page, composed in the Home style currently selected.
///
/// Rack leads with a framed identity band, four hairline readouts and straight
/// bands; Bento leads with display type on the field, then soft tiles. Both
/// use the same reads and the same destinations — only the chrome differs.
class GuestDetailView extends StatelessWidget {
  const GuestDetailView({
    super.key,
    required this.guest,
    required this.fresh,
    required this.data,
  });

  final LiveGuest guest;
  final bool fresh;
  final LiveInventory data;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final gap = design.isRack ? design.gap : 12.0;
    final node = data.nodes
        .where((candidate) => candidate.name == guest.node)
        .firstOrNull;
    final nodeGuests = data.guests
        .where((candidate) => candidate.node == guest.node)
        .length;
    final usage = _UsageSection(guest: guest, checkedAt: data.checkedAt);
    final network = _NetworkSection(metrics: guest.metrics);
    final consoles = _ConsoleSection(guest: guest, fresh: fresh);
    final configuration = _ConfigurationSection(guest: guest, fresh: fresh);
    final operations = HomePanel(
      title: design.isRack ? 'Operations' : 'Activity',
      meta: 'Power actions',
      child: GuestActionsPanel(guest: guest, fresh: fresh, details: true),
    );
    final nodeSection = _NodeSection(
      node: node,
      guestCount: nodeGuests,
      nodeName: guest.node,
    );
    final clone = _CloneSection(guest: guest, fresh: fresh);
    final backups = _BackupsSection(guest: guest, fresh: fresh);
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final wide = box.maxWidth >= 980 * scale;
        final header = _GuestDetailHeader(
          guest: guest,
          fresh: fresh,
          checkedAt: data.checkedAt,
        );
        if (!wide) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              header,
              SizedBox(height: gap),
              usage,
              SizedBox(height: gap),
              network,
              SizedBox(height: gap),
              consoles,
              SizedBox(height: gap),
              operations,
              SizedBox(height: gap),
              configuration,
              SizedBox(height: gap),
              nodeSection,
              SizedBox(height: gap),
              backups,
              SizedBox(height: gap),
              clone,
            ],
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            header,
            SizedBox(height: gap),
            usage,
            SizedBox(height: gap),
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  flex: 3,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      network,
                      SizedBox(height: gap),
                      consoles,
                      SizedBox(height: gap),
                      operations,
                      SizedBox(height: gap),
                      backups,
                    ],
                  ),
                ),
                SizedBox(width: gap),
                Expanded(
                  flex: 2,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      configuration,
                      SizedBox(height: gap),
                      nodeSection,
                      SizedBox(height: gap),
                      clone,
                    ],
                  ),
                ),
              ],
            ),
          ],
        );
      },
    );
  }
}

class _GuestDetailHeader extends StatelessWidget {
  const _GuestDetailHeader({
    required this.guest,
    required this.fresh,
    required this.checkedAt,
  });

  final LiveGuest guest;
  final bool fresh;
  final DateTime? checkedAt;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final body = LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final stacked = box.maxWidth < 780 * scale;
        final identity = _Identity(
          guest: guest,
          fresh: fresh,
          checkedAt: checkedAt,
        );
        final actions = _HeaderActions(guest: guest, fresh: fresh);
        if (stacked) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              identity,
              const SizedBox(height: 12),
              SizedBox(width: double.infinity, child: actions),
            ],
          );
        }
        return Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(child: identity),
            const SizedBox(width: 18),
            ConstrainedBox(
              constraints: BoxConstraints(maxWidth: 460 * scale),
              child: actions,
            ),
          ],
        );
      },
    );
    if (!design.isRack) {
      return Padding(
        padding: const EdgeInsets.only(top: 8, bottom: 2),
        child: body,
      );
    }
    return HomePanel(
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 15),
      child: body,
    );
  }
}

class _Identity extends StatelessWidget {
  const _Identity({
    required this.guest,
    required this.fresh,
    required this.checkedAt,
  });

  final LiveGuest guest;
  final bool fresh;
  final DateTime? checkedAt;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 12,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Text(
              guest.name,
              style: design.display.copyWith(
                fontSize: design.isRack ? 30 : 44,
                height: design.isRack ? 1.08 : 1,
                letterSpacing: design.isRack ? -.6 : -1.8,
              ),
            ),
            _StateChip(guest: guest, fresh: fresh),
            _PinButton(guest: guest),
          ],
        ),
        const SizedBox(height: 9),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            _Meta(text: '${guest.kind.shortLabel} ${guest.id}'),
            _Meta(text: guest.node),
            if (guest.pool != null) _Meta(text: 'pool ${guest.pool}'),
            for (final tag in guest.tags) _Tag(tag),
            if (design.isRack && checkedAt != null)
              _Meta(text: 'read ${_clock(checkedAt!)}'),
          ],
        ),
      ],
    );
  }
}

class _HeaderActions extends StatelessWidget {
  const _HeaderActions({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.end,
      mainAxisSize: MainAxisSize.min,
      children: [
        TextButton.icon(
          onPressed: () =>
              context.push('/nodes/${Uri.encodeComponent(guest.node)}'),
          icon: const Icon(Icons.dns_outlined, size: 16),
          label: const Text('Explore its node'),
          style: TextButton.styleFrom(
            foregroundColor: design.inkMuted,
            textStyle: design.body.copyWith(
              fontSize: 12,
              fontWeight: FontWeight.w500,
            ),
          ),
        ),
        const SizedBox(height: 4),
        GuestActionsPanel(guest: guest, fresh: fresh, header: true),
      ],
    );
  }
}

class _Meta extends StatelessWidget {
  const _Meta({required this.text});

  final String text;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Text(
      text,
      style: (design.isRack ? design.mono : design.body).copyWith(
        fontSize: design.isRack ? 10.5 : 12.5,
        color: design.inkMuted,
      ),
    );
  }
}

class _Tag extends StatelessWidget {
  const _Tag(this.text);

  final String text;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
      decoration: BoxDecoration(
        color: design.isRack ? Colors.transparent : design.tileMuted,
        border: design.isRack
            ? Border.all(color: design.hairline, width: 1)
            : null,
        borderRadius: BorderRadius.circular(design.isRack ? 2 : 999),
      ),
      child: Text(
        text,
        style: design.mono.copyWith(
          fontSize: design.isRack ? 9.5 : 10.5,
          color: design.inkMuted,
        ),
      ),
    );
  }
}

class _StateChip extends StatelessWidget {
  const _StateChip({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final warning =
        !fresh || (!guest.template && guest.status == GuestStatus.unknown);
    final raw = guest.template ? 'template' : guest.status.name;
    final label = fresh ? raw : 'Last-known $raw';
    final color = !fresh || warning || guest.template
        ? design.inkMuted
        : switch (guest.status) {
            GuestStatus.running => design.positive,
            GuestStatus.stopped => design.negative,
            GuestStatus.unknown => design.inkMuted,
          };
    final icon = !fresh
        ? Icons.history
        : warning
        ? Icons.info_outline
        : Icons.circle;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
      decoration: BoxDecoration(
        color: design.isRack ? Colors.transparent : color.withValues(alpha: .1),
        border: design.isRack
            ? Border.all(color: color.withValues(alpha: .3), width: 1)
            : null,
        borderRadius: BorderRadius.circular(design.isRack ? 3 : 999),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 9, color: color),
          const SizedBox(width: 6),
          Text(
            design.isRack ? label.toUpperCase() : _title(label),
            style: design.label.copyWith(
              fontSize: design.isRack ? 8.5 : 10.5,
              letterSpacing: design.isRack ? 1 : .2,
              color: color,
            ),
          ),
        ],
      ),
    );
  }

  static String _title(String value) =>
      value.isEmpty ? value : '${value[0].toUpperCase()}${value.substring(1)}';
}

class _PinButton extends ConsumerWidget {
  const _PinButton({required this.guest});

  final LiveGuest guest;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final pinned = ref
        .watch(guestPinsProvider)
        .contains(pinKey(guest.connectionId, guest.routeId));
    return IconButton(
      key: ValueKey('pin/${guest.connectionId}/${guest.routeId}'),
      tooltip: pinned ? 'Pinned to your Home brief' : 'Pin to your Home brief',
      onPressed: () => ref
          .read(guestPinsProvider.notifier)
          .toggle(guest.connectionId, guest.routeId),
      icon: Icon(pinned ? Icons.push_pin : Icons.push_pin_outlined, size: 17),
      style: IconButton.styleFrom(
        foregroundColor: pinned ? design.signal : design.inkMuted,
        minimumSize: const Size(34, 34),
        side: BorderSide(color: design.hairline),
        shape: const CircleBorder(),
      ),
    );
  }
}

class _UsageSection extends StatelessWidget {
  const _UsageSection({required this.guest, required this.checkedAt});

  final LiveGuest guest;
  final DateTime? checkedAt;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final metrics = guest.metrics;
    final cpus = metrics.cpus;
    final memoryFraction = metrics.memoryFraction;
    final diskUsed = metrics.disk;
    final diskCapacity = metrics.maxDisk;
    final diskFraction = diskUsed != null && diskCapacity != null
        ? diskUsed / diskCapacity
        : null;
    final cpu = metrics.cpu;
    final tiles = <Widget>[
      _UsageMetric(
        key: const Key('guest-usage-cpu'),
        label: 'CPU use',
        value: cpu == null ? 'Unavailable' : (cpu * 100).toStringAsFixed(1),
        suffix: cpu == null ? null : '%',
        caption: cpus == null
            ? 'CPU count unavailable'
            : '$cpus configured ${cpus == 1 ? 'CPU' : 'CPUs'}',
        fraction: cpu,
      ),
      _UsageMetric(
        key: const Key('guest-usage-memory'),
        label: 'Memory',
        value: metrics.memory == null ? 'Unavailable' : bytes(metrics.memory),
        suffix: metrics.maxMemory == null
            ? null
            : 'of ${bytes(metrics.maxMemory)}',
        caption: memoryFraction == null
            ? 'Server-reported use and capacity'
            : '${(memoryFraction * 100).round()}% allocated',
        fraction: memoryFraction,
      ),
      _UsageMetric(
        key: const Key('guest-usage-disk'),
        label: 'Root disk',
        value: diskUsed != null
            ? bytes(diskUsed)
            : diskCapacity == null
            ? 'Unavailable'
            : bytes(diskCapacity),
        suffix: diskUsed != null && diskCapacity != null
            ? 'of ${bytes(diskCapacity)}'
            : diskCapacity != null
            ? 'capacity'
            : null,
        caption: 'Root image only',
        fraction: diskFraction,
      ),
      _UsageMetric(
        key: const Key('guest-usage-uptime'),
        label: 'Uptime',
        value: uptime(metrics.uptime),
        caption: 'Since start',
      ),
    ];
    return HomePanel(
      title: design.isRack ? null : 'Usage',
      meta: design.isRack
          ? null
          : checkedAt == null
          ? null
          : 'Read ${_clock(checkedAt!)}',
      child: _MetricGrid(tiles: tiles),
    );
  }
}

class _NetworkSection extends StatelessWidget {
  const _NetworkSection({required this.metrics});

  final ResourceMetrics metrics;

  @override
  Widget build(BuildContext context) {
    return HomePanel(
      title: 'Network & disk activity',
      meta: 'Totals since start',
      child: _IoGrid(
        children: [
          _IoReadout(label: 'Network received', value: bytes(metrics.netIn)),
          _IoReadout(label: 'Network sent', value: bytes(metrics.netOut)),
          _IoReadout(label: 'Disk read', value: bytes(metrics.diskRead)),
          _IoReadout(label: 'Disk written', value: bytes(metrics.diskWrite)),
        ],
      ),
    );
  }
}

class _ConsoleSection extends ConsumerWidget {
  const _ConsoleSection({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    if (!ref.watch(platformCapabilitiesProvider).internalConsoles) {
      return HomePanel(
        title: 'Consoles',
        child: Text(
          'Internal consoles are unavailable on this platform.',
          style: design.body.copyWith(color: design.inkMuted),
        ),
      );
    }
    final running = guest.status == GuestStatus.running;
    final canOpen = running && !guest.template;
    final terminal = guest.kind == GuestKind.container;
    final hint = guest.template
        ? 'Templates have no console session.'
        : !running
        ? 'Start it first; opening a console never starts a guest.'
        : !fresh
        ? 'Refresh the inventory first; the target and status are rechecked when you open it.'
        : null;
    return HomePanel(
      title: 'Consoles',
      meta: terminal ? 'Terminal' : 'Graphical',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            terminal
                ? 'A shell on this LXC, rechecked when you open it.'
                : 'A graphical session on this VM, rechecked when you open it.',
            style: design.body.copyWith(color: design.inkMuted),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerLeft,
            child: FilledButton.icon(
              key: Key(terminal ? 'open-terminal' : 'open-graphical-console'),
              onPressed: canOpen
                  ? () => context.push(
                      '/guests/${guest.routeId}/${terminal ? 'console' : 'graphical'}',
                    )
                  : null,
              icon: Icon(
                terminal ? Icons.terminal : Icons.desktop_windows_outlined,
              ),
              label: Text(terminal ? 'Open terminal' : 'Graphical console'),
            ),
          ),
          if (hint != null) ...[
            const SizedBox(height: 10),
            Text(hint, style: design.body.copyWith(color: design.inkMuted)),
          ],
        ],
      ),
    );
  }
}

class _BackupsSection extends StatelessWidget {
  const _BackupsSection({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return HomePanel(
      title: 'Backups',
      meta: 'Archives & schedules',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            'Stored archives, their read status and scheduled coverage for this guest.',
            style: design.body.copyWith(color: design.inkMuted),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton.icon(
              key: const Key('guest-backups-open'),
              onPressed: () => _open(context),
              icon: const Icon(Icons.archive_outlined),
              label: const Text('Open backups'),
            ),
          ),
        ],
      ),
    );
  }

  void _open(BuildContext context) => _showDetailDialog(
    context,
    title: 'Backups',
    child: GuestBackupsPanel(guest: guest, fresh: fresh),
  );
}

class _ConfigurationSection extends StatelessWidget {
  const _ConfigurationSection({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final facts = <Widget>[
      _Fact(
        key: const Key('guest-fact-type'),
        label: 'Type and ID',
        value: '${guest.kind.label} ${guest.id}',
      ),
      _Fact(
        key: const Key('guest-fact-node'),
        label: 'Node',
        value: guest.node,
      ),
      if (guest.pool != null) _Fact(label: 'Pool', value: guest.pool!),
      if (guest.tags.isNotEmpty)
        _Fact(label: 'Tags', value: guest.tags.join(', ')),
      if (guest.lock != null) _Fact(label: 'Server lock', value: guest.lock!),
    ];
    return HomePanel(
      title: 'Configuration',
      meta: guest.lock == null ? null : 'Server lock',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _FactGrid(children: facts),
          const SizedBox(height: 14),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton.icon(
              key: const Key('guest-config-edit'),
              onPressed: () => _showDetailDialog(
                context,
                title: 'Configuration',
                child: GuestEditorPanel(guest: guest, fresh: fresh),
              ),
              icon: const Icon(Icons.edit_outlined),
              label: const Text('Edit configuration'),
            ),
          ),
        ],
      ),
    );
  }
}

class _CloneSection extends StatelessWidget {
  const _CloneSection({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final canClone = fresh && guest.lock == null;
    return HomePanel(
      title: 'Clone',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            guest.template
                ? 'Start a new guest from this template, with its own ID and disks.'
                : 'Make a separate copy with its own ID, name and disk volumes.',
            style: design.body.copyWith(color: design.inkMuted),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton.icon(
              key: const Key('guest-clone-open'),
              onPressed: canClone
                  ? () => context.push(
                      '/guests/clone?source=${guest.kind.name}-${guest.id}',
                    )
                  : null,
              icon: const Icon(Icons.copy_all_outlined),
              label: Text(
                guest.template ? 'Clone from template' : 'Clone guest',
              ),
            ),
          ),
        ],
      ),
    );
  }
}

Future<void> _showDetailDialog(
  BuildContext context, {
  required String title,
  required Widget child,
}) => showDialog<void>(
  context: context,
  builder: (context) {
    final theme = Theme.of(context);
    return Dialog(
      insetPadding: const EdgeInsets.all(16),
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxWidth: 760,
          maxHeight: MediaQuery.sizeOf(context).height * .84,
        ),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(20, 8, 20, 18),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(title, style: theme.textTheme.titleLarge),
                  ),
                  IconButton(
                    tooltip: 'Close',
                    onPressed: () => Navigator.pop(context),
                    icon: const Icon(Icons.close),
                  ),
                ],
              ),
              const SizedBox(height: 4),
              Flexible(
                child: SingleChildScrollView(
                  child: BareCompanionPanels(child: child),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  },
);

class _NodeSection extends StatelessWidget {
  const _NodeSection({
    required this.node,
    required this.guestCount,
    required this.nodeName,
  });

  final LiveNode? node;
  final int guestCount;
  final String nodeName;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final online = node?.status == NodeStatus.online;
    final color = node == null
        ? design.inkMuted
        : online
        ? design.positive
        : design.negative;
    return HomePanel(
      title: 'Node',
      child: node == null
          ? Text(
              'This node is not visible in the current inventory.',
              style: design.body.copyWith(color: design.inkMuted),
            )
          : Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Container(
                      width: 7,
                      height: 7,
                      decoration: BoxDecoration(
                        shape: BoxShape.circle,
                        color: color,
                        boxShadow: [
                          BoxShadow(
                            color: color.withValues(alpha: .25),
                            spreadRadius: 2,
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                    Text(
                      nodeName,
                      style: design.title.copyWith(
                        fontSize: design.isRack ? 14 : 17,
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        node!.status.name,
                        style: design.mono.copyWith(
                          fontSize: 9.5,
                          color: color,
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: _NodeValue(
                        label: 'VMs & LXCs',
                        value: '$guestCount',
                      ),
                    ),
                    Expanded(
                      child: _NodeValue(
                        label: 'Load',
                        value: percent(node!.metrics.cpu),
                      ),
                    ),
                    Expanded(
                      child: _NodeValue(
                        label: 'Memory',
                        value: node!.metrics.memoryFraction == null
                            ? 'Unavailable'
                            : '${(node!.metrics.memoryFraction! * 100).round()}%',
                      ),
                    ),
                  ],
                ),
              ],
            ),
    );
  }
}

class _NodeValue extends StatelessWidget {
  const _NodeValue({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          label.toUpperCase(),
          style: design.label.copyWith(fontSize: 8.5, color: design.inkMuted),
        ),
        const SizedBox(height: 4),
        Text(
          value,
          style: design.mono.copyWith(fontSize: 11, color: design.ink),
        ),
      ],
    );
  }
}

class _UsageMetric extends StatelessWidget {
  const _UsageMetric({
    super.key,
    required this.label,
    required this.value,
    required this.caption,
    this.suffix,
    this.fraction,
  });

  final String label, value, caption;
  final String? suffix;
  final double? fraction;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final color = design.inkMuted;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          design.isRack ? label.toUpperCase() : label,
          style: design.label.copyWith(
            fontSize: design.isRack ? 9 : 9.5,
            color: color,
          ),
        ),
        const SizedBox(height: 6),
        Text.rich(
          TextSpan(
            children: [
              TextSpan(
                text: value,
                style: design.numeral.copyWith(
                  fontSize: design.isRack ? 28 : 32,
                  color: design.ink,
                ),
              ),
              if (suffix != null)
                TextSpan(
                  text: ' $suffix',
                  style: design.unit.copyWith(
                    fontSize: design.isRack ? 10 : 11,
                    color: color,
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: 10),
        if (fraction != null)
          Semantics(
            label: '$label usage',
            value: '${(fraction! * 100).round()} percent',
            child: ExcludeSemantics(
              child: LinearProgressIndicator(
                value: fraction!.clamp(0, 1),
                minHeight: design.isRack ? 3 : 4,
                borderRadius: BorderRadius.circular(design.isRack ? 0 : 99),
                color: design.signal,
                backgroundColor: design.track,
              ),
            ),
          )
        else
          Container(height: 1, color: design.hairline),
        const SizedBox(height: 7),
        Text(
          caption,
          style: design.body.copyWith(
            fontSize: design.isRack ? 10 : 11,
            height: 1.3,
            color: color,
          ),
        ),
      ],
    );
  }
}

class _MetricGrid extends StatelessWidget {
  const _MetricGrid({required this.tiles});

  final List<Widget> tiles;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final columns = box.maxWidth >= 700 * scale
            ? 4
            : box.maxWidth >= 330 * scale
            ? 2
            : 1;
        return _Cells(
          columns: columns,
          gap: design.isRack ? 0 : 20,
          divide: design.isRack,
          children: tiles,
        );
      },
    );
  }
}

class _IoGrid extends StatelessWidget {
  const _IoGrid({required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final columns = box.maxWidth >= 620 * scale
            ? 4
            : box.maxWidth >= 280 * scale
            ? 2
            : 1;
        return _Cells(
          columns: columns,
          gap: design.isRack ? 0 : 18,
          divide: design.isRack,
          children: children,
        );
      },
    );
  }
}

/// A responsive row of readouts. Rack separates its cells with hairlines;
/// Bento leaves air between them. Every row stretches its cells to the
/// tallest, so a cell with no meter still shares the others' baseline.
class _Cells extends StatelessWidget {
  const _Cells({
    required this.children,
    required this.columns,
    required this.gap,
    required this.divide,
  });

  final List<Widget> children;
  final int columns;
  final double gap;
  final bool divide;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rows = <Widget>[];
    for (var start = 0; start < children.length; start += columns) {
      final slice = children.skip(start).take(columns).toList();
      if (columns == 1) {
        rows.add(slice.single);
      } else {
        rows.add(
          IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (var i = 0; i < columns; i++) ...[
                  if (i > 0)
                    divide
                        ? Container(width: 1, color: design.hairline)
                        : SizedBox(width: gap),
                  Expanded(
                    child: i < slice.length
                        ? Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 14),
                            child: slice[i],
                          )
                        : const SizedBox.shrink(),
                  ),
                ],
              ],
            ),
          ),
        );
      }
      if (start + columns < children.length) {
        rows.add(SizedBox(height: design.isRack ? 14 : 18));
      }
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: rows,
    );
  }
}

class _IoReadout extends StatelessWidget {
  const _IoReadout({required this.label, required this.value});

  final String label, value;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          design.isRack ? label.toUpperCase() : label,
          style: design.label.copyWith(
            fontSize: design.isRack ? 8.5 : 9.5,
            color: design.inkMuted,
          ),
        ),
        const SizedBox(height: 5),
        Text(
          value,
          style: design.numeral.copyWith(
            fontSize: design.isRack ? 19 : 20,
            color: design.ink,
          ),
        ),
      ],
    );
  }
}

class _FactGrid extends StatelessWidget {
  const _FactGrid({required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final columns = box.maxWidth >= 620 * scale
            ? 3
            : box.maxWidth >= 400 * scale
            ? 2
            : 1;
        return _Cells(
          columns: columns,
          gap: 16,
          divide: false,
          children: children,
        );
      },
    );
  }
}

class _Fact extends StatelessWidget {
  const _Fact({super.key, required this.label, required this.value});

  final String label, value;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          design.isRack ? label.toUpperCase() : label,
          style: design.label.copyWith(
            fontSize: design.isRack ? 8.5 : 9.5,
            color: design.inkMuted,
          ),
        ),
        const SizedBox(height: 4),
        Text(
          value,
          style: design.body.copyWith(
            fontSize: design.isRack ? 12 : 13.5,
            fontWeight: FontWeight.w500,
            color: design.ink,
          ),
        ),
      ],
    );
  }
}

String _clock(DateTime time) {
  final local = time.toLocal();
  return '${local.hour.toString().padLeft(2, '0')}:'
      '${local.minute.toString().padLeft(2, '0')}';
}
