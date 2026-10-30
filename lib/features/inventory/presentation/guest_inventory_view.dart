import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/i18n/strings.g.dart';

import '../application/live_inventory_controller.dart';
import '../domain/inventory_format.dart';
import '../domain/live_inventory.dart';
import '../domain/saved_guest_filter.dart';

/// Page heading shared by both Home styles. The style decides the geometry and
/// type; the content, destinations and counts stay identical.
class GuestInventoryHeader extends ConsumerWidget {
  const GuestInventoryHeader({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final inventory = ref.watch(liveInventoryProvider);
    final live = ref.watch(liveConnectionProvider);
    final data = inventory.snapshot;
    final fresh = inventory.fresh && live.connected;
    final local = data?.checkedAt.toLocal();
    final time = local == null
        ? null
        : '${local.hour.toString().padLeft(2, '0')}:'
              '${local.minute.toString().padLeft(2, '0')}';
    return LayoutBuilder(
      builder: (context, constraints) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final wide = constraints.maxWidth >= 980 * scale;
        final compactTitle = constraints.maxWidth < 550 * scale;
        final title = Text(
          t.guestInventory.title,
          key: const Key('guest-inventory-heading'),
          style: design.display.copyWith(
            fontSize: design.isRack
                ? (compactTitle ? 30 : 32)
                : (compactTitle ? 36 : 46),
            fontWeight: FontWeight.w600,
            height: design.isRack ? 1.04 : 1,
            letterSpacing: design.isRack ? -.8 : -1.9,
          ),
        );
        final summary = data == null
            ? null
            : _GuestSummaryLine(
                visible: data.guests.length,
                running: data.running,
                stopped: data.stopped,
                templates: data.guests.where((guest) => guest.template).length,
                unknown: data.unknown,
              );
        final titleBlock = Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            title,
            if (summary != null) ...[
              SizedBox(height: design.isRack ? 9 : 10),
              summary,
            ],
          ],
        );
        final actions = data == null ? null : _GuestActionBar(compact: wide);
        return Padding(
          padding: EdgeInsets.only(bottom: design.isRack ? 18 : 16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              _GuestTopLine(data: data, fresh: fresh, time: time),
              SizedBox(height: design.isRack ? 12 : 10),
              if (wide)
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(child: titleBlock),
                    if (actions != null) ...[
                      const SizedBox(width: 16),
                      actions,
                    ],
                  ],
                )
              else ...[
                titleBlock,
                if (actions != null) ...[const SizedBox(height: 14), actions],
              ],
            ],
          ),
        );
      },
    );
  }
}

class _GuestTopLine extends StatelessWidget {
  const _GuestTopLine({
    required this.data,
    required this.fresh,
    required this.time,
  });

  final LiveInventory? data;
  final bool fresh;
  final String? time;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    if (design.isRack) {
      final eyebrow = Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(width: 24, height: 1, color: design.hairline),
          const SizedBox(width: 8),
          Text(
            'INVENTORY',
            style: design.label.copyWith(
              fontSize: 9.5,
              letterSpacing: 1.5,
              color: design.inkMuted,
            ),
          ),
        ],
      );
      final stamp = data == null
          ? null
          : Text(
              '${fresh ? 'FRESH' : 'LAST-KNOWN'} · '
              '${data!.nodes.length} '
              '${data!.nodes.length == 1 ? 'NODE' : 'NODES'} · '
              '${data!.guests.length} VISIBLE',
              style: design.mono.copyWith(
                fontSize: 9.5,
                letterSpacing: .8,
                color: design.inkMuted,
              ),
            );
      return Wrap(
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 12,
        runSpacing: 4,
        children: [eyebrow, if (stamp != null) stamp],
      );
    }
    final crumb = Wrap(
      crossAxisAlignment: WrapCrossAlignment.center,
      spacing: 8,
      children: [
        Text(
          'Inventory',
          style: design.body.copyWith(fontSize: 12.5, color: design.inkMuted),
        ),
        Text(
          '/',
          style: design.body.copyWith(fontSize: 12.5, color: design.hairline),
        ),
        Text(
          t.guestInventory.title,
          style: design.body.copyWith(
            fontSize: 12.5,
            fontWeight: FontWeight.w600,
            color: design.ink,
          ),
        ),
      ],
    );
    final pill = data == null
        ? null
        : Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
            decoration: BoxDecoration(
              color: design.tileFill(context),
              border: Border.all(color: design.hairline),
              borderRadius: BorderRadius.circular(999),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(
                  fresh ? Icons.circle : Icons.history,
                  size: fresh ? 6 : 10,
                  color: fresh ? design.positive : design.inkMuted,
                ),
                const SizedBox(width: 6),
                Flexible(
                  child: Text(
                    '${fresh ? 'Fresh' : 'Last-known'}'
                    '${time == null ? '' : ' · read $time'}',
                    style: design.body.copyWith(
                      fontSize: 10.5,
                      color: design.inkMuted,
                    ),
                  ),
                ),
              ],
            ),
          );
    return Wrap(
      alignment: WrapAlignment.spaceBetween,
      crossAxisAlignment: WrapCrossAlignment.center,
      spacing: 12,
      runSpacing: 6,
      children: [crumb, if (pill != null) pill],
    );
  }
}

