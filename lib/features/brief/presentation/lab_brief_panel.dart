import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/shared/widgets/bento_layout.dart';
import 'package:proxmie/shared/widgets/home_canvas_section.dart';
import 'package:proxmie/shared/widgets/home_style_scope.dart';
import 'package:proxmie/shared/widgets/rack_layout.dart';
import 'package:proxmie/i18n/strings.g.dart';

import '../../connections/application/live_connection_controller.dart';
import '../../inventory/application/live_inventory_controller.dart';
import '../../inventory/domain/live_inventory.dart';
import '../../journal/application/node_journal_controller.dart';
import '../../storage/application/backup_observer.dart';
import '../application/guest_pins.dart';
import '../application/visit_marker.dart';
import '../domain/lab_brief.dart';
import '../domain/visit_marker.dart';
import 'service_links_section.dart';

/// The Home lab brief. Assembles already-collected evidence on every Home
/// visit — no new reads, no background work — and every line explains where
/// its claims come from and navigates to the evidence.
class LabBriefPanel extends ConsumerWidget {
  const LabBriefPanel({super.key, this.bare = false});

  /// Renders only the evidence rows, without section chrome. Home's activity
  /// tile supplies its own panel; the standalone section keeps the chrome.
  final bool bare;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = ref.watch(liveConnectionProvider);
    final inventory = ref.watch(liveInventoryProvider);
    final backup = ref.watch(backupObserverProvider);
    final journal = ref.watch(nodeJournalProvider);
    final pins = ref.watch(guestPinsProvider);
    final previousVisit = ref.watch(visitMarkerProvider);
    final saved = live.saved;
    if (saved == null) return const SizedBox.shrink();
    final now = DateTime.now();
    final monitoredJournal =
        journal.connectionId == saved.id && journal.node != null
        ? journal
        : null;
    final currentVisit = VisitSnapshot.fromEvidence(
      checkedAt: now,
      inventory: inventory.snapshot,
      backupTasks: backup.connectionId == saved.id ? backup.tasks : const [],
      monitoredNodes: monitoredJournal != null && monitoredJournal.monitored
          ? 1
          : 0,
      journalFindings: monitoredJournal != null && monitoredJournal.monitored
          ? monitoredJournal.findings.length
          : 0,
    );
    // Idempotent per session: records this visit for the next one without
    // touching the reported previous snapshot.
    ref.read(visitMarkerProvider.notifier).record(currentVisit);
    final brief = buildLabBrief(
      connectionName: saved.name,
      inventory: inventory.snapshot,
      inventoryFresh: inventory.fresh,
      backupTasks: backup.connectionId == saved.id ? backup.tasks : const [],
      backupCoverage: backup.connectionId == saved.id
          ? backup.coverage
          : const [],
      backupCheckedAt: backup.connectionId == saved.id
          ? backup.checkedAt
          : null,
      backupFresh: backup.fresh,
      journalSources: journal.connectionId == saved.id && journal.node != null
          ? [
              BriefJournalSource(
                node: journal.node!,
                monitored: journal.monitored,
                findings: journal.findings.length,
                permissionChecked: journal.permissionChecked,
                checkedAt: journal.checkedAt,
              ),
            ]
          : const [],
      previousVisit: previousVisit,
      currentVisit: currentVisit,
      now: now,
    );
    final briefBody = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (brief.isEmpty)
          const Text(
            'Open a node or a guest to start collecting evidence the '
            'brief can summarize.',
          ),
        for (final entry in brief.entries)
          _BriefRow(entry: entry, connectionName: saved.name),
      ],
    );
    if (bare) return briefBody;
    final briefSection = HomeCanvasSection(
      title: t.serviceCanvas.labBrief,
      meta: brief.isEmpty ? null : '${brief.entries.length}',
      child: briefBody,
    );
    final pinsSection = pins.isEmpty
        ? null
        : _PinnedGuestsSection(
            connectionId: saved.id,
            inventory: inventory.snapshot,
          );
    // Rack stacks the same sections as bands; bento keeps its two-column grid.
    if (HomeStyleScope.of(context) == HomeStyle.rack) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const ServiceLinksSection(),
          const SizedBox(height: 12),
          briefSection,
          if (pinsSection != null) ...[const SizedBox(height: 12), pinsSection],
        ],
      );
    }
    return BentoGrid(
      children: [
        const BentoSlot(span: 2, child: ServiceLinksSection()),
        briefSection,
        if (pinsSection != null) BentoSlot(span: 1, child: pinsSection),
      ],
    );
  }
}

const _rowPadding = EdgeInsets.symmetric(vertical: 6);

