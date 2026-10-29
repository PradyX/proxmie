import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/shared/widgets/home_style_scope.dart';

import '../application/live_inventory_controller.dart';

class ServiceCanvasHeading extends ConsumerWidget {
  const ServiceCanvasHeading({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = ref.watch(liveConnectionProvider);
    final inventory = ref.watch(liveInventoryProvider);
    final theme = Theme.of(context);
    final checked = inventory.snapshot?.checkedAt.toLocal();
    final localizations = MaterialLocalizations.of(context);
    final rack = HomeStyleScope.of(context) == HomeStyle.rack;
    final read = checked == null
        ? null
        : t.serviceCanvas.inventoryRead(
            date: localizations.formatShortDate(checked),
            time: localizations.formatTimeOfDay(
              TimeOfDay.fromDateTime(checked),
            ),
          );
    return Padding(
      padding: const EdgeInsets.only(bottom: 28),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            live.saved?.name ?? t.home.title,
            key: const Key('service-canvas-heading'),
            style:
                (rack
                        ? theme.textTheme.headlineMedium
                        : theme.textTheme.headlineLarge)
                    ?.copyWith(
                      fontWeight: FontWeight.w700,
                      letterSpacing: rack ? -.6 : -1,
                    ),
          ),
          if (read != null) ...[
            const SizedBox(height: 10),
            Text(
              rack ? read.toUpperCase() : read,
              style: rack
                  ? theme.textTheme.labelSmall?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                      letterSpacing: 1.1,
                    )
                  : theme.textTheme.bodySmall?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                    ),
            ),
          ],
        ],
      ),
    );
  }
}

/// A single resource band. Values grow vertically with accessibility text.
class ServiceCanvasResourceStrip extends StatelessWidget {
  const ServiceCanvasResourceStrip({super.key, required this.children});
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
      final columns = box.maxWidth >= 760 * scale
          ? 4
          : box.maxWidth >= 260 * scale
          ? 2
          : 1;
      const gap = 20.0;
      return Wrap(
        spacing: gap,
        runSpacing: 22,
        children: [
          for (final child in children)
            SizedBox(
              width: (box.maxWidth - gap * (columns - 1)) / columns,
              child: child,
            ),
        ],
      );
    },
  );
}

class ServiceCanvasMetric extends StatelessWidget {
  const ServiceCanvasMetric({
    super.key,
    required this.label,
    required this.value,
    required this.detail,
    required this.onTap,
    this.fraction,
    this.showDetail = true,
    this.suffix,
    this.utilization = true,
  });

  final String label, value, detail;
  final double? fraction;
  final bool showDetail;

  /// Small unit printed after the number, e.g. `%`, `online`, `of 32 GiB`.
  final String? suffix;

  /// Whether a high fraction is a problem. Counts like online nodes are not
  /// utilization, so their full meter stays in the accent colour.
  final bool utilization;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final hot = utilization && (fraction ?? 0) >= .85;
    return Tooltip(
      message: detail,
      child: Semantics(
        label: '$label: $value. $detail',
        button: true,
        child: Material(
          color: Colors.transparent,
          child: InkWell(
            borderRadius: BorderRadius.circular(rack ? 3 : 12),
            onTap: onTap,
            child: Padding(
              padding: EdgeInsets.symmetric(vertical: rack ? 4 : 8),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(label.toUpperCase(), style: design.label),
                  const SizedBox(height: 7),
                  FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerLeft,
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      crossAxisAlignment: CrossAxisAlignment.baseline,
                      textBaseline: TextBaseline.alphabetic,
                      children: [
                        Text(value, style: design.numeral),
                        if (suffix != null) ...[
                          const SizedBox(width: 5),
                          Text(suffix!, style: design.unit),
                        ],
                      ],
                    ),
                  ),
                  if (showDetail) ...[
                    const SizedBox(height: 6),
                    Text(
                      detail,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: design.mono.copyWith(
                        fontSize: 10,
                        color: design.inkMuted,
                      ),
                    ),
                  ],
                  if (fraction != null) ...[
                    const SizedBox(height: 10),
                    ClipRRect(
                      borderRadius: BorderRadius.circular(rack ? 1 : 99),
                      child: SizedBox(
                        height: rack ? 3 : 6,
                        child: Stack(
                          fit: StackFit.expand,
                          children: [
                            ColoredBox(color: design.track),
                            FractionallySizedBox(
                              alignment: Alignment.centerLeft,
                              widthFactor: fraction!.clamp(0.0, 1.0),
                              child: ColoredBox(
                                color: hot ? design.negative : design.signal,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
