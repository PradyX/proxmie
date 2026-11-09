import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'package:proxmie/core/theme/appearance_surfaces.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/brief/application/service_icons.dart';
import 'package:proxmie/features/brief/application/service_links.dart';
import 'package:proxmie/features/brief/presentation/service_icon_badge.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/inventory_format.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/maintenance/application/maintenance_controller.dart';
import 'package:proxmie/features/maintenance/domain/maintenance_window.dart';
import 'package:proxmie/features/maintenance/presentation/maintenance_panel.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

import 'package:proxmie/features/brief/presentation/lab_brief_panel.dart'
    show LabBriefPanel;
import 'service_canvas_overview.dart';

/// One visible issue worth a person's attention, derived only from the current
/// read. Nothing is fetched, inferred or invented: if no guest, datastore or
/// node crosses a threshold, Home says the lab is clear.
class HomeIssue {
  const HomeIssue({
    required this.title,
    required this.detail,
    required this.action,
    required this.route,
  });

  final String title, detail, action, route;

  static HomeIssue? highest(LiveInventory data) {
    LiveGuest? hot;
    var hottest = 0.0;
    for (final guest in data.guests.where((g) => !g.template)) {
      final fraction = guest.metrics.memoryFraction;
      if (fraction != null && fraction > hottest) {
        hot = guest;
        hottest = fraction;
      }
    }
    if (hot != null && hottest >= .8) {
      final used = hot.metrics.memory;
      final total = hot.metrics.maxMemory;
      return HomeIssue(
        title: hot.name,
        detail: used != null && total != null
            ? '${hot.name} holds ${bytes(used)} of ${bytes(total)} '
                  '(${percent(hottest)}).'
            : '${hot.name} memory is at ${percent(hottest)}.',
        action: 'Inspect guest',
        route: '/guests/${hot.routeId}',
      );
    }
    StorageMount? mount;
    var fullest = 0.0;
    for (final storage in data.storages) {
      final fraction = storage.fraction;
      if (fraction != null && fraction > fullest) {
        mount = storage;
        fullest = fraction;
      }
    }
    if (mount != null && fullest >= .85) {
      return HomeIssue(
        title: mount.target.storage,
        detail: '${mount.target.storage} is ${percent(fullest)} full.',
        action: 'Open storage',
        route: '/home/storage',
      );
    }
    final offline = data.nodes
        .where((n) => n.status == NodeStatus.offline)
        .length;
    if (offline > 0) {
      return HomeIssue(
        title: 'Nodes',
        detail:
            '$offline of ${data.nodes.length} nodes are offline in this read.',
        action: 'Open nodes',
        route: '/nodes',
      );
    }
    return null;
  }
}

/// Panel chrome for Home modules. Rack draws a hairline band with a
/// letter-spaced mono label; Bento draws a soft tile with a display title.
class HomePanel extends StatelessWidget {
  const HomePanel({
    super.key,
    required this.child,
    this.title,
    this.meta,
    this.action,
    this.tone = HomePanelTone.plain,
    this.padding,
  });

