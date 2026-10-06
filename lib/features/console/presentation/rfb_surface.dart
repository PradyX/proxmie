import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../application/console_controller.dart';
import '../domain/console_session.dart';
import '../domain/rfb.dart';

/// The VM's own framebuffer, drawn at the largest integer-friendly scale that
/// fits, with touch and hardware-keyboard input mapped onto RFB events. It
/// asks for no extra permission, never moves the remote pointer by itself and
/// never keeps a transcript.
class RfbSurface extends ConsumerStatefulWidget {
  const RfbSurface({super.key, required this.target, required this.enabled});

  final ConsoleTarget target;
  final bool enabled;

  @override
  ConsumerState<RfbSurface> createState() => _RfbSurfaceState();
}

class _RfbSurfaceState extends ConsumerState<RfbSurface> {
  ui.Image? _image;
  int _renderedRevision = -1;
  bool _decoding = false;
  bool _dirty = false;
  double _scale = 1;
  Offset _origin = Offset.zero;
  final _pressed = <LogicalKeyboardKey, int>{};
  ConsoleController? _controller;

  static final _namedKeys = <LogicalKeyboardKey, int>{
    LogicalKeyboardKey.escape: RfbKeys.escape,
    LogicalKeyboardKey.tab: RfbKeys.tab,
    LogicalKeyboardKey.enter: RfbKeys.enter,
    LogicalKeyboardKey.numpadEnter: RfbKeys.enter,
    LogicalKeyboardKey.backspace: RfbKeys.backspace,
    LogicalKeyboardKey.delete: RfbKeys.delete,
    LogicalKeyboardKey.insert: RfbKeys.insert,
    LogicalKeyboardKey.home: RfbKeys.home,
    LogicalKeyboardKey.end: RfbKeys.end,
    LogicalKeyboardKey.pageUp: RfbKeys.pageUp,
    LogicalKeyboardKey.pageDown: RfbKeys.pageDown,
    LogicalKeyboardKey.arrowUp: RfbKeys.up,
    LogicalKeyboardKey.arrowDown: RfbKeys.down,
    LogicalKeyboardKey.arrowLeft: RfbKeys.left,
    LogicalKeyboardKey.arrowRight: RfbKeys.right,
    LogicalKeyboardKey.shiftLeft: RfbKeys.shiftLeft,
    LogicalKeyboardKey.shiftRight: 0xffe2,
    LogicalKeyboardKey.controlLeft: RfbKeys.controlLeft,
    LogicalKeyboardKey.controlRight: 0xffe4,
    LogicalKeyboardKey.altLeft: RfbKeys.altLeft,
    LogicalKeyboardKey.altRight: 0xffea,
    LogicalKeyboardKey.metaLeft: RfbKeys.metaLeft,
    LogicalKeyboardKey.metaRight: 0xffec,
    LogicalKeyboardKey.f1: RfbKeys.f1,
  };

  @override
  void initState() {
    super.initState();
    _attach();
  }

