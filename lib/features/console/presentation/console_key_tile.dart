import 'package:flutter/material.dart';

/// One compact, Termux-like console key: a flat tile rather than a themed
/// outline button, so a full row of navigation keys fits above a phone
/// keyboard. The terminal's row and a VM's row use the same tile, so both
/// consoles look and feel like one thing.
class ConsoleKeyTile extends StatelessWidget {
  const ConsoleKeyTile({
    super.key,
    required this.label,
    required this.dark,
    required this.armed,
    required this.onPressed,
  });

  final String label;
  final bool dark;
  final bool armed;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final enabled = onPressed != null;
    final background = armed
        ? colors.primary
        : dark
        ? const Color(0xFF2A262B)
        : colors.surfaceContainerHighest;
    final foreground = armed
        ? colors.onPrimary
        : dark
        ? Colors.white70
        : colors.onSurfaceVariant;
    return Material(
      color: enabled ? background : background.withValues(alpha: 0.4),
      borderRadius: BorderRadius.circular(8),
      child: InkWell(
        borderRadius: BorderRadius.circular(8),
        onTap: onPressed,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 9),
          child: Text(
            label,
            style: TextStyle(
              color: enabled ? foreground : foreground.withValues(alpha: 0.5),
              fontSize: 13,
              fontWeight: FontWeight.w600,
            ),
          ),
        ),
      ),
    );
  }
}