  final Widget child;
  final String? title;
  final String? meta;
  final Widget? action;
  final HomePanelTone tone;
  final EdgeInsetsGeometry? padding;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final fill = switch (tone) {
      HomePanelTone.plain => design.tile,
      HomePanelTone.muted => design.tileMuted,
      HomePanelTone.ink => design.inkTile,
      HomePanelTone.signal => design.signal,
    };
    final ink = switch (tone) {
      HomePanelTone.ink => design.onInkTile,
      HomePanelTone.signal => design.onSignal,
      _ => design.ink,
    };
    final metaInk = switch (tone) {
      HomePanelTone.ink => design.onInkTile.withValues(alpha: .66),
      HomePanelTone.signal => design.onSignal.withValues(alpha: .72),
      _ => design.inkMuted,
    };
    return DecoratedBox(
      decoration: BoxDecoration(
        color: appearanceSurfaceColor(context, fill),
        borderRadius: design.tileRadius,
        border: rack
            ? Border.all(color: design.hairline, width: 1)
            : Border.all(color: design.hairline.withValues(alpha: .7)),
        boxShadow: rack || tone == HomePanelTone.ink
            ? null
            : [
                BoxShadow(
                  color: Colors.black.withValues(
                    alpha: design.isDark ? .16 : .035,
                  ),
                  blurRadius: 18,
                  offset: const Offset(0, 6),
                ),
              ],
      ),
      child: Padding(
        padding:
            padding ??
            (rack
                ? const EdgeInsets.fromLTRB(14, 12, 14, 14)
                : const EdgeInsets.fromLTRB(18, 16, 18, 18)),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (title != null) ...[
              Row(
                children: [
                  Expanded(
                    child: Text(
                      rack ? title!.toUpperCase() : title!,
                      style: (rack ? design.label : design.title).copyWith(
                        color:
                            tone == HomePanelTone.ink ||
                                tone == HomePanelTone.signal
                            ? ink
                            : null,
                      ),
                    ),
                  ),
                  if (meta != null)
                    Flexible(
                      child: Text(
                        rack ? meta!.toUpperCase() : meta!,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: design.label.copyWith(color: metaInk),
                      ),
                    ),
                  if (action != null) ...[const SizedBox(width: 6), action!],
                ],
              ),
              SizedBox(height: rack ? 10 : 16),
            ],
            IconTheme(
              data: IconThemeData(color: ink, size: 18),
              child: DefaultTextStyle.merge(
                style: design.body.copyWith(color: ink),
                child: child,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

enum HomePanelTone { plain, muted, ink, signal }

class HomeHeadingBar extends ConsumerWidget {
  const HomeHeadingBar({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = ref.watch(liveConnectionProvider);
    final inventory = ref.watch(liveInventoryProvider);
    return HomeHeading(
      serverName: live.saved?.name ?? 'Proxmie',
      connected: live.connected,
      checkedAt: inventory.snapshot?.checkedAt,
    );
  }
}

/// Page heading with the live connection line. Bento leads with a time-aware
/// greeting; Rack leads with the server name and a mono status line.
class HomeHeading extends StatelessWidget {
  const HomeHeading({
    super.key,
    required this.serverName,
    required this.connected,
    required this.checkedAt,
  });

  final String serverName;
  final bool connected;
  final DateTime? checkedAt;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    if (design.isRack) {
      return Padding(
        padding: const EdgeInsets.only(bottom: 6),
        child: _RackStatusCaption(
          serverName: serverName,
          connected: connected,
          checkedAt: checkedAt,
          headingKey: const Key('service-canvas-heading'),
        ),
      );
    }
    final local = checkedAt?.toLocal();
    final time = local == null
        ? null
        : '${local.hour.toString().padLeft(2, '0')}:'
              '${local.minute.toString().padLeft(2, '0')}';
    return Padding(
      padding: const EdgeInsets.only(bottom: 22),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          MediaQuery.withClampedTextScaling(
            // The display greeting is already large; let it reach two readable
            // lines on a narrow phone instead of splitting a word at 200%.
            maxScaleFactor: 1.4,
            child: Text(
              _greeting(),
              key: const Key('service-canvas-heading'),
              style: design.display,
            ),
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 10,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              _StatusChip(
                label: connected ? 'Online' : 'Offline',
                dot: connected ? design.positive : design.negative,
              ),
              if (time != null)
                Text(
                  'Read $time',
                  style: design.mono.copyWith(
                    color: design.inkMuted,
                    letterSpacing: .2,
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }

  static String _greeting() {
    final hour = DateTime.now().hour;
    if (hour < 5) return 'Good night.';
    if (hour < 12) return 'Good morning.';
    if (hour < 18) return 'Good afternoon.';
    return 'Good evening.';
  }
}

/// One thin caption for Rack's wide layout: the saved server, its connection
/// state and the time of this read, sitting on the vitals band's top rule.
class RackStatusLine extends ConsumerWidget {
  const RackStatusLine({super.key, required this.checkedAt});

  final DateTime? checkedAt;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = ref.watch(liveConnectionProvider);
    return _RackStatusCaption(
      serverName: live.saved?.name ?? 'Proxmie',
      connected: live.connected,
      checkedAt: checkedAt,
    );
  }
}

/// The same compact caption on both phone and desktop Rack layouts.
class _RackStatusCaption extends StatelessWidget {
  const _RackStatusCaption({
    required this.serverName,
    required this.connected,
    required this.checkedAt,
    this.headingKey,
  });

  final String serverName;
  final bool connected;
  final DateTime? checkedAt;
  final Key? headingKey;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final local = checkedAt?.toLocal();
    final time = local == null
        ? null
        : '${local.hour.toString().padLeft(2, '0')}:'
              '${local.minute.toString().padLeft(2, '0')}';
    final label = design.label.copyWith(fontSize: 9.5, color: design.inkMuted);
    final heading = Text(
      serverName,
      key: headingKey,
      maxLines: 1,
      overflow: TextOverflow.ellipsis,
      style: design.title.copyWith(fontSize: 12.5),
    );
    final status = Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Container(
          width: 5,
          height: 5,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: connected ? design.positive : design.negative,
          ),
        ),
        const SizedBox(width: 6),
        Text(connected ? 'Online' : 'Offline', style: label),
      ],
    );
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(12.5) / 12.5;
        if (box.maxWidth < 280 * scale) {
          return Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              heading,
              status,
              if (time != null) Text('READ $time', style: label),
            ],
          );
        }
        return Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Flexible(child: heading),
            _dot(design),
            status,
            if (time != null) ...[
              _dot(design),
              Text('READ $time', style: label),
            ],
          ],
        );
      },
    );
  }

  Widget _dot(HomeDesign design) => Padding(
    padding: const EdgeInsets.symmetric(horizontal: 8),
    child: Text('\u00b7', style: design.mono.copyWith(fontSize: 12)),
  );
}