  @override
  void didUpdateWidget(RfbSurface oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.target != widget.target) {
      _detach();
      _attach();
    }
  }

  @override
  void dispose() {
    _detach();
    _image?.dispose();
    super.dispose();
  }

  void _attach() {
    final controller = ref.read(consoleSessionProvider(widget.target).notifier);
    if (!identical(_controller, controller)) {
      _detach();
      _controller = controller;
      controller.framebufferRevision.addListener(_onRevision);
    }
    _onRevision();
  }

  void _detach() {
    _controller?.framebufferRevision.removeListener(_onRevision);
    _controller = null;
  }

  void _onRevision() {
    if (!mounted) return;
    if (_controller?.framebuffer?.revision == _renderedRevision) return;
    if (_decoding) {
      _dirty = true;
      return;
    }
    _decode();
  }

  /// Decodes the client's RGBA buffer into a paint-ready image. Rects can
  /// arrive faster than a phone can decode, so a decode in flight coalesces
  /// every newer revision into one follow-up pass instead of queueing them.
  void _decode() {
    final framebuffer = _controller?.framebuffer;
    if (framebuffer == null || framebuffer.pixels.isEmpty) {
      _renderedRevision = -1;
      if (_image != null) {
        setState(() {
          _image?.dispose();
          _image = null;
        });
      }
      return;
    }
    final bytes = Uint8List.fromList(framebuffer.pixels);
    final width = framebuffer.width;
    final height = framebuffer.height;
    final revision = framebuffer.revision;
    _decoding = true;
    ui.decodeImageFromPixels(bytes, width, height, ui.PixelFormat.rgba8888, (
      image,
    ) {
      _decoding = false;
      if (!mounted) {
        image.dispose();
        return;
      }
      setState(() {
        _image?.dispose();
        _image = image;
        _renderedRevision = revision;
      });
      if (_dirty) {
        _dirty = false;
        _decode();
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final controller = ref.watch(consoleSessionProvider(widget.target).notifier);
    if (!identical(_controller, controller)) {
      // The provider was rebuilt; re-attach after this frame so the revision
      // listener follows the new controller.
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) _attach();
      });
    }
    final framebuffer = controller.framebuffer;
    final width = framebuffer?.width ?? 0;
    final height = framebuffer?.height ?? 0;
    return LayoutBuilder(
      builder: (context, constraints) {
        if (width > 0 && height > 0) {
          final size = Size(constraints.maxWidth, constraints.maxHeight);
          _scale = math.min(size.width / width, size.height / height);
          _origin = Offset(
            (size.width - width * _scale) / 2,
            (size.height - height * _scale) / 2,
          );
        }
        return Listener(
          onPointerSignal: (event) {
            if (event is PointerScrollEvent && widget.enabled) {
              controller.sendScroll(up: event.scrollDelta.dy < 0);
            }
          },
          child: MouseRegion(
            onHover: (event) {
              if (widget.enabled) _pointer(event.localPosition, 0);
            },
            child: Focus(
              autofocus: true,
              onKeyEvent: _onKey,
              child: GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTapDown: (details) => _pointer(details.localPosition, 1),
                onTapUp: (details) => _pointer(details.localPosition, 0),
                onTapCancel: () => _pointer(_lastPosition, 0),
                onSecondaryTapDown: (details) =>
                    _pointer(details.localPosition, 2),
                onSecondaryTapUp: (details) =>
                    _pointer(details.localPosition, 0),
                onPanStart: (details) => _pointer(details.localPosition, 1),
                onPanUpdate: (details) => _pointer(details.localPosition, 1),
                onPanEnd: (_) => _pointer(_lastPosition, 0),
                onPanCancel: () => _pointer(_lastPosition, 0),
                onLongPressStart: (details) =>
                    _pointer(details.localPosition, 2),
                onLongPressEnd: (details) =>
                    _pointer(details.localPosition, 0),
                child: CustomPaint(
                  size: Size(constraints.maxWidth, constraints.maxHeight),
                  painter: _FramebufferPainter(_image),
                  child: framebuffer == null
                      ? const Center(
                          child: Text('Waiting for the VM display…'),
                        )
                      : null,
                ),
              ),
            ),
          ),
        );
      },
    );
  }

  Offset _lastPosition = Offset.zero;

  void _pointer(Offset local, int buttons) {
    final controller = _controller;
    if (!widget.enabled || controller == null) return;
    final framebuffer = controller.framebuffer;
    if (framebuffer == null || _scale <= 0) return;
    _lastPosition = local;
    final x = ((local.dx - _origin.dx) / _scale).floor();
    final y = ((local.dy - _origin.dy) / _scale).floor();
    if (x < 0 || y < 0 || x >= framebuffer.width || y >= framebuffer.height) {
      return;
    }
    controller.sendPointer(x: x, y: y, buttons: buttons);
  }

  KeyEventResult _onKey(FocusNode node, KeyEvent event) {
    if (!widget.enabled) return KeyEventResult.ignored;
    final controller = _controller;
    if (controller == null) return KeyEventResult.ignored;
    final logical = event.logicalKey;
    switch (event) {
      case KeyDownEvent() || KeyRepeatEvent():
        final keysym = _keysymFor(event);
        if (keysym == null) return KeyEventResult.ignored;
        _pressed[logical] = keysym;
        controller.sendKey(keysym: keysym, down: true);
        return KeyEventResult.handled;
      case KeyUpEvent():
        final keysym = _pressed.remove(logical);
        if (keysym == null) return KeyEventResult.ignored;
        controller.sendKey(keysym: keysym, down: false);
        return KeyEventResult.handled;
      default:
        return KeyEventResult.ignored;
    }
  }

  int? _keysymFor(KeyEvent event) {
    final character = event.character;
    if (character != null && character.length == 1) {
      final keysym = RfbKeys.keysymForCharacter(character.codeUnitAt(0));
      if (keysym != null) return keysym;
    }
    return _namedKeys[event.logicalKey];
  }
}

class _FramebufferPainter extends CustomPainter {
  _FramebufferPainter(this.image);

  final ui.Image? image;

