import 'package:flutter/material.dart';
import 'package:proxmie/core/theme/appearance_surfaces.dart';

class StatusTag extends StatelessWidget {
  const StatusTag({
    super.key,
    required this.label,
    this.icon = Icons.circle_outlined,
    this.iconColor,
    this.warning = false,
  });
  final String label;
  final IconData icon;
  final Color? iconColor;
  final bool warning;
  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: warning ? colors.errorContainer : colors.secondaryContainer,
        borderRadius: BorderRadius.circular(100),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(
            icon,
            size: 14,
            color:
                iconColor ??
                (warning
                    ? colors.onErrorContainer
                    : colors.onSecondaryContainer),
          ),
          const SizedBox(width: 6),
          Flexible(
            child: Text(
              label,
              style: Theme.of(context).textTheme.labelMedium?.copyWith(
                color: warning
                    ? colors.onErrorContainer
                    : colors.onSecondaryContainer,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class PageHeading extends StatelessWidget {
  const PageHeading({
    super.key,
    required this.title,
    required this.subtitle,
    this.action,
  });
  final String title;
  final String subtitle;
  final Widget? action;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 28),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(title, style: Theme.of(context).textTheme.headlineMedium),
        const SizedBox(height: 8),
        Text(
          subtitle,
          style: Theme.of(context).textTheme.bodyLarge?.copyWith(
            color: Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
        if (action != null) ...[const SizedBox(height: 16), action!],
      ],
    ),
  );
}

/// Lets a page that already draws its own section chrome keep a panel's
/// content without a second card and title inside it. Detail pages use one
/// visual system for every section, so a panel that hard-codes a
/// [CompanionPanel] can still be composed into a rack band or bento tile.
class BareCompanionPanels extends InheritedWidget {
  const BareCompanionPanels({super.key, required super.child});

  static bool of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<BareCompanionPanels>() != null;

  @override
  bool updateShouldNotify(BareCompanionPanels oldWidget) => false;
}

class CompanionPanel extends StatelessWidget {
  const CompanionPanel({
    super.key,
    this.title,
    required this.child,
    this.color,
    this.action,
  });
  final String? title;
  final Widget child;
  final Color? color;

  /// A trailing control on the title's line, e.g. a panel's edit button. It
  /// needs a title to sit beside; without one it is not rendered.
  final Widget? action;

  @override
  Widget build(BuildContext context) => BareCompanionPanels.of(context)
      ? child
      : FrostedPanel(
          borderRadius: BorderRadius.circular(24),
          child: Card(
            color: color == null
                ? null
                : appearanceSurfaceColor(context, color!),
            margin: EdgeInsets.zero,
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (title != null) ...[
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            title!,
                            style: Theme.of(context).textTheme.titleLarge,
                          ),
                        ),
                        if (action != null) action!,
                      ],
                    ),
                    const SizedBox(height: 18),
                  ],
                  child,
                ],
              ),
            ),
          ),
        );
}

class TileGrid extends StatelessWidget {
  const TileGrid({
    super.key,
    required this.children,
    this.maxColumns = 4,
    this.minTileWidth,
    this.columnGap = 16,
  }) : assert(maxColumns > 0),
       assert(minTileWidth == null || minTileWidth > 0),
       assert(columnGap >= 0);
  final List<Widget> children;
  final int maxColumns;
  final double? minTileWidth;