class _StatusChip extends StatelessWidget {
  const _StatusChip({required this.label, required this.dot});
  final String label;
  final Color dot;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(
        color: design.isRack ? Colors.transparent : design.tile,
        borderRadius: BorderRadius.circular(design.isRack ? 3 : 999),
        border: Border.all(color: design.hairline),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 6,
            height: 6,
            decoration: BoxDecoration(color: dot, shape: BoxShape.circle),
          ),
          const SizedBox(width: 7),
          Text(
            label,
            style: design.body.copyWith(
              fontSize: 11.5,
              fontWeight: FontWeight.w600,
              height: 1.1,
            ),
          ),
        ],
      ),
    );
  }
}

/// Nodes, guests, load and memory: the four readouts Home leads with. Each
/// keeps its existing destination; storage has its own panel below.
class HomeVitals extends StatelessWidget {
  const HomeVitals({super.key, required this.data});
  final LiveInventory data;

  @override
  Widget build(BuildContext context) {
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
    final design = HomeDesign.of(context);
    final guests = data.guests.where((g) => !g.template).length;
    final load = percent(totals.cpu);
    final memoryValue = _canvasMemory(totals);
    final memorySplit = memoryValue.split(' / ');
    final metrics = <Widget>[
      ServiceCanvasMetric(
        label: 'Nodes',
        value: '$online / ${data.nodes.length}',
        suffix: 'online',
        detail: '$offline offline · $unknown unknown',
        showDetail: !design.isRack,
        utilization: false,
        onTap: () => context.go('/nodes'),
        fraction: data.nodes.isEmpty ? null : online / data.nodes.length,
      ),
      ServiceCanvasMetric(
        label: 'Guests',
        value: '${data.running}',
        suffix: 'running',
        detail:
            '${data.stopped} stopped · ${data.unknown} unknown · '
            '${data.guests.where((g) => g.template).length} templates',
        showDetail: !design.isRack,
        utilization: false,
        onTap: () => context.go('/guests'),
        fraction: guests == 0 ? null : data.running / guests,
      ),
      ServiceCanvasMetric(
        label: 'Load',
        value: load.replaceAll('%', ''),
        suffix: load == '—' ? null : '%',
        detail: 'Online nodes · CPU weighted',
        showDetail: !design.isRack,
        onTap: () => context.go('/nodes'),
        fraction: totals.cpu,
      ),
      ServiceCanvasMetric(
        label: 'Memory',
        value: memorySplit.first,
        suffix: memorySplit.length == 2 ? 'of ${memorySplit[1]}' : null,
        detail: 'Online nodes with complete memory data',
        showDetail: !design.isRack,
        onTap: () => context.go('/nodes'),
        fraction: totals.memoryFraction,
      ),
    ];
    if (!design.isRack) {
      return ServiceCanvasResourceStrip(children: metrics);
    }
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        if (box.maxWidth < 560 * scale) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              for (var i = 0; i < metrics.length; i++) ...[
                if (i > 0) Divider(height: 18, color: design.hairline),
                metrics[i],
              ],
            ],
          );
        }
        return IntrinsicHeight(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              for (var i = 0; i < metrics.length; i++) ...[
                if (i > 0)
                  Container(
                    width: 1,
                    margin: const EdgeInsets.symmetric(horizontal: 16),
                    color: design.hairline,
                  ),
                Expanded(child: metrics[i]),
              ],
            ],
          ),
        );
      },
    );
  }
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

