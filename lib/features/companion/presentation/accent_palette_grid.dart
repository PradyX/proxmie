import 'package:flutter/material.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/i18n/strings.g.dart';

import 'accent_theme_tile.dart';

String accentLabel(AccentColor accent) => switch (accent) {
  AccentColor.proxmie => t.appearance.proxmie,
  AccentColor.green => t.appearance.green,
  AccentColor.blue => t.appearance.blue,
  AccentColor.purple => t.appearance.purple,
  AccentColor.teal => t.appearance.teal,
  AccentColor.orange => t.appearance.orange,
  AccentColor.pink => t.appearance.pink,
  AccentColor.amber => t.appearance.amber,
  AccentColor.grey => t.appearance.grey,
  _ => accent.palette!.name,
};

String accentDescription(AccentColor accent) => accent.palette == null
    ? accentLabel(accent)
    : t.appearance.omarchyPalette(name: accentLabel(accent));

/// A two-row color picker with natural row heights, including at large text.
/// The page scrolls vertically independently of this horizontal viewport.
class AccentPaletteGrid extends StatefulWidget {
  const AccentPaletteGrid({
    super.key,
    required this.preferences,
    required this.ready,
    this.onSelected,
  });

  final AppearancePreferences preferences;
  final bool ready;
  final ValueChanged<AccentColor>? onSelected;

  @override
  State<AccentPaletteGrid> createState() => _AccentPaletteGridState();
}

class _AccentPaletteGridState extends State<AccentPaletteGrid> {
  static const _gap = 8.0;
  final _controller = ScrollController();
  bool _revealPending = true;
  double? _tileWidth;

  @override
  void didUpdateWidget(covariant AccentPaletteGrid oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!oldWidget.ready && widget.ready) _revealPending = true;
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  void _revealSavedSelection(double width) {
    if (!widget.ready || !_revealPending) return;
    _revealPending = false;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !_controller.hasClients) return;
      final column = AccentColor.values.indexOf(widget.preferences.accent) ~/ 2;
      _controller.jumpTo(
        (column * (width + _gap)).clamp(
          0.0,
          _controller.position.maxScrollExtent,
        ),
      );
    });
  }

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      // One complete tile fits narrow phones. Natural row heights measure the
      // full labels, rather than assuming text remains at its default scale.
      final width = constraints.maxWidth.clamp(144.0, 160.0);
      if (_tileWidth != width) {
        _tileWidth = width;
        _revealPending = true;
      }
      _revealSavedSelection(width);
      return FocusTraversalGroup(
        policy: OrderedTraversalPolicy(),
        child: Scrollbar(
          controller: _controller,
          thumbVisibility: true,
          trackVisibility: true,
          scrollbarOrientation: ScrollbarOrientation.bottom,
          child: SingleChildScrollView(
            key: const ValueKey('accent-palette-scroll'),
            controller: _controller,
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.only(bottom: 18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                for (var row = 0; row < 2; row++) ...[
                  if (row > 0) const SizedBox(height: _gap),
                  IntrinsicHeight(
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        for (
                          var index = row;
                          index < AccentColor.values.length;
                          index += 2
                        ) ...[
                          if (index > row) const SizedBox(width: _gap),
                          SizedBox(
                            width: width,
                            child: FocusTraversalOrder(
                              order: NumericFocusOrder(index.toDouble()),
                              child: AccentThemeTile(
                                key: ValueKey(
                                  'accent-${AccentColor.values[index].name}',
                                ),
                                accent: AccentColor.values[index],
                                label: accentLabel(AccentColor.values[index]),
                                groupLabel:
                                    AccentColor.values[index].palette == null
                                    ? null
                                    : t.appearance.omarchy,
                                contrast: widget.preferences.contrast,
                                selected:
                                    widget.preferences.accent ==
                                    AccentColor.values[index],
                                onSelected: widget.onSelected == null
                                    ? null
                                    : () => widget.onSelected!(
                                        AccentColor.values[index],
                                      ),
                              ),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      );
    },
  );
}
