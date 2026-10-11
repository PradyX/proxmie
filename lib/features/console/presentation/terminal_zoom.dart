import 'package:flutter/material.dart';
import 'package:xterm2/xterm.dart';

import 'selectable_terminal.dart';

/// Pinch zoom for a text console.
///
/// The VM display is pixels, so its zoom is a lens over a picture. A terminal
/// is text, and magnifying a picture of text only blurs it, so this zoom is a
/// real font size: the terminal re-renders at the new size and reports the new
/// columns and rows to the guest, exactly as a resized window would.
///
/// The fingers are read from raw pointer events rather than a scale
/// recogniser. The terminal's own [Scrollable] claims the first finger for
/// scrolling, and a recogniser that has lost that arena can never measure the
/// second one, so competing for the gesture would simply never zoom.
class ZoomableTerminal extends StatefulWidget {
  const ZoomableTerminal({super.key, required this.terminal, this.focusNode});

  final Terminal terminal;
  final FocusNode? focusNode;

  /// The font scales a pinch can reach, in steps that keep the row chip
  /// readable and hold the guest's reflow to one change per step.
  static const minimumZoom = 0.6, maximumZoom = 2.6, step = 0.1;

  @override
  State<ZoomableTerminal> createState() => _ZoomableTerminalState();
}

class _ZoomableTerminalState extends State<ZoomableTerminal> {
  /// The fingers currently on the terminal, in the order they arrived.
  final _fingers = <int, Offset>{};
  double _zoom = 1;

  /// The two-finger pinch being measured: how many fingers it started with,
  /// the distance between them and the zoom at that moment.
  ({int fingers, double distance, double zoom})? _pinch;

  @override
  Widget build(BuildContext context) => Listener(
    behavior: HitTestBehavior.opaque,
    onPointerDown: _touch,
    onPointerMove: _touch,
    onPointerUp: _release,
    onPointerCancel: _release,
    child: Stack(
      fit: StackFit.expand,
      children: [
        SelectableTerminal(
          terminal: widget.terminal,
          autofocus: true,
          padding: EdgeInsets.zero,
          focusNode: widget.focusNode,
          textScaler: TextScaler.linear(_zoom),
        ),
        // Zooming is a reading aid on this screen only, so say what it is and
        // offer one tap back to the ordinary size.
        if (_zoom != 1)
          Positioned(
            right: 10,
            bottom: 10,
            child: Material(
              color: const Color(0xCC1B181C),
              borderRadius: BorderRadius.circular(16),
              child: InkWell(
                key: const Key('terminal-fit'),
                borderRadius: BorderRadius.circular(16),
                onTap: _fit,
                child: Padding(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 10,
                    vertical: 6,
                  ),
                  child: Text(
                    '${_zoom.toStringAsFixed(1)}× · Fit',
                    style: const TextStyle(
                      color: Colors.white70,
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
              ),
            ),
          ),
      ],
    ),
  );

  void _touch(PointerEvent event) {
    _fingers[event.pointer] = event.position;
    _measure();
  }

  void _release(PointerEvent event) {
    _fingers.remove(event.pointer);
    _measure();
  }

  /// Two fingers set the scale. A third finger arriving or leaving restarts
  /// the measurement from where the pinch actually is, so the console never
  /// jumps to a scale nobody asked for.
  void _measure() {
    final points = _fingers.values.toList();
    if (points.length < 2) {
      _pinch = null;
      return;
    }
    final distance = (points[0] - points[1]).distance;
    final pinch = _pinch;
    if (pinch == null || pinch.fingers != points.length || distance <= 0) {
      _pinch = (fingers: points.length, distance: distance, zoom: _zoom);
      return;
    }
    final next = _stepped(pinch.zoom * distance / pinch.distance);
    if (next != _zoom) setState(() => _zoom = next);
  }

  void _fit() => setState(() {
    _pinch = null;
    _zoom = 1;
  });

  /// Zooms snap to a step. The guest is told about every real size change, so
  /// a continuous pinch would resize it on every frame of the gesture.
  static double _stepped(double value) {
    final steps =
        (value.clamp(
                  ZoomableTerminal.minimumZoom,
                  ZoomableTerminal.maximumZoom,
                ) /
                ZoomableTerminal.step)
            .round();
    return double.parse((steps * ZoomableTerminal.step).toStringAsFixed(1));
  }
}