class _GuestSummaryLine extends StatelessWidget {
  const _GuestSummaryLine({
    required this.visible,
    required this.running,
    required this.stopped,
    required this.templates,
    required this.unknown,
  });

  final int visible, running, stopped, templates, unknown;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final style = design.isRack
        ? design.mono.copyWith(fontSize: 10.5, letterSpacing: .3)
        : design.body.copyWith(fontSize: 12.5, color: design.inkMuted);
    final number = style.copyWith(
      color: design.ink,
      fontWeight: FontWeight.w600,
    );
    final spans = <InlineSpan>[];
    void add(String count, String label, {Color? color}) {
      if (spans.isNotEmpty) {
        spans.add(
          TextSpan(
            text: '  ·  ',
            style: style.copyWith(color: design.inkMuted.withValues(alpha: .6)),
          ),
        );
      }
      spans.add(
        TextSpan(
          text: count,
          style: number.copyWith(color: color ?? design.ink),
        ),
      );
      spans.add(
        TextSpan(
          text: ' $label',
          style: style.copyWith(color: color ?? design.inkMuted),
        ),
      );
    }

    add('$visible', 'visible');
    add('$running', 'running', color: design.positive);
    add('$stopped', 'stopped', color: design.negative);
    add('$templates', 'template');
    add('$unknown', 'unknown');
    return Text.rich(TextSpan(children: spans), softWrap: true);
  }
}

class _GuestActionBar extends StatelessWidget {
  const _GuestActionBar({required this.compact});

  final bool compact;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final height = rack ? 32.0 : 38.0;
    final width = rack ? 160.0 : 172.0;
    final radius = BorderRadius.circular(rack ? 3 : 12);
    final textStyle = design.body.copyWith(
      fontSize: rack ? 11.5 : 12.5,
      fontWeight: FontWeight.w600,
    );
    final base = ButtonStyle(
      minimumSize: WidgetStatePropertyAll(Size(0, compact ? height : 48)),
      maximumSize: compact ? WidgetStatePropertyAll(Size(width, height)) : null,
      padding: const WidgetStatePropertyAll(
        EdgeInsets.symmetric(horizontal: 8),
      ),
      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
      visualDensity: VisualDensity.compact,
      shape: WidgetStatePropertyAll(
        RoundedRectangleBorder(borderRadius: radius),
      ),
      textStyle: WidgetStatePropertyAll(textStyle),
    );
    ButtonStyle styleFor({
      Color? foreground,
      Color? background,
      BorderSide? side,
    }) {
      var style = base.copyWith(
        foregroundColor: WidgetStatePropertyAll(foreground ?? design.ink),
      );
      if (background != null) {
        style = style.copyWith(
          backgroundColor: WidgetStatePropertyAll(background),
        );
      }
      if (side != null) {
        style = style.copyWith(side: WidgetStatePropertyAll(side));
      }
      return style;
    }

    Widget child(IconData icon, String label, {Color? iconColor}) => Row(
      mainAxisSize: MainAxisSize.min,
      mainAxisAlignment: MainAxisAlignment.center,
      children: [
        Icon(icon, size: compact ? 14 : 16, color: iconColor),
        const SizedBox(width: 7),
        Flexible(
          child: Text(
            label,
            maxLines: compact ? 1 : 2,
            overflow: TextOverflow.ellipsis,
            textAlign: TextAlign.center,
          ),
        ),
      ],
    );

    Widget slot(Widget button) => compact
        ? SizedBox(width: width, height: height, child: button)
        : Expanded(child: button);

