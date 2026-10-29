import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/core/theme/theme_provider.dart';
import 'accent_palette_grid.dart';
import 'package:proxmie/i18n/strings.g.dart';

class AppearanceSettingsSection extends ConsumerWidget {
  const AppearanceSettingsSection({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final mode = ref.watch(themeModeNotifierProvider);
    final appearance = ref.watch(appearanceProvider);
    final preferences = appearance.preferences;
    final editable =
        appearance.isReady && !appearance.isReadOnly && !appearance.isSaving;
    final notifier = ref.read(appearanceProvider.notifier);
    return CompanionPanel(
      title: t.appearance.title,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _AppearanceGroup(
            title: t.appearance.themeMode,
            child: Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (final (value, label, icon) in [
                  (
                    ThemeMode.system,
                    t.appearance.system,
                    Icons.brightness_auto,
                  ),
                  (ThemeMode.light, t.appearance.light, Icons.light_mode),
                  (ThemeMode.dark, t.appearance.dark, Icons.dark_mode),
                ])
                  ChoiceChip(
                    label: Text(label),
                    avatar: Icon(icon, size: 18),
                    selected: mode == value,
                    onSelected: appearance.isSaving
                        ? null
                        : (selected) async {
                            if (!selected) return;
                            try {
                              await ref
                                  .read(themeModeNotifierProvider.notifier)
                                  .setThemeMode(value);
                            } catch (_) {
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  SnackBar(
                                    content: Text(t.appearance.modeSaveError),
                                  ),
                                );
                              }
                            }
                          },
                  ),
              ],
            ),
          ),
          const Divider(height: 32),
          _AppearanceGroup(
            title: t.appearance.surfaceStyle,
            child: Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (final (value, label, icon) in [
                  (
                    SurfaceStyle.solid,
                    t.appearance.solid,
                    Icons.rectangle_outlined,
                  ),
                  (
                    SurfaceStyle.frosted,
                    t.appearance.frosted,
                    Icons.blur_on_rounded,
                  ),
                ])
                  ChoiceChip(
                    label: Text(label),
                    avatar: Icon(icon, size: 18),
                    selected: preferences.surfaceStyle == value,
                    onSelected: !editable
                        ? null
                        : (selected) {
                            if (selected) {
                              notifier.setSurfaceStyle(value);
                            }
                          },
                  ),
              ],
            ),
          ),
          const SizedBox(height: 8),
          Text(
            t.appearance.surfaceStyleHint,
            style: Theme.of(context).textTheme.bodySmall,
          ),
          const Divider(height: 32),
          _AppearanceGroup(
            title: t.appearance.homeLayout,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (final (value, label, icon) in [
                      (
                        HomeStyle.bento,
                        t.appearance.bento,
                        Icons.grid_view_rounded,
                      ),
                      (HomeStyle.rack, t.appearance.rack, Icons.dns_outlined),
                    ])
                      ChoiceChip(
                        key: ValueKey('home-style-${value.name}'),
                        label: Text(label),
                        avatar: Icon(icon, size: 18),
                        selected: preferences.homeStyle == value,
                        onSelected: !editable
                            ? null
                            : (selected) {
                                if (selected) {
                                  notifier.setHomeStyle(value);
                                }
                              },
                      ),
                  ],
                ),
                const SizedBox(height: 8),
                Text(
                  t.appearance.homeLayoutHint,
                  style: Theme.of(context).textTheme.bodySmall,
                ),
              ],
            ),
          ),
          const Divider(height: 32),
          _AppearanceGroup(
            title: t.appearance.accentColor,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(
                  t.appearance.selectedAccent(
                    name: accentDescription(preferences.accent),
                  ),
                  key: const ValueKey('selected-accent-name'),
                  style: Theme.of(context).textTheme.bodySmall,
                ),
                const SizedBox(height: 12),
                AccentPaletteGrid(
                  preferences: preferences,
                  ready: appearance.isReady,
                  onSelected: !editable ? null : notifier.setAccent,
                ),
              ],
            ),
          ),
          const Divider(height: 32),
          _AppearanceGroup(
            title: t.appearance.interface,
            child: Column(
              children: [
                _AppearanceSlider(
                  key: const ValueKey('appearance-contrast'),
                  title: t.appearance.contrast,
                  description: t.appearance.contrastHint,
                  value: preferences.contrast,
                  min: AppearancePreferences.minContrast,
                  max: AppearancePreferences.maxContrast,
                  divisions: 20,
                  onSaved: editable ? notifier.setContrast : null,
                ),
                const Divider(height: 24),
                _AppearanceSlider(
                  key: const ValueKey('appearance-glass-opacity'),
                  title: t.appearance.glassOpacity,
                  description: preferences.surfaceStyle == SurfaceStyle.frosted
                      ? t.appearance.glassOpacityHint
                      : t.appearance.glassOpacitySolidHint,
                  value: preferences.glassOpacity,
                  min: AppearancePreferences.minGlassOpacity,
                  max: AppearancePreferences.maxGlassOpacity,
                  divisions: 50,
                  onSaved:
                      editable &&
                          preferences.surfaceStyle == SurfaceStyle.frosted
                      ? notifier.setGlassOpacity
                      : null,
                ),
              ],
            ),
          ),
          if (appearance.error != null)
            Padding(
              padding: const EdgeInsets.only(top: 16),
              child: Text(switch (appearance.error!) {
                AppearanceError.load => t.appearance.loadError,
                AppearanceError.save => t.appearance.saveError,
                AppearanceError.newerVersion => t.appearance.newerVersion,
              }, style: TextStyle(color: Theme.of(context).colorScheme.error)),
            ),
          if (appearance.error == AppearanceError.load)
            TextButton.icon(
              onPressed: notifier.retryLoad,
              icon: const Icon(Icons.refresh),
              label: Text(t.appearance.retry),
            ),
        ],
      ),
    );
  }
}