class HomeMeter extends StatelessWidget {
  const HomeMeter({
    super.key,
    required this.value,
    this.color,
    this.height = 6,
  });

  final double? value;
  final Color? color;
  final double height;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final fill = (value ?? 0).clamp(0.0, 1.0);
    return ClipRRect(
      borderRadius: BorderRadius.circular(design.isRack ? 1 : 99),
      child: SizedBox(
        height: height,
        child: Stack(
          fit: StackFit.expand,
          children: [
            ColoredBox(color: design.track),
            FractionallySizedBox(
              alignment: Alignment.centerLeft,
              widthFactor: value == null ? 0 : fill,
              child: ColoredBox(color: color ?? design.signal),
            ),
          ],
        ),
      ),
    );
  }
}

class HomeNeeds extends StatelessWidget {
  const HomeNeeds({super.key, required this.issue, required this.design});
  final HomeIssue? issue;
  final HomeDesign design;

  @override
  Widget build(BuildContext context) {
    final rack = design.isRack;
    final content = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                'NEEDS YOU',
                style: design.label.copyWith(
                  color: rack
                      ? design.onSignal.withValues(alpha: .72)
                      : design.onInkTile.withValues(alpha: .58),
                ),
              ),
            ),
            Text(
              issue == null ? 'ALL CLEAR' : '1 ISSUE',
              style: design.label.copyWith(
                color: rack
                    ? design.onSignal.withValues(alpha: .72)
                    : design.onInkTile.withValues(alpha: .58),
              ),
            ),
          ],
        ),
        SizedBox(height: rack ? 8 : 14),
        Text(
          issue?.detail ??
              'Every visible node is online and no guest or datastore is '
                  'above its threshold.',
          maxLines: rack ? 3 : 4,
          overflow: TextOverflow.ellipsis,
          style: (rack ? design.body : design.title).copyWith(
            color: rack ? design.onSignal : design.onInkTile,
            fontSize: rack ? 13 : 17,
            height: 1.35,
          ),
        ),
        SizedBox(height: rack ? 10 : 16),
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton(
            key: const Key('home-needs-action'),
            style: TextButton.styleFrom(
              foregroundColor: rack ? design.onSignal : design.onInkTile,
              backgroundColor: rack
                  ? design.onSignal.withValues(alpha: .12)
                  : design.onInkTile.withValues(alpha: .10),
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              minimumSize: const Size(0, 38),
              tapTargetSize: MaterialTapTargetSize.shrinkWrap,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(rack ? 3 : 999),
              ),
            ),
            onPressed: issue == null
                ? () => context.go('/guests')
                : () => context.push(issue!.route),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Flexible(
                  child: Text(
                    issue?.action ?? 'Open guests',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
                const SizedBox(width: 6),
                Icon(
                  issue == null
                      ? Icons.arrow_forward_rounded
                      : Icons.north_east_rounded,
                  size: 14,
                ),
              ],
            ),
          ),
        ),
      ],
    );
    return rack
        ? HomePanel(
            tone: HomePanelTone.signal,
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 14),
            child: content,
          )
        : HomePanel(tone: HomePanelTone.ink, child: content);
  }
}