    return IntrinsicHeight(
      child: Row(
        spacing: 8,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          slot(
            TextButton(
              key: const Key('guest-activity'),
              onPressed: () => context.push('/guests/activity'),
              style: styleFor(foreground: design.inkMuted),
              child: child(Icons.history, t.guestReuse.activity),
            ),
          ),
          slot(
            OutlinedButton(
              key: const Key('reuse-guest'),
              onPressed: () => context.push('/guests/clone'),
              style: styleFor(
                foreground: design.ink,
                side: BorderSide(color: design.hairline),
              ),
              child: child(Icons.copy_all, t.guestInventory.reuseTemplate),
            ),
          ),
          slot(
            FilledButton(
              key: const Key('create-guest'),
              onPressed: () => context.push('/guests/create'),
              style: styleFor(
                foreground: rack ? design.onSignal : design.onInkTile,
                background: rack ? design.signal : design.inkTile,
              ),
              child: child(
                Icons.add,
                t.guestInventory.createGuest,
                iconColor: rack ? design.onSignal : design.signal,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Search + filters in one surface. Rack splits type and state across two
/// hairline rows; Bento keeps them together and puts saved presets underneath.
class GuestInventoryFilterBar extends StatelessWidget {
  const GuestInventoryFilterBar({
    super.key,
    required this.searchController,
    required this.query,
    required this.onSearchChanged,
    required this.onClearSearch,
    required this.kind,
    required this.onKindChanged,
    required this.filter,
    required this.onFilterChanged,
    required this.saved,
    required this.isSavedSelected,
    required this.onSavedSelected,
    required this.onSavedRemoved,
    required this.onSaveFilter,
    required this.resultLabel,
  });

  final TextEditingController searchController;
  final String query;
  final ValueChanged<String> onSearchChanged;
  final VoidCallback onClearSearch;
  final GuestKind? kind;
  final ValueChanged<GuestKind?> onKindChanged;
  final GuestStateFilter filter;
  final ValueChanged<GuestStateFilter> onFilterChanged;
  final List<SavedGuestFilter> saved;
  final bool Function(SavedGuestFilter) isSavedSelected;
  final ValueChanged<SavedGuestFilter> onSavedSelected;
  final ValueChanged<SavedGuestFilter> onSavedRemoved;
  final VoidCallback onSaveFilter;
  final String resultLabel;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, constraints) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final wide =
            constraints.maxWidth >= (design.isRack ? 900 : 1040) * scale;
        final search = _GuestSearchField(
          controller: searchController,
          query: query,
          onChanged: onSearchChanged,
          onClear: onClearSearch,
        );
        final searchSlot = wide
            ? SizedBox(width: design.isRack ? 340 : 330, child: search)
            : search;
        final typeGroup = _filterGroup(context, 'TYPE', [
          _chip(context, 'All types', kind == null, () => onKindChanged(null)),
          for (final value in GuestKind.values)
            _chip(
              context,
              value.pluralLabel,
              kind == value,
              () => onKindChanged(value),
            ),
        ]);
        final stateGroup = _filterGroup(context, 'STATE', [
          for (final value in GuestStateFilter.values)
            _chip(
              context,
              value.label,
              filter == value,
              () => onFilterChanged(value),
              color: _stateColor(context, value),
            ),
        ]);
        final save = _SaveFilterAction(
          rack: design.isRack,
          onPressed: onSaveFilter,
        );
        final savedChips = [
          for (final item in saved) _savedChip(context, item),
        ];
        final result = Text(
          resultLabel,
          key: const Key('guest-inventory-count'),
          style: design.isRack
              ? design.mono.copyWith(fontSize: 9.5, color: design.inkMuted)
              : design.body.copyWith(fontSize: 10.5, color: design.inkMuted),
        );

        Widget firstRow;
        Widget secondRow;
        if (design.isRack) {
          if (wide) {
            firstRow = Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                searchSlot,
                const SizedBox(width: 14),
                Expanded(child: typeGroup),
                const SizedBox(width: 12),
                save,
              ],
            );
            secondRow = Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                Expanded(child: stateGroup),
                const SizedBox(width: 12),
                if (savedChips.isNotEmpty) ...[
                  Flexible(
                    child: Wrap(
                      alignment: WrapAlignment.end,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      spacing: 6,
                      runSpacing: 6,
                      children: savedChips,
                    ),
                  ),
                  const SizedBox(width: 10),
                ],
                result,
              ],
            );
          } else {
            firstRow = Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                searchSlot,
                const SizedBox(height: 10),
                typeGroup,
                const SizedBox(height: 8),
                Align(alignment: Alignment.centerLeft, child: save),
              ],
            );
            secondRow = Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                stateGroup,
                if (savedChips.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: savedChips,
                  ),
                ],
                const SizedBox(height: 8),
                Align(alignment: Alignment.centerRight, child: result),
              ],
            );
          }
        } else {
          if (wide) {
            firstRow = Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                searchSlot,
                const SizedBox(width: 14),
                typeGroup,
                const SizedBox(width: 18),
                Expanded(child: stateGroup),
              ],
            );
            secondRow = Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                Expanded(
                  child: Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [...savedChips, save],
                  ),
                ),
                const SizedBox(width: 10),
                result,
              ],
            );
          } else {
            firstRow = Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                searchSlot,
                const SizedBox(height: 10),
                typeGroup,
                const SizedBox(height: 8),
                stateGroup,
              ],
            );
            secondRow = Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (savedChips.isNotEmpty) ...[
                  Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: savedChips,
                  ),
                  const SizedBox(height: 7),
                ],
                Align(alignment: Alignment.centerLeft, child: save),
                const SizedBox(height: 6),
                Align(alignment: Alignment.centerRight, child: result),
              ],
            );
          }
        }

        return Container(
          padding: EdgeInsets.fromLTRB(
            design.isRack ? 14 : 16,
            design.isRack ? 13 : 15,
            design.isRack ? 14 : 16,
            design.isRack ? 12 : 13,
          ),
          decoration: BoxDecoration(
            color: design.tileFill(context),
            borderRadius: design.tileRadius,
            border: Border.all(
              color: design.isRack
                  ? design.hairline
                  : design.hairline.withValues(alpha: .7),
            ),
            boxShadow: design.isRack
                ? null
                : [
                    BoxShadow(
                      color: Colors.black.withValues(
                        alpha: design.isDark ? .16 : .03,
                      ),
                      blurRadius: 18,
                      offset: const Offset(0, 6),
                    ),
                  ],
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              firstRow,
              Container(
                height: 1,
                margin: const EdgeInsets.symmetric(vertical: 10),
                color: design.hairline,
              ),
              secondRow,
            ],
          ),
        );
      },
    );
  }

  Widget _filterGroup(BuildContext context, String label, List<Widget> chips) {
    final design = HomeDesign.of(context);
    return Wrap(
      spacing: 6,
      runSpacing: 6,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        Text(
          label,
          style: design.label.copyWith(
            fontSize: 9,
            letterSpacing: 1.1,
            color: design.inkMuted,
          ),
        ),
        ...chips,
      ],
    );
  }

  Widget _chip(
    BuildContext context,
    String label,
    bool selected,
    VoidCallback onSelected, {
    Color? color,
  }) {
    final design = HomeDesign.of(context);
    final radius = BorderRadius.circular(design.isRack ? 3 : 999);
    return ChoiceChip(
      label: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (color != null) ...[
            Container(
              width: 5,
              height: 5,
              decoration: BoxDecoration(color: color, shape: BoxShape.circle),
            ),
            const SizedBox(width: 5),
          ],
          Text(label),
        ],
      ),
      selected: selected,
      onSelected: (_) => onSelected(),
      showCheckmark: false,
      backgroundColor: Colors.transparent,
      selectedColor: design.tileFill(context, design.tileMuted),
      side: design.isRack
          ? BorderSide(
              color: selected
                  ? design.inkMuted.withValues(alpha: .35)
                  : design.hairline,
            )
          : BorderSide(color: selected ? Colors.transparent : design.hairline),
      shape: RoundedRectangleBorder(borderRadius: radius),
      labelStyle: design.body.copyWith(
        fontSize: design.isRack ? 11 : 11.5,
        fontWeight: selected ? FontWeight.w600 : FontWeight.w500,
        color: selected ? design.ink : design.inkMuted,
      ),
      labelPadding: EdgeInsets.zero,
      padding: EdgeInsets.symmetric(horizontal: design.isRack ? 8 : 10),
      materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
      visualDensity: VisualDensity.compact,
      pressElevation: 0,
    );
  }

  Widget _savedChip(BuildContext context, SavedGuestFilter item) {
    final design = HomeDesign.of(context);
    return InputChip(
      key: ValueKey('saved-filter/${item.id}'),
      avatar: Icon(Icons.bookmark_outline, size: 13, color: design.signal),
      label: Text(item.name),
      selected: isSavedSelected(item),
      onSelected: (_) => onSavedSelected(item),
      onDeleted: () => onSavedRemoved(item),
      deleteIcon: const Icon(Icons.close, size: 13),
      deleteButtonTooltipMessage: 'Delete ${item.name}',
      showCheckmark: false,
      backgroundColor: design.signal.withValues(alpha: .06),
      selectedColor: design.signal.withValues(alpha: .10),
      side: BorderSide(color: design.signal.withValues(alpha: .28)),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(design.isRack ? 3 : 999),
      ),
      labelStyle: design.body.copyWith(fontSize: 10.5, color: design.ink),
      labelPadding: const EdgeInsets.only(left: 2, right: 2),
      padding: EdgeInsets.zero,
      materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
      visualDensity: VisualDensity.compact,
    );
  }

  Color? _stateColor(BuildContext context, GuestStateFilter filter) {
    final design = HomeDesign.of(context);
    final colors = Theme.of(context).colorScheme;
    return switch (filter) {
      GuestStateFilter.running => colors.connectionOnline,
      GuestStateFilter.stopped => colors.resourceStopped,
      GuestStateFilter.unknown => design.warning,
      _ => null,
    };
  }
}