/// Compact flush action shared by the panel's list rows: padding is removed
/// so the label starts exactly at the row's text edge.
ButtonStyle _rowActionStyle() => TextButton.styleFrom(
  padding: EdgeInsets.zero,
  minimumSize: const Size(0, 36),
  visualDensity: VisualDensity.compact,
);

/// A row's trailing icon action with stable 40×40 bounds, so it never
/// inflates the row or shifts the leading icon off the text line.
IconButton _rowIconButton({
  required String tooltip,
  required IconData icon,
  required VoidCallback onPressed,
  Color? color,
}) => IconButton(
  tooltip: tooltip,
  padding: EdgeInsets.zero,
  constraints: const BoxConstraints.tightFor(width: 40, height: 40),
  iconSize: 18,
  icon: Icon(icon, color: color),
  onPressed: onPressed,
);

class _BriefRow extends StatelessWidget {
  const _BriefRow({required this.entry, required this.connectionName});
  final BriefEntry entry;
  final String connectionName;

  IconData get _icon => switch (entry.kind) {
    BriefKind.changes => Icons.timeline_outlined,
    BriefKind.backup => Icons.archive_outlined,
    BriefKind.attention => Icons.flag_outlined,
    BriefKind.journal => Icons.receipt_long_outlined,
  };

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final rack = HomeStyleScope.of(context) == HomeStyle.rack;
    // Rack gives the one alert-shaped entry an annunciator block in the
    // accent's container colour; everything else stays a hairline row.
    final alert = rack && entry.kind == BriefKind.attention;
    final ink = alert ? colors.onSecondaryContainer : null;
    final detailInk = alert
        ? colors.onSecondaryContainer.withValues(alpha: .82)
        : null;
    return Container(
      padding: EdgeInsets.symmetric(
        vertical: rack ? 8 : 10,
        horizontal: alert ? 12 : 0,
      ),
      margin: alert ? const EdgeInsets.only(bottom: 6) : EdgeInsets.zero,
      decoration: alert
          ? BoxDecoration(
              color: colors.secondaryContainer,
              borderRadius: BorderRadius.circular(3),
            )
          : BoxDecoration(
              border: Border(
                bottom: BorderSide(
                  color: colors.outlineVariant.withValues(alpha: .5),
                ),
              ),
            ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // Icon, headline and actions share one centered row so the icon
          // sits on the headline's line instead of above it.
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Icon(
                _icon,
                size: 20,
                color:
                    ink ??
                    switch (entry.kind) {
                      BriefKind.attention => colors.error,
                      BriefKind.changes => colors.primary,
                      // Accent, never the palette's fixed magenta: backup
                      // evidence has to read as part of the chosen accent.
                      BriefKind.backup => colors.primary,
                      BriefKind.journal => colors.secondary,
                    },
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  entry.headline,
                  style: theme.textTheme.titleSmall?.copyWith(color: ink),
                ),
              ),
              if (entry.lastKnown) ...[
                const SizedBox(width: 8),
                Tooltip(
                  message: 'Last-known, not fresh',
                  child: Icon(
                    Icons.history,
                    size: 16,
                    color: ink ?? colors.onSurfaceVariant,
                  ),
                ),
              ],
              _rowIconButton(
                tooltip: 'Why am I seeing this?',
                icon: Icons.help_outline,
                // An IconButton does not take its colour from an IconTheme, so
                // the glyph needs the row's own ink explicitly: left to the
                // default it disappeared into dark panels.
                color: ink ?? colors.onSurfaceVariant,
                onPressed: () => _explain(context),
              ),
            ],
          ),
          const SizedBox(height: 2),
          // Detail and action share the headline's left edge (icon 20 + gap 10).
          Padding(
            padding: const EdgeInsets.only(left: 30),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  entry.detail,
                  style: theme.textTheme.bodySmall?.copyWith(color: detailInk),
                ),
                if (entry.route != null)
                  TextButton(
                    style: alert
                        ? _rowActionStyle().copyWith(
                            foregroundColor: WidgetStatePropertyAll(ink),
                          )
                        : _rowActionStyle(),
                    onPressed: () => context.push(entry.route!),
                    child: const Text('See details'),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  void _explain(BuildContext context) {
    final checked = entry.checkedAt?.toLocal();
    final when = checked == null
        ? 'no timestamp recorded'
        : '${checked.hour.toString().padLeft(2, '0')}:'
              '${checked.minute.toString().padLeft(2, '0')}';
    showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Why am I seeing this?'),
        content: Text(
          '${entry.why}\n\nConnection: $connectionName. Evidence checked at: '
          '$when${entry.lastKnown ? ' · last-known, not fresh' : ''}.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: const Text('Close'),
          ),
        ],
      ),
    );
  }
}