class HomeServices extends ConsumerWidget {
  const HomeServices({super.key});
  final Key gridKey = const Key('home-service-grid');

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final links = ref.watch(serviceLinksProvider);
    final library = ref.watch(serviceIconLibraryProvider);
    return HomePanel(
      title: 'Your services',
      meta: '${links.length} saved',
      action: Tooltip(
        message: 'Edit services',
        child: TextButton.icon(
          key: const Key('service-links-edit'),
          style: TextButton.styleFrom(
            foregroundColor: design.inkMuted,
            padding: const EdgeInsets.symmetric(horizontal: 8),
            minimumSize: const Size(0, 34),
            tapTargetSize: MaterialTapTargetSize.shrinkWrap,
          ),
          onPressed: () => context.go('/home/services'),
          icon: const Icon(Icons.edit_outlined, size: 14),
          label: const Text('Edit'),
        ),
      ),
      child: links.isEmpty
          ? Text(
              'No services yet. Add the addresses you open every day.',
              style: design.body.copyWith(color: design.inkMuted),
            )
          : LayoutBuilder(
              builder: (context, box) {
                final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
                final two = box.maxWidth >= 380 * scale;
                final rows = two ? (links.length / 2).ceil() : links.length;
                return Column(
                  key: gridKey,
                  children: [
                    for (var row = 0; row < rows; row++)
                      Padding(
                        padding: EdgeInsets.only(
                          bottom: row == rows - 1 ? 0 : (design.isRack ? 6 : 4),
                        ),
                        child: Row(
                          crossAxisAlignment: CrossAxisAlignment.center,
                          children: [
                            Expanded(
                              child: _ServiceRow(
                                link: links[row * 2],
                                icon: library.bytesFor(
                                  links[row * 2].icon,
                                  links[row * 2].iconVariant,
                                ),
                              ),
                            ),
                            if (two) ...[
                              SizedBox(width: design.isRack ? 8 : 12),
                              Expanded(
                                child: row * 2 + 1 < links.length
                                    ? _ServiceRow(
                                        link: links[row * 2 + 1],
                                        icon: library.bytesFor(
                                          links[row * 2 + 1].icon,
                                          links[row * 2 + 1].iconVariant,
                                        ),
                                      )
                                    : const SizedBox.shrink(),
                              ),
                            ],
                          ],
                        ),
                      ),
                  ],
                );
              },
            ),
    );
  }
}

