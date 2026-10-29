import 'package:flutter/material.dart';

import 'package:proxmie/core/theme/appearance_surfaces.dart';

/// Chrome for Home's rack style: one thin-framed band, a letter-spaced label
/// and no rounding to speak of. Like [BentoTile] it owns geometry and surface
/// only; content, actions and destinations belong to the widget it wraps.
///
/// Every colour is a theme role, so the accent palette and both brightnesses
/// keep working, and frosted appearance still applies to the fill.
class RackBand extends StatelessWidget {
  const RackBand({
    super.key,
    required this.child,
    this.title,
    this.meta,
    this.action,
  });

  final Widget child;
  final String? title;
  final String? meta;
  final Widget? action;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: appearanceSurfaceColor(context, colors.surfaceContainerLow),
        borderRadius: BorderRadius.circular(4),
        border: Border.all(
          color: colors.outlineVariant.withValues(alpha: .75),
          width: 1,
        ),
      ),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 11, 14, 13),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (title != null) ...[
              Row(
                children: [
                  Expanded(
                    child: Text(
                      title!.toUpperCase(),
                      style: theme.textTheme.labelSmall?.copyWith(
                        color: colors.onSurfaceVariant,
                        fontWeight: FontWeight.w600,
                        letterSpacing: 1.5,
                      ),
                    ),
                  ),
                  if (meta != null)
                    Text(
                      meta!,
                      style: theme.textTheme.labelSmall?.copyWith(
                        color: colors.onSurfaceVariant,
                        letterSpacing: .6,
                        fontFeatures: const [FontFeature.tabularFigures()],
                      ),
                    ),
                  if (action != null) ...[const SizedBox(width: 4), action!],
                ],
              ),
              const SizedBox(height: 10),
            ],
            child,
          ],
        ),
      ),
    );
  }
}

/// A 6px status lamp with a soft halo. Callers choose the colour from the
/// scheme's semantic extensions and always pair it with a text status, so the
/// lamp is never the only signal.
class RackLed extends StatelessWidget {
  const RackLed({super.key, required this.color});

  final Color color;

  @override
  Widget build(BuildContext context) => Container(
    width: 6,
    height: 6,
    decoration: BoxDecoration(
      color: color,
      shape: BoxShape.circle,
      boxShadow: [
        BoxShadow(color: color.withValues(alpha: .22), spreadRadius: 3),
      ],
    ),
  );
}

/// One unit in a rack band: optional lamp, a name, monospace-style metadata
/// and a trailing control or status.
class RackRow extends StatelessWidget {
  const RackRow({
    super.key,
    required this.title,
    this.meta,
    this.leading,
    this.trailing,
    this.onTap,
  });

  final String title;
  final String? meta;
  final Widget? leading;
  final Widget? trailing;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final row = ConstrainedBox(
      constraints: const BoxConstraints(minHeight: 34),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Row(
          children: [
            if (leading != null) ...[leading!, const SizedBox(width: 9)],
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Text(
                    title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: theme.textTheme.bodyMedium?.copyWith(
                      color: colors.onSurface,
                    ),
                  ),
                  if (meta != null)
                    Text(
                      meta!,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: theme.textTheme.labelSmall?.copyWith(
                        color: colors.onSurfaceVariant,
                        letterSpacing: .4,
                        fontFeatures: const [FontFeature.tabularFigures()],
                      ),
                    ),
                ],
              ),
            ),
            if (trailing != null) ...[const SizedBox(width: 8), trailing!],
          ],
        ),
      ),
    );
    final decoration = BoxDecoration(
      border: Border(
        bottom: BorderSide(color: colors.outlineVariant.withValues(alpha: .45)),
      ),
    );
    return onTap == null
        ? DecoratedBox(decoration: decoration, child: row)
        : InkWell(
            borderRadius: BorderRadius.circular(2),
            onTap: onTap,
            child: DecoratedBox(decoration: decoration, child: row),
          );
  }
}