  @override
  void paint(Canvas canvas, Size size) {
    final image = this.image;
    if (image == null) return;
    final scale = math.min(size.width / image.width, size.height / image.height);
    final width = image.width * scale;
    final height = image.height * scale;
    canvas.drawImageRect(
      image,
      Rect.fromLTWH(0, 0, image.width.toDouble(), image.height.toDouble()),
      Rect.fromLTWH(
        (size.width - width) / 2,
        (size.height - height) / 2,
        width,
        height,
      ),
      Paint()..filterQuality = FilterQuality.low,
    );
  }

  @override
  bool shouldRepaint(_FramebufferPainter oldDelegate) =>
      oldDelegate.image != image;
}

/// The keys a VM's BIOS, installer or OS needs but a soft keyboard cannot
/// send: Esc/Tab/Enter/arrows, a deliberate Ctrl-Alt-Delete chord, wheel
/// notches and one reviewed "type text" path.
class RfbKeyBar extends ConsumerWidget {
  const RfbKeyBar({super.key, required this.target, required this.enabled});

  final ConsoleTarget target;
  final bool enabled;

  @override
  Widget build(BuildContext context, WidgetRef ref) => Consumer(
    builder: (context, ref, _) {
      final controller = ref.watch(consoleSessionProvider(target).notifier);
      void press(int keysym) {
        if (!enabled) return;
        controller.sendKey(keysym: keysym, down: true);
        controller.sendKey(keysym: keysym, down: false);
      }

      Widget key(String label, String id, VoidCallback action) => Padding(
        padding: const EdgeInsets.only(right: 6),
        child: OutlinedButton(
          key: Key('console-key-$id'),
          onPressed: enabled ? action : null,
          child: Text(label),
        ),
      );
      return SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: Row(
          children: [
            key('Esc', 'Esc', () => press(RfbKeys.escape)),
            key('Tab', 'Tab', () => press(RfbKeys.tab)),
            key('Enter', 'Enter', () => press(RfbKeys.enter)),
            key('Backspace', 'Backspace', () => press(RfbKeys.backspace)),
            key('Delete', 'Delete', () => press(RfbKeys.delete)),
            key('↑', 'Up', () => press(RfbKeys.up)),
            key('↓', 'Down', () => press(RfbKeys.down)),
            key('←', 'Left', () => press(RfbKeys.left)),
            key('→', 'Right', () => press(RfbKeys.right)),
            key('Ctrl+Alt+Del', 'CtrlAltDel', () {
              if (!enabled) return;
              controller.sendKey(keysym: RfbKeys.controlLeft, down: true);
              controller.sendKey(keysym: RfbKeys.altLeft, down: true);
              controller.sendKey(keysym: RfbKeys.delete, down: true);
              controller.sendKey(keysym: RfbKeys.delete, down: false);
              controller.sendKey(keysym: RfbKeys.altLeft, down: false);
              controller.sendKey(keysym: RfbKeys.controlLeft, down: false);
            }),
            key('Scroll ↑', 'ScrollUp', () => controller.sendScroll(up: true)),
            key(
              'Scroll ↓',
              'ScrollDown',
              () => controller.sendScroll(up: false),
            ),
            key('Type…', 'Type', () => _type(context, controller)),
          ],
        ),
      );
    },
  );

  Future<void> _type(BuildContext context, ConsoleController controller) async {
    final value = await showDialog<String>(
      context: context,
      builder: (context) => const _TypeDialog(),
    );
    if (value != null && value.isNotEmpty) {
      controller.sendCharacterKeys(value);
    }
  }
}

/// The reviewed text entry. The dialog owns its controller so the text field
/// outlives the pop animation instead of using a disposed controller.
class _TypeDialog extends StatefulWidget {
  const _TypeDialog();

  @override
  State<_TypeDialog> createState() => _TypeDialogState();
}

class _TypeDialogState extends State<_TypeDialog> {
  final _text = TextEditingController();

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    scrollable: true,
    title: const Text('Type into this VM?'),
    content: Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          'Everything you type here is sent to the VM as key presses, once. Nothing is logged or kept, and Proxmie never types by itself.',
        ),
        const SizedBox(height: 14),
        TextField(
          key: const Key('rfb-type-text'),
          controller: _text,
          maxLines: 4,
          minLines: 2,
          autofocus: true,
          decoration: const InputDecoration(labelText: 'Text to type'),
        ),
      ],
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('Cancel'),
      ),
      FilledButton(
        key: const Key('rfb-type-confirm'),
        onPressed: () => Navigator.pop(context, _text.text),
        child: const Text('Type once'),
      ),
    ],
  );
}
