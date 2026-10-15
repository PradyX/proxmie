import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../domain/service_icon.dart';

/// The square that carries a service's artwork, or its first letter when no
/// icon is stored. The background follows the stored variant, so an icon is
/// never drawn on a surface it was not made for.
class ServiceIconBadge extends StatelessWidget {
  const ServiceIconBadge({
    super.key,
    this.bytes,
    this.label = '',
    this.variant = ServiceIconVariant.base,
    this.child,
    this.size = 44,
  });

  final Uint8List? bytes;
  final String label;
  final ServiceIconVariant variant;
  final Widget? child;
  final double size;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final (background, foreground) = switch (variant) {
      // Fixed by the artwork, not by the theme: a "dark" icon is drawn for
      // dark surfaces, so it keeps that surface even in a light theme.
      ServiceIconVariant.dark => (
        const Color(0xFF241B1F),
        const Color(0xFFF6E6E9),
      ),
      ServiceIconVariant.light => (
        const Color(0xFFF8ECEF),
        const Color(0xFF302326),
      ),
      ServiceIconVariant.base => (
        theme.colorScheme.surfaceContainerHighest,
        theme.colorScheme.onSurfaceVariant,
      ),
    };
    final bytes = this.bytes;
    return Container(
      width: size,
      height: size,
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: background,
        borderRadius: const BorderRadius.all(Radius.circular(12)),
        border: Border.all(color: theme.colorScheme.outlineVariant),
      ),
      child: child != null
          ? Center(child: child)
          : bytes == null
          ? Center(
              child: Text(
                initial(label),
                style: theme.textTheme.titleMedium?.copyWith(
                  color: foreground,
                  fontSize: size * .4,
                ),
              ),
            )
          : Padding(
              padding: EdgeInsets.all(size * 0.16),
              child: Image.memory(
                bytes,
                fit: BoxFit.contain,
                cacheWidth: (size * 3).round(),
                gaplessPlayback: true,
                errorBuilder: (context, error, stackTrace) => Center(
                  child: Text(
                    initial(label),
                    style: theme.textTheme.titleMedium?.copyWith(
                      color: foreground,
                      fontSize: size * .4,
                    ),
                  ),
                ),
              ),
            ),
    );
  }

  static String initial(String label) {
    final trimmed = label.trim();
    if (trimmed.isEmpty) return '?';
    return trimmed[0].toUpperCase();
  }
}