class _ServiceRow extends ConsumerWidget {
  const _ServiceRow({required this.link, required this.icon});
  final ServiceLink link;
  final Uint8List? icon;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    return Tooltip(
      message: link.url,
      child: Material(
        color: Colors.transparent,
        borderRadius: BorderRadius.circular(design.isRack ? 3 : 12),
        child: InkWell(
          key: Key('service-tile-${link.id}'),
          borderRadius: BorderRadius.circular(design.isRack ? 3 : 12),
          onTap: () async {
            final ok = await ref.read(serviceLinksProvider.notifier).open(link);
            if (!context.mounted || ok) return;
            ScaffoldMessenger.of(context).showSnackBar(
              SnackBar(
                content: Text('No app on this device can open ${link.url}.'),
              ),
            );
          },
          child: Padding(
            padding: EdgeInsets.symmetric(
              vertical: design.isRack ? 6 : 8,
              horizontal: design.isRack ? 2 : 2,
            ),
            child: Row(
              children: [
                ServiceIconBadge(
                  bytes: icon,
                  label: link.label,
                  variant: link.iconVariant,
                  size: design.isRack ? 26 : 32,
                ),
                SizedBox(width: design.isRack ? 9 : 10),
                Expanded(
                  child: Text(
                    link.label,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: design.body.copyWith(
                      fontWeight: FontWeight.w600,
                      fontSize: design.isRack ? 12.5 : 13.5,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                Text(
                  _endpoint(link),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: design.mono.copyWith(fontSize: 10.5),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  /// Display only; tapping still opens the exact stored address.
  static String _endpoint(ServiceLink link) {
    final uri = Uri.tryParse(link.url);
    if (uri == null || uri.host.isEmpty) return link.url;
    return uri.hasPort ? ':${uri.port}' : uri.host;
  }
}

class HomePinned extends ConsumerWidget {
  const HomePinned({super.key, required this.data});
  final LiveInventory data;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final stamps = ref.watch(guestPinsProvider);
    final resolved = <LiveGuest>[];
    var stale = 0;
    for (final key in stamps) {
      final parsed = parsePinKey(key);
      if (parsed == null || parsed.connectionId != data.connectionId) continue;
      LiveGuest? match;
      for (final guest in data.guests) {
        if (guest.routeId == parsed.routeId) {
          match = guest;
          break;
        }
      }
      if (match == null) {
        stale++;
      } else {
        resolved.add(match);
      }
    }
    resolved.sort((a, b) => a.id.compareTo(b.id));
    final running = resolved
        .where((g) => g.status == GuestStatus.running)
        .length;
    return HomePanel(
      title: 'Pinned guests',
      meta: resolved.isEmpty ? 'None yet' : '$running running',
      tone: design.isRack ? HomePanelTone.plain : HomePanelTone.muted,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (resolved.isEmpty)
            Text(
              'Pin a guest to keep it on Home. Pins live on this device, for '
              'this connection only.',
              style: design.body.copyWith(color: design.inkMuted),
            )
          else
            for (final guest in resolved.take(4))
              _PinnedRow(guest: guest, design: design),
          if (stale > 0) ...[
            const SizedBox(height: 8),
            Text(
              '$stale pinned guest${stale == 1 ? '' : 's'} are not visible in '
              'the current inventory.',
              style: design.mono.copyWith(fontSize: 10, color: design.inkMuted),
            ),
          ],
        ],
      ),
    );
  }
}

class _PinnedRow extends ConsumerWidget {
  const _PinnedRow({required this.guest, required this.design});
  final LiveGuest guest;
  final HomeDesign design;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final running = guest.status == GuestStatus.running;
    final stopped = guest.status == GuestStatus.stopped;
    final state = running
        ? 'UP'
        : stopped
        ? 'OFF'
        : '?';
    return InkWell(
      borderRadius: BorderRadius.circular(8),
      onTap: () => context.push('/guests/${guest.routeId}'),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 7),
        child: Row(
          children: [
            Expanded(
              child: Text(
                guest.name,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: design.body.copyWith(
                  fontSize: design.isRack ? 12.5 : 13.5,
                ),
              ),
            ),
            Text(
              '${guest.kind.shortLabel} ${guest.id}',
              style: design.mono.copyWith(fontSize: 10.5),
            ),
            const SizedBox(width: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
              decoration: BoxDecoration(
                color: design.isRack
                    ? Colors.transparent
                    : (running
                          ? design.positive.withValues(alpha: .12)
                          : design.track),
                borderRadius: BorderRadius.circular(999),
              ),
              child: Text(
                state,
                style: design.label.copyWith(
                  fontSize: 9,
                  letterSpacing: .8,
                  color: running
                      ? design.positive
                      : stopped
                      ? design.negative
                      : design.inkMuted,
                ),
              ),
            ),
            const SizedBox(width: 4),
            IconButton(
              tooltip: 'Unpin ${guest.name}',
              visualDensity: VisualDensity.compact,
              padding: EdgeInsets.zero,
              constraints: const BoxConstraints.tightFor(width: 34, height: 34),
              iconSize: 15,
              color: design.inkMuted,
              icon: const Icon(Icons.push_pin_outlined),
              onPressed: () => ref
                  .read(guestPinsProvider.notifier)
                  .toggle(guest.connectionId, guest.routeId),
            ),
          ],
        ),
      ),
    );
  }
}

class HomeStorage extends StatelessWidget {
  const HomeStorage({super.key, required this.storages});
  final List<StorageMount> storages;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final mounts = [...storages]
      ..sort((a, b) => (b.fraction ?? -1).compareTo(a.fraction ?? -1));
    return HomePanel(
      title: 'Storage',
      meta: '${mounts.length} datastore${mounts.length == 1 ? '' : 's'}',
      action: TextButton(
        style: TextButton.styleFrom(
          foregroundColor: design.inkMuted,
          padding: const EdgeInsets.symmetric(horizontal: 8),
          minimumSize: const Size(0, 34),
          tapTargetSize: MaterialTapTargetSize.shrinkWrap,
        ),
        onPressed: () => context.go('/home/storage'),
        child: const Text('Open'),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (mounts.isEmpty)
            Text(
              'No storage is visible yet.',
              style: design.body.copyWith(color: design.inkMuted),
            )
          else
            for (final mount in mounts.take(3))
              Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            mount.target.storage,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: design.body.copyWith(
                              fontWeight: FontWeight.w500,
                            ),
                          ),
                        ),
                        Text(
                          percent(mount.fraction),
                          style: design.mono.copyWith(
                            fontSize: 10.5,
                            color: design.ink,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 7),
                    HomeMeter(
                      value: mount.fraction,
                      height: design.isRack ? 3 : 6,
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '${bytes(mount.used)} of ${bytes(mount.total)}',
                      style: design.mono.copyWith(
                        fontSize: 9.5,
                        color: design.inkMuted,
                      ),
                    ),
                  ],
                ),
              ),
          const SizedBox(height: 2),
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton(
              style: TextButton.styleFrom(
                padding: EdgeInsets.zero,
                minimumSize: const Size(0, 34),
                tapTargetSize: MaterialTapTargetSize.shrinkWrap,
              ),
              onPressed: () => context.go('/home/storage'),
              child: const Text('Storage and backups'),
            ),
          ),
        ],
      ),
    );
  }
}