Color _guestStatusColor(BuildContext context, GuestStatus status) {
  final colors = Theme.of(context).colorScheme;
  return switch (status) {
    GuestStatus.running => colors.connectionOnline,
    GuestStatus.stopped => colors.resourceStopped,
    GuestStatus.unknown => colors.onSurfaceVariant,
  };
}

/// Pinned guests for the active connection, resolved against the current
/// inventory. A pin whose guest is no longer visible stays listed and says
/// so — it is never silently dropped.
class _PinnedGuestsSection extends ConsumerWidget {
  const _PinnedGuestsSection({
    required this.connectionId,
    required this.inventory,
  });

  final String connectionId;
  final LiveInventory? inventory;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final guests = inventory?.guests ?? const [];
    final resolved = <(LiveGuest, String)>[];
    final stale = <({String connectionId, String routeId})>[];
    for (final key in ref.watch(guestPinsProvider)) {
      final parsed = parsePinKey(key);
      if (parsed == null || parsed.connectionId != connectionId) continue;
      LiveGuest? match;
      for (final guest in guests) {
        if (guest.routeId == parsed.routeId) {
          match = guest;
          break;
        }
      }
      if (match == null) {
        stale.add(parsed);
      } else {
        resolved.add((match, parsed.routeId));
      }
    }
    final rack = HomeStyleScope.of(context) == HomeStyle.rack;
    return HomeCanvasSection(
      title: t.serviceCanvas.pinnedGuests,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (rack)
            for (final (guest, routeId) in resolved)
              RackRow(
                leading: RackLed(
                  color: _guestStatusColor(context, guest.status),
                ),
                title: guest.name,
                meta: '${guest.kind.shortLabel} ${guest.id} · ${guest.node}',
                trailing: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    TextButton(
                      style: _rowActionStyle(),
                      onPressed: () => context.push('/guests/$routeId'),
                      child: const Text('Open'),
                    ),
                    _rowIconButton(
                      tooltip: 'Unpin ${guest.name}',
                      icon: Icons.close,
                      onPressed: () => ref
                          .read(guestPinsProvider.notifier)
                          .toggle(connectionId, routeId),
                    ),
                  ],
                ),
                onTap: () => context.push('/guests/$routeId'),
              )
          else
            LayoutBuilder(
              builder: (context, box) {
                final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
                final columns = box.maxWidth >= 760 * scale ? 2 : 1;
                return Wrap(
                  spacing: 16,
                  runSpacing: 12,
                  children: [
                    for (final (guest, routeId) in resolved)
                      Container(
                        width: (box.maxWidth - 16 * (columns - 1)) / columns,
                        padding: const EdgeInsets.symmetric(vertical: 10),
                        decoration: BoxDecoration(
                          border: Border(
                            bottom: BorderSide(
                              color: Theme.of(context)
                                  .colorScheme
                                  .outlineVariant
                                  .withValues(alpha: .5),
                            ),
                          ),
                        ),
                        child: Row(
                          children: [
                            Icon(
                              Icons.push_pin,
                              size: 20,
                              color: Theme.of(context).colorScheme.primary,
                            ),
                            const SizedBox(width: 10),
                            Expanded(
                              child: Text(
                                '${guest.name} · ${guest.kind.shortLabel} ${guest.id}'
                                ' on ${guest.node}',
                              ),
                            ),
                            TextButton(
                              style: _rowActionStyle(),
                              onPressed: () => context.push('/guests/$routeId'),
                              child: const Text('Open'),
                            ),
                            _rowIconButton(
                              tooltip: 'Unpin ${guest.name}',
                              icon: Icons.close,
                              onPressed: () => ref
                                  .read(guestPinsProvider.notifier)
                                  .toggle(connectionId, routeId),
                            ),
                          ],
                        ),
                      ),
                  ],
                );
              },
            ),
          for (final parsed in stale)
            Padding(
              padding: _rowPadding,
              child: Row(
                children: [
                  Icon(
                    Icons.push_pin,
                    size: 20,
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                  ),
                  const SizedBox(width: 10),
                  const Expanded(
                    child: Text(
                      'A pinned VM or LXC is not visible in the current '
                      'inventory. It may have been removed or its permissions '
                      'changed.',
                    ),
                  ),
                  TextButton(
                    style: _rowActionStyle(),
                    onPressed: () => ref
                        .read(guestPinsProvider.notifier)
                        .toggle(parsed.connectionId, parsed.routeId),
                    child: const Text('Unpin'),
                  ),
                ],
              ),
            ),
          const SizedBox(height: 8),
          Text(
            'Pins live on this device, for this connection only.',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
      ),
    );
  }
}