  /// Space to the right of every tile but the last in a row, so a denser grid
  /// (service tiles) can sit closer together without touching the row gap.
  final double columnGap;
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final scaled = MediaQuery.textScalerOf(context).scale(16) / 16;
      final defaultColumns = box.maxWidth >= 1000 * scaled
          ? 4
          : box.maxWidth >= 560 * scaled
          ? 2
          : 1;
      final columns =
          (minTileWidth == null
                  ? defaultColumns
                  : ((box.maxWidth + columnGap) /
                            (minTileWidth! * scaled + columnGap))
                        .floor())
              .clamp(1, maxColumns);
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (var start = 0; start < children.length; start += columns) ...[
            if (start > 0) const SizedBox(height: 16),
            if (columns == 1)
              children[start]
            else
              // Measure the tallest card at its available width, then stretch
              // its row mates to match. Single-column cards keep natural height.
              IntrinsicHeight(
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (var column = 0; column < columns; column++) ...[
                      if (column > 0) SizedBox(width: columnGap),
                      Expanded(
                        child: start + column < children.length
                            ? children[start + column]
                            : const SizedBox.shrink(),
                      ),
                    ],
                  ],
                ),
              ),
          ],
        ],
      );
    },
  );
}

class MetricTile extends StatelessWidget {
  const MetricTile({
    super.key,
    required this.label,
    required this.value,
    required this.detail,
    required this.icon,
    this.fraction,
  });
  final String label;
  final String value;
  final String detail;
  final IconData icon;
  final double? fraction;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Icon(icon, color: Theme.of(context).colorScheme.primary, size: 22),
        const SizedBox(height: 14),
        Text(label, style: Theme.of(context).textTheme.labelLarge),
        const SizedBox(height: 6),
        Text(value, style: Theme.of(context).textTheme.headlineSmall),
        const SizedBox(height: 8),
        Text(
          detail,
          style: TextStyle(
            color: Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
        if (fraction != null) ...[
          const SizedBox(height: 16),
          Semantics(
            label: '$label usage',
            value: '${(fraction! * 100).round()} percent',
            child: ExcludeSemantics(
              child: LinearProgressIndicator(
                value: fraction!.clamp(0, 1),
                minHeight: 6,
                borderRadius: BorderRadius.circular(8),
              ),
            ),
          ),
        ],
      ],
    ),
  );
}

class MessagePanel extends StatelessWidget {
  const MessagePanel({
    super.key,
    required this.title,
    required this.message,
    this.icon = Icons.info_outline,
    this.action,
    this.busy = false,
  });
  final String title;
  final String message;
  final IconData icon;
  final Widget? action;
  final bool busy;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (busy)
          const SizedBox(
            width: 28,
            height: 28,
            child: CircularProgressIndicator(strokeWidth: 3),
          )
        else
          Icon(icon, size: 32, color: Theme.of(context).colorScheme.primary),
        const SizedBox(height: 18),
        Text(title, style: Theme.of(context).textTheme.titleLarge),
        const SizedBox(height: 8),
        Text(message),
        if (action != null) ...[const SizedBox(height: 20), action!],
      ],
    ),
  );
}

/// A field and the one action that goes with it. Side by side when the screen
/// can hold both; stacked when it cannot, because a button squeezed beside a
/// field at a large text scale clips its own label.
class FieldWithAction extends StatelessWidget {
  const FieldWithAction({
    super.key,
    required this.field,
    required this.action,
    this.breakpoint = 480,
  });
  final Widget field, action;
  final double breakpoint;
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) => constraints.maxWidth < breakpoint
        ? Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [field, const SizedBox(height: 10), action],
          )
        : Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(child: field),
              const SizedBox(width: 12),
              action,
            ],
          ),
  );
}

class DetailLine extends StatelessWidget {
  const DetailLine(
    this.label,
    this.value, {
    super.key,
    this.align = TextAlign.start,
  });
  final String label;
  final String value;

  /// Follows the column a detail sits in; a right-hand column reads against
  /// the card's right edge instead of trailing off in the middle.
  final TextAlign align;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 10),
    child: Column(
      crossAxisAlignment: align == TextAlign.end
          ? CrossAxisAlignment.end
          : CrossAxisAlignment.start,
      children: [
        Text(
          label,
          textAlign: align,
          style: Theme.of(context).textTheme.labelLarge?.copyWith(
            color: Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(height: 4),
        SelectableText(
          value,
          textAlign: align,
          semanticsLabel: value,
          style: Theme.of(context).textTheme.bodyLarge,
        ),
      ],
    ),
  );
}