/// Maintenance windows, presented as Home chrome instead of a nested panel.
class HomeMaintenance extends ConsumerWidget {
  const HomeMaintenance({super.key});
  final Key addKey = const Key('home-maintenance-add');

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final windows = ref.watch(maintenanceProvider);
    final now = DateTime.now();
    final next = windows.isEmpty ? null : windows.first;
    return HomePanel(
      title: 'Maintenance',
      meta: windows.isEmpty
          ? 'None planned'
          : '${windows.length} window'
                '${windows.length == 1 ? '' : 's'}',
      tone: design.isRack ? HomePanelTone.plain : HomePanelTone.muted,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (next == null)
            Text(
              'The next window is empty. A window carries its own expiry and '
              'lives on this device.',
              style: design.body.copyWith(color: design.inkMuted),
            )
          else ...[
            Text(next.title, style: design.title.copyWith(fontSize: 15)),
            const SizedBox(height: 4),
            Text(
              _describeWindow(next, now),
              style: design.body.copyWith(color: design.inkMuted),
            ),
            if (next.steps.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(
                '${next.steps.length} recovery step'
                '${next.steps.length == 1 ? '' : 's'}',
                style: design.mono.copyWith(fontSize: 10),
              ),
            ],
          ],
          const SizedBox(height: 14),
          Align(
            alignment: Alignment.centerLeft,
            child: FilledButton.icon(
              key: addKey,
              style: FilledButton.styleFrom(
                backgroundColor: design.isRack ? null : design.signal,
                foregroundColor: design.isRack ? null : design.onSignal,
                minimumSize: const Size(0, 40),
                padding: const EdgeInsets.symmetric(horizontal: 14),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(design.isRack ? 4 : 999),
                ),
              ),
              onPressed: () => showAddMaintenanceWindow(context),
              icon: const Icon(Icons.build_outlined, size: 16),
              label: Text(next == null ? 'Plan a window' : 'Add another'),
            ),
          ),
        ],
      ),
    );
  }
}

/// The lab brief is Home's activity feed: changes, backups, attention and
/// journal evidence already collected for this visit, as plain rows.
class HomeActivity extends StatelessWidget {
  const HomeActivity({super.key});

  @override
  Widget build(BuildContext context) => HomePanel(
    title: 'Recent activity',
    meta: 'This visit',
    child: const LabBriefPanel(bare: true),
  );
}

/// Backup task evidence, shown in Rack's ledger voice.
class HomeRecentTasks extends ConsumerWidget {
  const HomeRecentTasks({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final state = ref.watch(backupObserverProvider);
    final tasks = [...state.tasks]
      ..sort((a, b) => b.startedAt.compareTo(a.startedAt));
    final shown = tasks.take(4).toList();
    return HomePanel(
      title: 'Recent tasks',
      meta: '${tasks.length} tracked',
      child: shown.isEmpty
          ? Text(
              'No backup tasks have been observed for this connection yet.',
              style: design.body.copyWith(color: design.inkMuted),
            )
          : Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final task in shown) _TaskRow(task: task, design: design),
              ],
            ),
    );
  }
}

