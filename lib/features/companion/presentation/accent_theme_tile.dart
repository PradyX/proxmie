import 'package:flutter/material.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/theme.dart';

/// A compact named strip from the accent's actual light and dark schemes.
class AccentThemeTile extends StatelessWidget {
  const AccentThemeTile({
    super.key,
    required this.accent,
    required this.label,
    required this.selected,
    required this.contrast,
    this.groupLabel,
    this.onSelected,
  });

  final AccentColor accent;
  final String label;
  final String? groupLabel;
  final bool selected;
  final double contrast;
  final VoidCallback? onSelected;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final palette = MaterialTheme(
      const TextTheme(),
      accent: accent,
      contrast: contrast,
    );
    final contrastLevel = MediaQuery.highContrastOf(context) ? 1.0 : 0.0;
    final light = palette.scheme(
      Brightness.light,
      contrastLevel: contrastLevel,
    );
    final dark = palette.scheme(Brightness.dark, contrastLevel: contrastLevel);
    // Fidelity palettes can place a source color in either container role.
    // Order the real scheme samples by lightness to keep a tonal progression.
    final tones = [
      light.primaryContainer,
      dark.primary,
      light.primary,
      dark.primaryContainer,
      dark.surfaceContainerHighest,
    ]..sort((a, b) => b.computeLuminance().compareTo(a.computeLuminance()));
    final radius = BorderRadius.circular(12);
    return Semantics(
      label: groupLabel == null ? label : '$groupLabel · $label',
      button: true,
      selected: selected,
      enabled: onSelected != null,
      onTap: onSelected,
      child: ExcludeSemantics(
        child: Material(
          color: selected
              ? colors.primary.withValues(alpha: 0.06)
              : Colors.transparent,
          shape: RoundedRectangleBorder(
            borderRadius: radius,
            side: BorderSide(
              color: selected ? colors.primary : colors.outlineVariant,
              width: selected ? 2 : 1,
            ),
          ),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: onSelected,
            onFocusChange: (focused) {
              if (focused) {
                Scrollable.ensureVisible(
                  context,
                  duration: const Duration(milliseconds: 180),
                  alignmentPolicy:
                      ScrollPositionAlignmentPolicy.keepVisibleAtEnd,
                );
              }
            },
            borderRadius: radius,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SizedBox(
                  height: 18,
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (final tone in tones)
                        Expanded(child: ColoredBox(color: tone)),
                    ],
                  ),
                ),
                ConstrainedBox(
                  constraints: const BoxConstraints(minHeight: 48),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 10,
                    ),
                    child: Row(
                      children: [
                        Expanded(
                          child: Text(label, style: theme.textTheme.bodySmall),
                        ),
                        const SizedBox(width: 6),
                        SizedBox.square(
                          dimension: 18,
                          child: selected
                              ? Icon(
                                  Icons.check_circle_rounded,
                                  color: colors.primary,
                                  size: 18,
                                )
                              : null,
                        ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