class _GuestSearchField extends StatelessWidget {
  const _GuestSearchField({
    required this.controller,
    required this.query,
    required this.onChanged,
    required this.onClear,
  });

  final TextEditingController controller;
  final String query;
  final ValueChanged<String> onChanged;
  final VoidCallback onClear;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final radius = BorderRadius.circular(design.isRack ? 3 : 999);
    final side = design.isRack
        ? BorderSide(color: design.hairline)
        : BorderSide.none;
    return SizedBox(
      height: design.isRack ? 40 : 42,
      child: TextField(
        key: const Key('live-guest-search'),
        controller: controller,
        onChanged: onChanged,
        style: design.body.copyWith(
          fontSize: design.isRack ? 12 : 12.5,
          color: design.ink,
        ),
        textAlignVertical: TextAlignVertical.center,
        decoration: InputDecoration(
          isDense: true,
          filled: true,
          fillColor: design.tileFill(context, design.tileMuted),
          hintText: 'Find a VM or LXC',
          hintStyle: design.body.copyWith(
            fontSize: design.isRack ? 12 : 12.5,
            color: design.inkMuted.withValues(alpha: .82),
          ),
          prefixIcon: Icon(Icons.search, size: 17, color: design.inkMuted),
          prefixIconConstraints: const BoxConstraints(
            minWidth: 38,
            minHeight: 38,
          ),
          suffixIcon: query.isEmpty
              ? null
              : IconButton(
                  tooltip: 'Clear search',
                  onPressed: onClear,
                  icon: Icon(Icons.close, size: 16, color: design.inkMuted),
                  padding: EdgeInsets.zero,
                  constraints: const BoxConstraints.tightFor(
                    width: 34,
                    height: 34,
                  ),
                ),
          suffixIconConstraints: const BoxConstraints(
            minWidth: 34,
            minHeight: 34,
          ),
          contentPadding: const EdgeInsets.only(right: 10),
          border: OutlineInputBorder(borderRadius: radius, borderSide: side),
          enabledBorder: OutlineInputBorder(
            borderRadius: radius,
            borderSide: side,
          ),
          focusedBorder: OutlineInputBorder(
            borderRadius: radius,
            borderSide: BorderSide(color: design.signal.withValues(alpha: .62)),
          ),
        ),
      ),
    );
  }
}

