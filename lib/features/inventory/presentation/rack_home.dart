import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/brief/presentation/lab_brief_panel.dart';
import 'package:proxmie/features/maintenance/presentation/maintenance_panel.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/shared/widgets/rack_layout.dart';

import '../domain/inventory_format.dart';
import '../domain/live_inventory.dart';

/// Home in the rack style: one instrument panel. Guests are units in a rail,
/// nodes and guests read as a hairline vitals strip, and the services, brief,
/// pins, storage and maintenance below are the same sections Home always had.
///
/// Every row navigates to the destination the equivalent bento control already
/// uses, and every colour comes from the scheme, so accents, contrast, light,
/// dark and frosted appearance all keep working.
class RackHome extends StatelessWidget {
  const RackHome({super.key, required this.data});

  final LiveInventory data;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
      final wide = box.maxWidth >= 1020 * scale;
      final rail = _GuestRack(data: data, maxRows: wide ? 14 : 6);
      final main = _RackMain(data: data);
      if (!wide) {
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [rail, const SizedBox(height: 12), main],
        );
      }
      return Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(width: 296, child: rail),
          const SizedBox(width: 16),
          Expanded(child: main),
        ],
      );
    },
  );
}

class _GuestRack extends StatelessWidget {
  const _GuestRack({required this.data, required this.maxRows});

  final LiveInventory data;
  final int maxRows;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final guests = data.guests.where((guest) => !guest.template).toList()
      ..sort((a, b) => a.id.compareTo(b.id));
    final shown = guests.take(maxRows).toList();
    final hidden = guests.length - shown.length;
    return RackBand(
      title: t.serviceCanvas.guests,
      meta: '${guests.length}',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final guest in shown)
            RackRow(
              leading: RackLed(color: _led(context, guest.status)),
              title: guest.name,
              meta: '${guest.kind.shortLabel} ${guest.id} · ${guest.node}',
              trailing: Text(
                _status(guest.status),
                style: theme.textTheme.labelSmall?.copyWith(
                  color: guest.status == GuestStatus.unknown
                      ? theme.colorScheme.onSurfaceVariant
                      : _led(context, guest.status),
                  letterSpacing: .8,
                ),
              ),
              onTap: () => context.push('/guests/${guest.routeId}'),
            ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: Text(
                  '${data.running} running · ${data.stopped} stopped',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.labelSmall?.copyWith(
                    color: theme.colorScheme.onSurfaceVariant,
                    letterSpacing: .4,
                  ),
                ),
              ),
              const SizedBox(width: 4),
              TextButton(
                style: TextButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 8),
                  minimumSize: const Size(0, 40),
                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                ),
                onPressed: () => context.go('/guests'),
                child: Text(
                  hidden > 0 ? 'All guests · $hidden more' : 'All guests',
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  static String _status(GuestStatus status) => switch (status) {
    GuestStatus.running => 'RUN',
    GuestStatus.stopped => 'STOP',
    GuestStatus.unknown => '?',
  };

  static Color _led(BuildContext context, GuestStatus status) {
    final colors = Theme.of(context).colorScheme;
    return switch (status) {
      GuestStatus.running => colors.connectionOnline,
      GuestStatus.stopped => colors.resourceStopped,
      GuestStatus.unknown => colors.onSurfaceVariant,
    };
  }
}

class _RackMain extends StatelessWidget {
  const _RackMain({required this.data});

  final LiveInventory data;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      _RackVitals(data: data),
      const SizedBox(height: 12),
      const LabBriefPanel(),
      const SizedBox(height: 12),
      LayoutBuilder(
        builder: (context, box) {
          final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
          final two = box.maxWidth >= 700 * scale;
          final storage = _StorageBand(storages: data.storages);
          final maintenance = const MaintenancePanel(compact: true);
          if (!two) {
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [storage, const SizedBox(height: 12), maintenance],
            );
          }
          return Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Expanded(child: storage),
              const SizedBox(width: 12),
              Expanded(child: maintenance),
            ],
          );
        },
      ),
    ],
  );
}

/// Four hairline readouts. Taps go to the same nodes and guests pages the
/// bento metrics use.
class _RackVitals extends StatelessWidget {
  const _RackVitals({required this.data});

