import 'package:flutter/material.dart';

import 'package:proxmie/core/theme/appearance_surfaces.dart';

/// Visual weight of a bento tile. `surface` is the ordinary tile; `accent`
/// marks a tile that already carries emphasis in the theme's own colors.
enum BentoTone { surface, accent }

/// A tile in Home's bento layout: one surface, one radius, one border.
///
/// The tile owns chrome only. Every control, read and route inside it belongs
/// to the widget it wraps, so restyling Home never changes what the screen can
/// do. Frosted appearance keeps working because the fill goes through
/// [appearanceSurfaceColor].
class BentoTile extends StatelessWidget {
  const BentoTile({
    super.key,
    required this.child,
    this.title,
    this.meta,
    this.action,
    this.span = 1,
    this.tone = BentoTone.surface,
    this.padding = const EdgeInsets.all(16),
  });

  /// Tile body. Required: a tile with no content is a mistake, not a style.
  final Widget child;

  /// Optional heading. Existing Home sections already carry their own, so a
  /// tile that wraps one leaves this null.
  final String? title;

  /// Small trailing text in the heading row (counts, "last read", and so on).
  final String? meta;

  /// Trailing control in the heading row, usually one icon button.
  final Widget? action;

  /// Columns the tile asks for: 2 spans the full grid width.
  final int span;

  final BentoTone tone;

  final EdgeInsetsGeometry padding;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final accent = tone == BentoTone.accent;
    final fill = accent
        ? colors.secondaryContainer
        : colors.surfaceContainerLowest;
    final radius = BorderRadius.circular(14);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: appearanceSurfaceColor(context, fill),
        borderRadius: radius,
        border: accent
            ? null
            : Border.all(
                color: colors.outlineVariant.withValues(alpha: .55),
                width: 1,
              ),
      ),
      child: Padding(
        padding: padding,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (title != null) ...[
              Row(
                crossAxisAlignment: CrossAxisAlignment.center,
                children: [
                  Expanded(
                    child: Text(
                      title!,
                      style: theme.textTheme.titleMedium?.copyWith(
                        fontWeight: FontWeight.w700,
                        letterSpacing: -.2,
                      ),
                    ),
                  ),
                  if (meta != null)
                    Text(
                      meta!,
                      style: theme.textTheme.labelSmall?.copyWith(
                        color: accent
                            ? colors.onSecondaryContainer
                            : colors.onSurfaceVariant,
                        letterSpacing: .4,
                      ),
                    ),
                  if (action != null) ...[const SizedBox(width: 4), action!],
                ],
              ),
              const SizedBox(height: 14),
            ],
            child,
          ],
        ),
      ),
    );
  }
}

/// Declares how many grid columns a child occupies when the child builds its
/// own tile (a section widget, for example). A bare [BentoTile] carries its
/// span directly; without a slot, a wrapped section counts as one column.
class BentoSlot extends StatelessWidget {
  const BentoSlot({super.key, required this.span, required this.child});

  final int span;
  final Widget child;

  @override
  Widget build(BuildContext context) => child;
}

/// Lays [children] out as one or two columns of [BentoTile]s.
///
/// Two columns need real width: below [minTwoColumnWidth] (scaled by the
/// system text size) every tile gets the full row. A tile with `span: 2`
/// always starts its own row, so a wide section is never squeezed beside a
/// narrow one.
class BentoGrid extends StatelessWidget {
  const BentoGrid({
    super.key,
    required this.children,
    this.gap = 12,
    this.minTwoColumnWidth = 680,
  });

  final List<Widget> children;
  final double gap;
  final double minTwoColumnWidth;

  @override
  Widget build(BuildContext context) {
    final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
    return LayoutBuilder(
      builder: (context, box) {
        final twoColumns = box.maxWidth >= minTwoColumnWidth * scale;
        final rows = <Widget>[];
        var pending = <Widget>[];

        void flush() {
          if (pending.isEmpty) return;
          if (pending.length == 1) {
            rows.add(pending.single);
          } else {
            rows.add(
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(child: pending[0]),
                  SizedBox(width: gap),
                  Expanded(child: pending[1]),
                ],
              ),
            );
          }
          pending = <Widget>[];
        }

        for (final child in children) {
          final span = switch (child) {
            BentoTile(:final span) => span,
            BentoSlot(:final span) => span,
            _ => 1,
          };
          if (!twoColumns || span > 1) {
            flush();
            rows.add(child);
            continue;
          }
          pending.add(child);
          if (pending.length == 2) flush();
        }
        flush();

        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            for (var i = 0; i < rows.length; i++) ...[
              if (i > 0) SizedBox(height: gap),
              rows[i],
            ],
          ],
        );
      },
    );
  }
}