class _SaveFilterAction extends StatelessWidget {
  const _SaveFilterAction({required this.rack, required this.onPressed});

  final bool rack;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final label = Text(
      'Save current filter',
      style: design.body.copyWith(fontSize: 10.5, color: design.inkMuted),
    );
    const icon = Icon(Icons.bookmark_add_outlined, size: 13);
    if (rack) {
      return OutlinedButton.icon(
        key: const Key('save-current-filter'),
        onPressed: onPressed,
        style: OutlinedButton.styleFrom(
          foregroundColor: design.inkMuted,
          side: BorderSide(color: design.hairline),
          minimumSize: const Size(0, 28),
          padding: const EdgeInsets.symmetric(horizontal: 8),
          tapTargetSize: MaterialTapTargetSize.shrinkWrap,
          visualDensity: VisualDensity.compact,
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(3)),
        ),
        icon: icon,
        label: label,
      );
    }
    return TextButton.icon(
      key: const Key('save-current-filter'),
      onPressed: onPressed,
      style: TextButton.styleFrom(
        foregroundColor: design.inkMuted,
        minimumSize: const Size(0, 28),
        padding: const EdgeInsets.symmetric(horizontal: 4),
        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
        visualDensity: VisualDensity.compact,
      ),
      icon: icon,
      label: label,
    );
  }
}

class GuestInventoryRoster extends StatelessWidget {
  const GuestInventoryRoster({
    super.key,
    required this.guests,
    required this.total,
    required this.nodeCount,
    required this.fresh,
    required this.expandedGuestKey,
    required this.onToggle,
    required this.expandedBuilder,
    required this.emptyTitle,
    required this.emptyMessage,
  });

  final List<LiveGuest> guests;
  final int total, nodeCount;
  final bool fresh;
  final String? expandedGuestKey;
  final ValueChanged<String> onToggle;
  final Widget Function(LiveGuest guest) expandedBuilder;
  final String emptyTitle, emptyMessage;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, constraints) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final wide = constraints.maxWidth >= 760 * scale;
        final showDisk = constraints.maxWidth >= 1000 * scale;
        return Container(
          decoration: BoxDecoration(
            color: design.tileFill(context),
            borderRadius: design.tileRadius,
            border: Border.all(
              color: design.isRack
                  ? design.hairline
                  : design.hairline.withValues(alpha: .7),
            ),
            boxShadow: design.isRack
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
          clipBehavior: Clip.antiAlias,
          child: Material(
            color: Colors.transparent,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (!design.isRack)
                  _BentoRosterHeader(total: total, nodeCount: nodeCount),
                if (wide && guests.isNotEmpty)
                  Container(
                    key: const Key('guest-inventory-columns'),
                    padding: EdgeInsets.symmetric(
                      horizontal: design.isRack ? 14 : 20,
                      vertical: design.isRack ? 11 : 9,
                    ),
                    decoration: BoxDecoration(
                      color: design.tileFill(context, design.tileMuted),
                      border: Border(
                        top: BorderSide(
                          color: design.isRack
                              ? Colors.transparent
                              : design.hairline,
                        ),
                        bottom: BorderSide(color: design.hairline),
                      ),
                    ),
                    child: _GuestListColumns(
                      identity: _columnLabel(
                        context,
                        t.guestInventory.nameColumn,
                      ),
                      state: _columnLabel(
                        context,
                        t.guestInventory.stateColumn,
                      ),
                      cpu: _columnLabel(context, t.guestInventory.cpu),
                      memory: _columnLabel(context, t.guestInventory.memory),
                      disk: showDisk
                          ? _columnLabel(context, t.guestInventory.rootDisk)
                          : null,
                      trailing: const SizedBox(),
                    ),
                  ),
                if (guests.isEmpty)
                  _GuestEmptyRoster(title: emptyTitle, message: emptyMessage)
                else
                  for (var index = 0; index < guests.length; index++) ...[
                    _GuestRosterRow(
                      key: ValueKey(guests[index].key),
                      guest: guests[index],
                      fresh: fresh,
                      wide: wide,
                      showDisk: showDisk,
                      expanded: expandedGuestKey == guests[index].key,
                      expandedBuilder: expandedBuilder,
                      onToggle: () => onToggle(guests[index].key),
                    ),
                    if (index < guests.length - 1)
                      Divider(height: 1, color: design.hairline),
                  ],
                _GuestRosterFooter(visible: guests.length, total: total),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _columnLabel(BuildContext context, String value) {
    final design = HomeDesign.of(context);
    return Text(
      value.toUpperCase(),
      maxLines: 1,
      overflow: TextOverflow.ellipsis,
      style: design.label.copyWith(
        fontSize: design.isRack ? 8.5 : 9,
        letterSpacing: design.isRack ? 1.2 : 1.1,
        color: design.inkMuted,
      ),
    );
  }
}

class _BentoRosterHeader extends StatelessWidget {
  const _BentoRosterHeader({required this.total, required this.nodeCount});

  final int total, nodeCount;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final meta = Text(
      'All guests this sign-in can see',
      style: design.body.copyWith(fontSize: 11.5, color: design.inkMuted),
    );
    final right = Wrap(
      spacing: 12,
      runSpacing: 2,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.circle, size: 6, color: design.positive),
            const SizedBox(width: 6),
            Text(
              '$nodeCount ${nodeCount == 1 ? 'node' : 'nodes'}',
              style: design.body.copyWith(
                fontSize: 10.5,
                color: design.inkMuted,
              ),
            ),
          ],
        ),
        Text(
          '$total visible',
          style: design.body.copyWith(
            fontSize: 10.5,
            fontWeight: FontWeight.w600,
            color: design.inkMuted,
          ),
        ),
      ],
    );
    return LayoutBuilder(
      builder: (context, constraints) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        if (constraints.maxWidth < 600 * scale) {
          return Padding(
            padding: const EdgeInsets.fromLTRB(18, 16, 18, 13),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Roster', style: design.title),
                const SizedBox(height: 3),
                meta,
                const SizedBox(height: 7),
                right,
              ],
            ),
          );
        }
        return Padding(
          padding: const EdgeInsets.fromLTRB(20, 16, 20, 13),
          child: Row(
            children: [
              Text('Roster', style: design.title),
              const SizedBox(width: 10),
              Expanded(child: meta),
              const SizedBox(width: 12),
              right,
            ],
          ),
        );
      },
    );
  }
}

