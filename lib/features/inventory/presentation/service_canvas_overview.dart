import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/i18n/strings.g.dart';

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
    return Padding(
      padding: const EdgeInsets.only(bottom: 28),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            live.saved?.name ?? t.home.title,
            key: const Key('service-canvas-heading'),
            style: theme.textTheme.headlineLarge?.copyWith(
              fontWeight: FontWeight.w700,
              letterSpacing: -1,
            ),
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 16,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(
                    live.connected ? Icons.circle : Icons.circle_outlined,
                    size: 9,
                    color: live.connected
                        ? theme.colorScheme.connectionOnline
                        : theme.colorScheme.onSurfaceVariant,
                  ),
                  const SizedBox(width: 7),
                  Flexible(
                    child: Text(live.label, style: theme.textTheme.bodyMedium),
                  ),
                ],
              ),
              if (checked != null)
                Text(
                  t.serviceCanvas.inventoryRead(
                    date: localizations.formatShortDate(checked),
                    time: localizations.formatTimeOfDay(
                      TimeOfDay.fromDateTime(checked),
                    ),
                  ),
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                ),
            ],
          ),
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
  });

  final String label, value, detail;
  final double? fraction;
  final bool showDetail;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Tooltip(
      message: detail,
      child: Semantics(
        label: '$label: $value. $detail',
        button: true,
        child: Material(
          color: Colors.transparent,
          child: InkWell(
            borderRadius: BorderRadius.circular(12),
            onTap: onTap,
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    label,
                    style: theme.textTheme.labelLarge?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                    ),
                  ),
                  const SizedBox(height: 7),
                  Text(
                    value,
                    style: theme.textTheme.headlineSmall?.copyWith(
                      fontWeight: FontWeight.w700,
                      letterSpacing: -.5,
                    ),
                  ),
                  if (showDetail) ...[
                    const SizedBox(height: 6),
                    Text(
                      detail,
                      style: theme.textTheme.bodySmall?.copyWith(
                        color: theme.colorScheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                  if (fraction != null) ...[
                    const SizedBox(height: 12),
                    LinearProgressIndicator(
                      value: fraction!.clamp(0, 1),
                      minHeight: 5,
                      borderRadius: BorderRadius.circular(6),
                      semanticsLabel: label,
                      semanticsValue: '${(fraction! * 100).round()}%',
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