  final LiveInventory data;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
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
    final cells = [
      _RackVital(
        label: 'Nodes',
        value: '$online / ${data.nodes.length}',
        detail: '$offline offline · $unknown unknown',
        fraction: data.nodes.isEmpty ? null : online / data.nodes.length,
        onTap: () => context.go('/nodes'),
      ),
      _RackVital(
        label: 'Guests',
        value: '${data.running} running',
        detail: '${data.stopped} stopped · ${data.unknown} unknown',
        onTap: () => context.go('/guests'),
      ),
      _RackVital(
        label: 'Node CPU',
        value: percent(totals.cpu),
        detail: 'Online nodes · weighted by CPU count',
        fraction: totals.cpu,
        onTap: () => context.go('/nodes'),
      ),
      _RackVital(
        label: 'Node memory',
        value: percent(totals.memoryFraction),
        detail: memory(totals),
        fraction: totals.memoryFraction,
        onTap: () => context.go('/nodes'),
      ),
    ];
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final four = box.maxWidth >= 720 * scale;
        final rows = four ? [cells] : [cells.sublist(0, 2), cells.sublist(2)];
        return DecoratedBox(
          decoration: BoxDecoration(
            color: colors.surfaceContainerLowest,
            border: Border.symmetric(
              horizontal: BorderSide(color: colors.outlineVariant),
            ),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              for (var row = 0; row < rows.length; row++) ...[
                if (row > 0) Divider(height: 1, color: colors.outlineVariant),
                IntrinsicHeight(
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (var i = 0; i < rows[row].length; i++) ...[
                        if (i > 0)
                          VerticalDivider(
                            width: 1,
                            color: colors.outlineVariant,
                          ),
                        Expanded(child: rows[row][i]),
                      ],
                    ],
                  ),
                ),
              ],
            ],
          ),
        );
      },
    );
  }
}

class _RackVital extends StatelessWidget {
  const _RackVital({
    required this.label,
    required this.value,
    required this.detail,
    required this.onTap,
    this.fraction,
  });

  final String label, value, detail;
  final double? fraction;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final high = (fraction ?? 0) >= .85;
    return Semantics(
      label: '$label: $value. $detail',
      button: true,
      child: InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(14, 10, 14, 11),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Text(
                label.toUpperCase(),
                style: theme.textTheme.labelSmall?.copyWith(
                  color: colors.onSurfaceVariant,
                  letterSpacing: 1.3,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(height: 5),
              Text(
                value,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: theme.textTheme.headlineSmall?.copyWith(
                  fontWeight: FontWeight.w700,
                  letterSpacing: -.6,
                  fontFeatures: const [FontFeature.tabularFigures()],
                ),
              ),
              const SizedBox(height: 3),
              Text(
                detail,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: theme.textTheme.labelSmall?.copyWith(
                  color: colors.onSurfaceVariant,
                ),
              ),
              if (fraction != null) ...[
                const SizedBox(height: 8),
                LinearProgressIndicator(
                  value: fraction!.clamp(0, 1),
                  minHeight: 3,
                  borderRadius: BorderRadius.circular(1),
                  color: high ? colors.error : colors.primary,
                  backgroundColor: colors.surfaceContainerHighest,
                  semanticsLabel: label,
                  semanticsValue: '${(fraction! * 100).round()}%',
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

class _StorageBand extends StatelessWidget {
  const _StorageBand({required this.storages});

  final List<StorageMount> storages;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final shown = [...storages]
      ..sort((a, b) => (b.fraction ?? 0).compareTo(a.fraction ?? 0));
    return RackBand(
      title: 'Storage',
      action: TextButton(
        onPressed: () => context.go('/home/storage'),
        child: const Text('Open'),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (shown.isEmpty)
            Text('No storage is visible yet.', style: theme.textTheme.bodySmall)
          else
            for (final mount in shown.take(2)) ...[
              Row(
                children: [
                  Expanded(
                    child: Text(
                      mount.target.storage,
                      style: theme.textTheme.bodySmall,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  Text(
                    '${bytes(mount.used)} / ${bytes(mount.total)}',
                    style: theme.textTheme.labelSmall?.copyWith(
                      color: colors.onSurfaceVariant,
                      fontFeatures: const [FontFeature.tabularFigures()],
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 4),
              LinearProgressIndicator(
                value: (mount.fraction ?? 0).clamp(0, 1),
                minHeight: 3,
                borderRadius: BorderRadius.circular(1),
                backgroundColor: colors.surfaceContainerHighest,
                semanticsLabel: mount.target.storage,
                semanticsValue: percent(mount.fraction),
              ),
              const SizedBox(height: 8),
            ],
        ],
      ),
    );
  }
}