class _GuestRosterRow extends StatelessWidget {
  const _GuestRosterRow({
    super.key,
    required this.guest,
    required this.fresh,
    required this.wide,
    required this.showDisk,
    required this.expanded,
    required this.expandedBuilder,
    required this.onToggle,
  });

  final LiveGuest guest;
  final bool fresh, wide, showDisk, expanded;
  final Widget Function(LiveGuest guest) expandedBuilder;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final active = !guest.template && guest.status == GuestStatus.running;
    final metrics = guest.metrics;
    final status = _GuestStatusBadge(guest: guest, fresh: fresh);
    final type = _GuestTypeTile(guest: guest);
    final identity = _GuestIdentity(guest: guest, wide: wide);
    final cpu = _GuestMetric(
      value: active ? _compactPercent(metrics.cpu) : '—',
      caption: active
          ? (metrics.cpus == null
                ? 'CPU count unavailable'
                : '${metrics.cpus} vCPU')
          : guest.template
          ? 'No usage'
          : metrics.cpus == null
          ? 'Not reported'
          : '${metrics.cpus} vCPU configured',
    );
    final memory = _GuestMetric(
      value: guest.template
          ? '—'
          : active
          ? _compactBytes(metrics.memory)
          : _compactBytes(metrics.maxMemory),
      unit: active && metrics.maxMemory != null
          ? 'of ${bytes(metrics.maxMemory)}'
          : null,
      caption: guest.template
          ? 'No usage'
          : active
          ? metrics.memoryFraction == null
                ? 'Allocated'
                : '${(metrics.memoryFraction! * 100).round()}% allocated'
          : metrics.maxMemory == null
          ? 'Not reported'
          : 'Allocated',
      fraction: active ? metrics.memoryFraction : null,
    );
    final diskValue = guest.template ? '—' : _compactBytes(metrics.maxDisk);
    final disk = _GuestMetric(
      value: diskValue,
      caption: guest.template
          ? 'No usage'
          : metrics.maxDisk == null
          ? 'Not reported'
          : 'Root image',
    );
    final arrow = Icon(
      expanded ? Icons.expand_more : Icons.chevron_right,
      size: rack ? 16 : 17,
      color: design.inkMuted,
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
              hoverColor: design.tileMuted.withValues(alpha: .5),
              child: Padding(
                padding: EdgeInsets.symmetric(
                  horizontal: rack ? 14 : 20,
                  vertical: rack ? 14 : 16,
                ),
                child: wide
                    ? _GuestListColumns(
                        identity: Row(
                          children: [
                            type,
                            SizedBox(width: rack ? 11 : 12),
                            Expanded(child: identity),
                          ],
                        ),
                        state: Align(
                          alignment: Alignment.centerLeft,
                          child: status,
                        ),
                        cpu: cpu,
                        memory: memory,
                        disk: showDisk ? disk : null,
                        trailing: arrow,
                      )
                    : _GuestNarrowRow(
                        type: type,
                        identity: identity,
                        status: status,
                        cpu: active ? _compactPercent(metrics.cpu) : '—',
                        memory: guest.template
                            ? '—'
                            : active
                            ? _compactBytes(metrics.memory)
                            : _compactBytes(metrics.maxMemory),
                        disk: diskValue,
                        arrow: arrow,
                      ),
              ),
            ),
          ),
        ),
        if (expanded)
          Padding(
            padding: EdgeInsets.fromLTRB(
              rack ? 14 : 16,
              0,
              rack ? 14 : 16,
              rack ? 14 : 14,
            ),
            child: Container(
              key: ValueKey('guest-expanded/${guest.key}'),
              padding: EdgeInsets.all(rack ? 14 : 16),
              decoration: BoxDecoration(
                color: design.tileFill(context, design.tileMuted),
                borderRadius: BorderRadius.circular(rack ? 3 : 14),
                border: Border.all(
                  color: design.hairline.withValues(alpha: rack ? 1 : .7),
                ),
              ),
              child: expandedBuilder(guest),
            ),
          ),
      ],
    );
  }
}