class _AppearanceGroup extends StatelessWidget {
  const _AppearanceGroup({required this.title, required this.child});
  final String title;
  final Widget child;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      Text(title, style: Theme.of(context).textTheme.titleSmall),
      const SizedBox(height: 12),
      child,
    ],
  );
}

/// Drag locally; commit once on release rather than writing a file per tick.
class _AppearanceSlider extends StatefulWidget {
  const _AppearanceSlider({
    super.key,
    required this.title,
    required this.description,
    required this.value,
    required this.min,
    required this.max,
    required this.divisions,
    this.onSaved,
  });

  final String title;
  final String description;
  final double value;
  final double min;
  final double max;
  final int divisions;
  final Future<bool> Function(double)? onSaved;

  @override
  State<_AppearanceSlider> createState() => _AppearanceSliderState();
}

class _AppearanceSliderState extends State<_AppearanceSlider> {
  double? _dragValue;
  bool _saving = false;

  @override
  void didUpdateWidget(covariant _AppearanceSlider oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.onSaved == null) _dragValue = null;
  }

  Future<void> _save(double value) async {
    final save = widget.onSaved;
    if (save == null) return;
    setState(() => _saving = true);
    try {
      await save(value);
    } finally {
      if (mounted) {
        setState(() {
          _dragValue = null;
          _saving = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final value = _dragValue ?? widget.value;
    final enabled = widget.onSaved != null && !_saving;
    final description = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(widget.title, style: theme.textTheme.titleSmall),
        const SizedBox(height: 4),
        Text(widget.description, style: theme.textTheme.bodySmall),
      ],
    );
    final controls = Row(
      children: [
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
          decoration: BoxDecoration(
            color: theme.colorScheme.surfaceContainerHighest,
            borderRadius: BorderRadius.circular(10),
          ),
          child: Text(
            '${(value * 100).round()}%',
            style: theme.textTheme.bodyMedium,
          ),
        ),
        Expanded(
          child: Semantics(
            label: widget.title,
            child: SliderTheme(
              data: SliderTheme.of(
                context,
              ).copyWith(tickMarkShape: SliderTickMarkShape.noTickMark),
              child: Slider(
                value: value,
                min: widget.min,
                max: widget.max,
                divisions: widget.divisions,
                label: '${(value * 100).round()}%',
                semanticFormatterCallback: (value) =>
                    '${(value * 100).round()}%',
                onChanged: enabled
                    ? (value) => setState(() => _dragValue = value)
                    : null,
                onChangeEnd: enabled ? _save : null,
              ),
            ),
          ),
        ),
      ],
    );
    return LayoutBuilder(
      builder: (context, constraints) {
        final textScale = MediaQuery.textScalerOf(context).scale(14) / 14;
        if (constraints.maxWidth >= 640 && textScale <= 1.3) {
          return Row(
            children: [
              Expanded(child: description),
              const SizedBox(width: 24),
              SizedBox(width: 300, child: controls),
            ],
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [description, const SizedBox(height: 8), controls],
        );
      },
    );
  }
}