class _TaskRow extends StatelessWidget {
  const _TaskRow({required this.task, required this.design});
  final ObservedBackup task;
  final HomeDesign design;

  @override
  Widget build(BuildContext context) {
    final local = task.startedAt.toLocal();
    final time =
        '${local.hour.toString().padLeft(2, '0')}:'
        '${local.minute.toString().padLeft(2, '0')}';
    final (label, color) = switch (task.result) {
      ObservedBackupResult.succeeded => ('OK', design.positive),
      ObservedBackupResult.warning => ('WARN', design.warning),
      ObservedBackupResult.failed => ('FAILED', design.negative),
      ObservedBackupResult.running => ('RUN', design.signal),
      ObservedBackupResult.unknown => ('?', design.inkMuted),
    };
    final duration = task.durationSeconds;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        children: [
          Text(time, style: design.mono.copyWith(fontSize: 10)),
          const SizedBox(width: 14),
          Expanded(
            child: Text(
              'vzdump · ${task.guestId ?? 'node'} on ${task.node}',
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: design.body.copyWith(fontSize: 12.5),
            ),
          ),
          if (duration != null)
            Text(
              duration < 90 ? '${duration}s' : '${(duration / 60).ceil()}m',
              style: design.mono.copyWith(fontSize: 10),
            ),
          const SizedBox(width: 12),
          Text(
            label,
            style: design.label.copyWith(color: color, fontSize: 9.5),
          ),
        ],
      ),
    );
  }
}

/// The strip under Bento's grid: one line of mono facts about this read.
class HomeFooterStrip extends StatelessWidget {
  const HomeFooterStrip({
    super.key,
    required this.data,
    required this.checkedAt,
  });
  final LiveInventory data;
  final DateTime? checkedAt;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final local = checkedAt?.toLocal();
    final read = local == null
        ? 'No read yet'
        : 'Last sync ${local.hour.toString().padLeft(2, '0')}:'
              '${local.minute.toString().padLeft(2, '0')}';
    return Padding(
      padding: const EdgeInsets.only(top: 4),
      child: LayoutBuilder(
        builder: (context, box) {
          final scale = MediaQuery.textScalerOf(context).scale(12) / 12;
          final wide = box.maxWidth >= 620 * scale;
          final facts = [
            read.toUpperCase(),
            '${data.running} RUNNING · ${data.stopped} STOPPED',
            '${data.nodes.length} NODES · ${data.guests.length} GUESTS',
          ];
          final style = design.mono.copyWith(
            fontSize: 9.5,
            letterSpacing: .8,
            color: design.inkMuted,
          );
          return wide
              ? Row(
                  children: [
                    Text(facts[0], style: style),
                    const Spacer(),
                    Text(facts[1], style: style),
                    const Spacer(),
                    Text(facts[2], style: style),
                  ],
                )
              : Wrap(
                  spacing: 14,
                  runSpacing: 6,
                  children: [
                    for (final fact in facts) Text(fact, style: style),
                  ],
                );
        },
      ),
    );
  }
}

String _describeWindow(MaintenanceWindow window, DateTime now) {
  final status = window.statusAt(now);
  String stamp(DateTime value) {
    final local = value.toLocal();
    return '${local.day.toString().padLeft(2, '0')}/'
        '${local.month.toString().padLeft(2, '0')} '
        '${local.hour.toString().padLeft(2, '0')}:'
        '${local.minute.toString().padLeft(2, '0')}';
  }

  return switch (status) {
    MaintenanceStatus.active =>
      'Active now, expires ${stamp(window.expiresAt)}.',
    MaintenanceStatus.scheduled =>
      'Scheduled ${stamp(window.startsAt ?? window.expiresAt)}, '
          'expires ${stamp(window.expiresAt)}.',
    MaintenanceStatus.expired =>
      'Expired ${stamp(window.expiresAt)}; kept for the record.',
  };
}