class _GuestNarrowRow extends StatelessWidget {
  const _GuestNarrowRow({
    required this.type,
    required this.identity,
    required this.status,
    required this.cpu,
    required this.memory,
    required this.disk,
    required this.arrow,
  });

  final Widget type, identity, status, arrow;
  final String cpu, memory, disk;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final metrics = <Widget>[
      status,
      _GuestInlineMetric(label: t.guestInventory.cpu, value: cpu),
      _GuestInlineMetric(label: t.guestInventory.memory, value: memory),
      if (disk != '—')
        _GuestInlineMetric(label: t.guestInventory.rootDisk, value: disk),
    ];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            type,
            SizedBox(width: design.isRack ? 10 : 12),
            Expanded(child: identity),
            const SizedBox(width: 6),
            arrow,
          ],
        ),
        const SizedBox(height: 9),
        Wrap(
          spacing: 12,
          runSpacing: 6,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: metrics,
        ),
      ],
    );
  }
}

class _GuestInlineMetric extends StatelessWidget {
  const _GuestInlineMetric({required this.label, required this.value});

  final String label, value;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Text(
      '$label $value',
      style: design.unit.copyWith(fontSize: 10.5, color: design.inkMuted),
    );
  }
}

class _GuestIdentity extends StatelessWidget {
  const _GuestIdentity({required this.guest, required this.wide});

  final LiveGuest guest;
  final bool wide;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final tags = guest.tags.take(2).toList();
    final remaining = guest.tags.length - tags.length;
    final pool = wide && guest.pool != null ? ' · pool ${guest.pool}' : '';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Row(
          children: [
            Flexible(
              child: Text(
                guest.name,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: rack
                    ? design.title.copyWith(fontSize: 14)
                    : design.body.copyWith(
                        fontSize: 14.5,
                        fontWeight: FontWeight.w600,
                        letterSpacing: -.1,
                      ),
              ),
            ),
            if (wide && tags.isNotEmpty) ...[
              const SizedBox(width: 7),
              for (final tag in tags) ...[
                _GuestTag(label: tag),
                const SizedBox(width: 4),
              ],
              if (remaining > 0) _GuestTag(label: '+$remaining'),
            ],
          ],
        ),
        const SizedBox(height: 3),
        Text(
          '${guest.kind.shortLabel} ${guest.id} · ${guest.node}$pool',
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: rack
              ? design.mono.copyWith(fontSize: 9.5, color: design.inkMuted)
              : design.body.copyWith(fontSize: 10.5, color: design.inkMuted),
        ),
      ],
    );
  }
}

class _GuestTypeTile extends StatelessWidget {
  const _GuestTypeTile({required this.guest});

  final LiveGuest guest;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    return Container(
      width: rack ? 34 : 38,
      height: rack ? 34 : 38,
      decoration: BoxDecoration(
        color: design.tileFill(context, design.tileMuted),
        borderRadius: BorderRadius.circular(rack ? 3 : 12),
        border: rack ? Border.all(color: design.hairline) : null,
      ),
      child: Icon(
        guest.kind == GuestKind.vm
            ? Icons.desktop_windows_outlined
            : Icons.view_in_ar_outlined,
        size: rack ? 16 : 17,
        color: design.inkMuted,
      ),
    );
  }
}

class _GuestTag extends StatelessWidget {
  const _GuestTag({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    if (design.isRack) {
      return Container(
        padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1),
        decoration: BoxDecoration(
          border: Border.all(color: design.hairline),
          borderRadius: BorderRadius.circular(2),
        ),
        child: Text(
          label,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: design.mono.copyWith(
            fontSize: 8,
            letterSpacing: .4,
            color: design.inkMuted,
          ),
        ),
      );
    }
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
      decoration: BoxDecoration(
        color: design.tileFill(context, design.tileMuted),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        label,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: design.body.copyWith(fontSize: 9.5, color: design.inkMuted),
      ),
    );
  }
}

class _GuestStatusBadge extends StatelessWidget {
  const _GuestStatusBadge({required this.guest, required this.fresh});

