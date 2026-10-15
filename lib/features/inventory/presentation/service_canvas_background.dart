import 'dart:math' as math;

import 'package:flutter/material.dart';

/// The selected canvas's layered waves, anchored to the available top right.
class ServiceCanvasBackground extends StatelessWidget {
  const ServiceCanvasBackground({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) => CustomPaint(
    painter: _CanvasWaves(Theme.of(context).colorScheme),
    child: child,
  );
}

class _CanvasWaves extends CustomPainter {
  const _CanvasWaves(this.colors);
  final ColorScheme colors;

  @override
  void paint(Canvas canvas, Size size) {
    final bounds = Offset.zero & size;
    canvas.drawRect(bounds, Paint()..color = colors.surface);
    final width = math.min(size.width, 1200.0);
    final height = math.min(size.height, 360.0);
    final waves = Rect.fromLTWH(size.width - width, 0, width, height);
    canvas.drawRect(
      bounds,
      Paint()
        ..shader = LinearGradient(
          begin: Alignment.topRight,
          end: Alignment.bottomLeft,
          colors: [
            colors.primaryContainer.withValues(alpha: .28),
            colors.surface.withValues(alpha: 0),
          ],
        ).createShader(waves),
    );
    canvas.save();
    canvas.clipRect(bounds);
    canvas.translate(waves.left, 0);
    canvas.scale(width / 1000, height / 360);
    final paint = Paint()
      ..shader = LinearGradient(
        begin: Alignment.topRight,
        end: Alignment.bottomRight,
        stops: const [0, .45, 1],
        colors: [
          colors.primary.withValues(alpha: .12),
          colors.primary.withValues(alpha: .06),
          colors.primary.withValues(alpha: 0),
        ],
      ).createShader(const Rect.fromLTWH(0, 0, 1000, 360));
    canvas.drawPath(
      Path()
        ..moveTo(80, 360)
        ..cubicTo(290, 330, 320, 90, 570, 92)
        ..cubicTo(730, 98, 750, 50, 820, 0)
        ..lineTo(1000, 0)
        ..lineTo(1000, 360)
        ..close(),
      paint,
    );
    canvas.drawPath(
      Path()
        ..moveTo(300, 360)
        ..cubicTo(470, 305, 420, 168, 660, 162)
        ..cubicTo(820, 160, 790, 82, 935, 0)
        ..lineTo(1000, 0)
        ..lineTo(1000, 360)
        ..close(),
      paint,
    );
    canvas.drawPath(
      Path()
        ..moveTo(500, 360)
        ..cubicTo(690, 315, 610, 235, 805, 206)
        ..cubicTo(900, 190, 940, 115, 1000, 94)
        ..lineTo(1000, 360)
        ..close(),
      paint,
    );
    canvas.restore();
  }

  @override
  bool shouldRepaint(_CanvasWaves oldDelegate) => colors != oldDelegate.colors;
}