  final LiveGuest guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final colors = Theme.of(context).colorScheme;
    final label = guest.template ? 'template' : guest.status.name;
    final Color tone;
    if (!fresh || guest.template) {
      tone = design.inkMuted;
    } else {
      tone = switch (guest.status) {
        GuestStatus.running => colors.connectionOnline,
        GuestStatus.stopped => colors.resourceStopped,
        GuestStatus.unknown => design.warning,
      };
    }
    final text = fresh ? label : 'Last-known $label';
    final icon = Icon(
      fresh ? Icons.circle : Icons.history,
      size: fresh ? 7 : 10,
      color: tone,
    );
    if (design.isRack) {
      return Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          icon,
          const SizedBox(width: 6),
          Flexible(
            child: Text(
              text,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: design.mono.copyWith(
                fontSize: 9.5,
                letterSpacing: .7,
                color: tone,
                fontWeight: FontWeight.w500,
              ),
            ),
          ),
        ],
      );
    }
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
      decoration: BoxDecoration(
        color: tone.withValues(alpha: .10),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          icon,
          const SizedBox(width: 5),
          Flexible(
            child: Text(
              text,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: design.body.copyWith(
                fontSize: 10.5,
                fontWeight: FontWeight.w600,
                color: tone,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _GuestMetric extends StatelessWidget {
  const _GuestMetric({
    required this.value,
    this.unit,
    required this.caption,
    this.fraction,
  });

  final String value;
  final String? unit;
  final String caption;
  final double? fraction;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final valueStyle = rack
        ? design.body.copyWith(
            fontSize: 13,
            fontWeight: FontWeight.w600,
            color: design.ink,
          )
        : design.display.copyWith(
            fontSize: 16,
            fontWeight: FontWeight.w600,
            letterSpacing: -.2,
            color: design.ink,
          );
    final unitStyle = design.unit.copyWith(
      fontSize: rack ? 9.5 : 10.5,
      color: design.inkMuted,
    );
    final captionStyle = rack
        ? design.mono.copyWith(fontSize: 8.5, color: design.inkMuted)
        : design.body.copyWith(fontSize: 9.5, color: design.inkMuted);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Text.rich(
          TextSpan(
            children: [
              TextSpan(text: value, style: valueStyle),
              if (unit != null) TextSpan(text: ' $unit', style: unitStyle),
            ],
          ),
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
        ),
        const SizedBox(height: 2),
        Text(
          caption,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: captionStyle,
        ),
        if (fraction != null) ...[
          const SizedBox(height: 6),
          _GuestUsageTrack(value: fraction!, rounded: !rack),
        ],
      ],
    );
  }
}

class _GuestUsageTrack extends StatelessWidget {
  const _GuestUsageTrack({required this.value, required this.rounded});

  final double value;
  final bool rounded;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Semantics(
      label: 'Reported use',
      value: '${(value * 100).round()} percent',
      child: ExcludeSemantics(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 124),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(rounded ? 99 : 0),
            child: Container(
              height: 3,
              color: design.track,
              child: FractionallySizedBox(
                alignment: Alignment.centerLeft,
                widthFactor: value.clamp(0, 1),
                child: ColoredBox(color: design.signal),
              ),
            ),
          ),
        ),
      ),
    );
  }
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
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final gap = SizedBox(width: design.isRack ? 14 : 16);
    return Row(
      children: [
        Expanded(flex: 5, child: identity),
        gap,
        Expanded(flex: 2, child: state),
        gap,
        Expanded(flex: 2, child: cpu),
        gap,
        Expanded(flex: 3, child: memory),
        if (disk != null) ...[gap, Expanded(flex: 2, child: disk!)],
        gap,
        SizedBox(width: design.isRack ? 22 : 28, child: trailing),
      ],
    );
  }
}

class _GuestRosterFooter extends StatelessWidget {
  const _GuestRosterFooter({required this.visible, required this.total});

  final int visible, total;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final hint = design.isRack
        ? 'SELECT A GUEST TO EXPAND USAGE, CONSOLE AND POWER ACTIONS'
        : 'Select a guest to expand usage, console and power actions';
    final count = design.isRack ? '$visible OF $total' : '$visible of $total';
    return Container(
      padding: EdgeInsets.symmetric(
        horizontal: design.isRack ? 14 : 20,
        vertical: design.isRack ? 9 : 12,
      ),
      decoration: BoxDecoration(
        color: design.tileFill(context, design.tileMuted),
        border: Border(top: BorderSide(color: design.hairline)),
      ),
      child: Row(
        children: [
          Expanded(
            child: Text(
              hint,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: design.isRack
                  ? design.mono.copyWith(fontSize: 8.5, color: design.inkMuted)
                  : design.body.copyWith(
                      fontSize: 10.5,
                      color: design.inkMuted,
                    ),
            ),
          ),
          const SizedBox(width: 10),
          Text(
            count,
            style: design.isRack
                ? design.mono.copyWith(fontSize: 9, color: design.inkMuted)
                : design.body.copyWith(
                    fontSize: 10.5,
                    fontWeight: FontWeight.w600,
                    color: design.inkMuted,
                  ),
          ),
        ],
      ),
    );
  }
}

class _GuestEmptyRoster extends StatelessWidget {
  const _GuestEmptyRoster({required this.title, required this.message});

  final String title, message;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Padding(
      padding: EdgeInsets.symmetric(
        horizontal: design.isRack ? 24 : 28,
        vertical: design.isRack ? 30 : 36,
      ),
      child: Column(
        children: [
          Icon(Icons.search_off, size: 24, color: design.inkMuted),
          const SizedBox(height: 10),
          Text(
            title,
            textAlign: TextAlign.center,
            style: design.title.copyWith(fontSize: design.isRack ? 14 : 16),
          ),
          const SizedBox(height: 4),
          Text(
            message,
            textAlign: TextAlign.center,
            style: design.body.copyWith(
              fontSize: design.isRack ? 12 : 12.5,
              color: design.inkMuted,
            ),
          ),
        ],
      ),
    );
  }
}

String _compactPercent(double? value) => value == null ? '—' : percent(value);

String _compactBytes(int? value) => value == null ? '—' : bytes(value);
