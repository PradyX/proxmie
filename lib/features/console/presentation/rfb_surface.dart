import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../application/console_controller.dart';
import '../domain/console_session.dart';
import '../domain/rfb.dart';
import 'console_key_tile.dart';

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

  /// Fit-to-box transform, recomputed on every layout.
  double _scale = 1;
  Offset _origin = Offset.zero;

  /// The user's pinch on top of it: a zoom about a point, and the origin it
  /// leaves behind. At 1× the view is exactly the fit transform.
  double _zoom = 1;
  Offset _viewOrigin = Offset.zero;
  Size _box = Size.zero;
  int _frameWidth = 0;
  int _frameHeight = 0;
  double _gestureZoom = 1;
  Offset _gestureOrigin = Offset.zero;
  Offset _gestureFocal = Offset.zero;
  bool _zooming = false;
  bool _gestureActive = false;
  static const _maxZoom = 6.0;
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
    final controller = ref.watch(
      consoleSessionProvider(widget.target).notifier,
    );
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
          _box = size;
          _frameWidth = width;
          _frameHeight = height;
          _scale = math.min(size.width / width, size.height / height);
          _origin = Offset(
            (size.width - width * _scale) / 2,
            (size.height - height * _scale) / 2,
          );
          // A zoom survives a rotation or a keyboard appearing, but never to
          // the point of leaving the guest's screen off its own box.
          _viewOrigin = _zoom > 1 ? _clampOrigin(_viewOrigin, _zoom) : _origin;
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
                // One finger moves the guest's pointer; two fingers pinch the
                // view. Flutter refuses a pan recogniser beside a scale one,
                // and scale is the superset, so both live here.
                onScaleStart: _startGesture,
                onScaleUpdate: _updateGesture,
                onScaleEnd: _endGesture,
                onLongPressStart: (details) =>
                    _pointer(details.localPosition, 2),
                onLongPressEnd: (details) => _pointer(details.localPosition, 0),
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    CustomPaint(
                      size: Size(constraints.maxWidth, constraints.maxHeight),
                      painter: _FramebufferPainter(
                        _image,
                        _viewScale,
                        _viewOrigin,
                      ),
                      child: framebuffer == null
                          ? const Center(
                              child: Text('Waiting for the VM display…'),
                            )
                          : null,
                    ),
                    // Zooming is a local lens on the guest's screen, so say so
                    // and offer one tap back to fit.
                    if (_zoom > 1)
                      Positioned(
                        right: 10,
                        bottom: 10,
                        child: Material(
                          color: const Color(0xCC1B181C),
                          borderRadius: BorderRadius.circular(16),
                          child: InkWell(
                            key: const Key('rfb-fit'),
                            borderRadius: BorderRadius.circular(16),
                            onTap: _resetView,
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
              ),
            ),
          ),
        );
      },
    );
  }

  Offset _lastPosition = Offset.zero;

  double get _viewScale => _scale * _zoom;

  void _startGesture(ScaleStartDetails details) {
    // A gesture starts again when a second finger joins, and that must not read
    // as a second press on the guest's screen: the anchor moves, nothing else.
    final joining = _gestureActive;
    _gestureActive = true;
    _gestureZoom = _zoom;
    _gestureOrigin = _viewOrigin;
    _gestureFocal = details.localFocalPoint;
    _zooming = false;
    if (!joining) _pointer(details.localFocalPoint, 1);
  }

  void _updateGesture(ScaleUpdateDetails details) {
    // A second finger turns the gesture into a view gesture. Zooming must not
    // drag or select anything inside the guest, so the button is released once
    // and nothing is pressed again until the fingers lift.
    if (details.pointerCount > 1 || details.scale != 1.0) {
      if (!_zooming) {
        _zooming = true;
        _pointer(_lastPosition, 0);
      }
      _applyZoom(details);
      return;
    }
    _pointer(details.localFocalPoint, 1);
  }

  void _endGesture(ScaleEndDetails details) {
    _gestureActive = false;
    if (!_zooming) _pointer(_lastPosition, 0);
    _zooming = false;
  }

  void _applyZoom(ScaleUpdateDetails details) {
    if (_scale <= 0 || _box.isEmpty || _frameWidth < 1 || _frameHeight < 1) {
      return;
    }
    final zoom = (_gestureZoom * details.scale).clamp(1.0, _maxZoom);
    final ratio = zoom / _gestureZoom;
    // Zoom about the point the fingers started on, then follow them, so the
    // guest pixel under the fingers stays under the fingers.
    var origin = _gestureFocal - (_gestureFocal - _gestureOrigin) * ratio;
    origin += details.localFocalPoint - _gestureFocal;
    setState(() {
      _zoom = zoom;
      _viewOrigin = _clampOrigin(origin, zoom);
    });
  }

  void _resetView() {
    setState(() {
      _zoom = 1;
      _viewOrigin = _origin;
    });
  }

  /// Keeps the guest's screen inside its own box: centred while it is smaller
  /// than the box, never pulled away far enough to leave a gap once it is
  /// larger.
  Offset _clampOrigin(Offset origin, double zoom) {
    final scaledWidth = _frameWidth * _scale * zoom;
    final scaledHeight = _frameHeight * _scale * zoom;
    double axis(double value, double scaled, double extent) => scaled <= extent
        ? (extent - scaled) / 2
        : value.clamp(extent - scaled, 0.0);
    return Offset(
      axis(origin.dx, scaledWidth, _box.width),
      axis(origin.dy, scaledHeight, _box.height),
    );
  }

  void _pointer(Offset local, int buttons) {
    final controller = _controller;
    if (!widget.enabled || controller == null) return;
    final framebuffer = controller.framebuffer;
    if (framebuffer == null || _viewScale <= 0) return;
    _lastPosition = local;
    final x = ((local.dx - _viewOrigin.dx) / _viewScale).floor();
    final y = ((local.dy - _viewOrigin.dy) / _viewScale).floor();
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

/// Draws the framebuffer at exactly the transform the pointer mapping uses,
/// clipped to the box so a zoomed screen never spills over the key row.
class _FramebufferPainter extends CustomPainter {
  _FramebufferPainter(this.image, this.scale, this.origin);

  final ui.Image? image;
  final double scale;
  final Offset origin;

  @override
  void paint(Canvas canvas, Size size) {
    final image = this.image;
    if (image == null || scale <= 0) return;
    canvas.clipRect(Offset.zero & size);
    canvas.drawImageRect(
      image,
      Rect.fromLTWH(0, 0, image.width.toDouble(), image.height.toDouble()),
      Rect.fromLTWH(
        origin.dx,
        origin.dy,
        image.width * scale,
        image.height * scale,
      ),
      Paint()..filterQuality = FilterQuality.low,
    );
  }

  @override
  bool shouldRepaint(_FramebufferPainter oldDelegate) =>
      oldDelegate.image != image ||
      oldDelegate.scale != scale ||
      oldDelegate.origin != origin;
}

/// The soft keyboard's door into a VM.
///
/// A VNC surface is pixels, so there is no text field for the platform's IME
/// to attach to and no keyboard ever appears. This widget is that attachment
/// point: an invisible field that the keyboard can type into, whose text is
/// turned into RFB key presses the moment it changes and then thrown away.
///
/// The field holds exactly one zero-width anchor character, so it is never
/// empty and the keyboard's own Backspace still shows up as a change. It is a
/// stream, never a buffer: nothing typed is ever kept on the phone, and a
/// later keystroke can never re-send an earlier one.
class RfbKeyboardInput extends ConsumerStatefulWidget {
  const RfbKeyboardInput({
    super.key,
    required this.target,
    required this.enabled,
    required this.focusNode,
  });

  final ConsoleTarget target;
  final bool enabled;
  final FocusNode focusNode;

  @override
  ConsumerState<RfbKeyboardInput> createState() => _RfbKeyboardInputState();
}

class _RfbKeyboardInputState extends ConsumerState<RfbKeyboardInput> {
  static const _anchor = '\u200b';

  final _text = TextEditingController(text: _anchor);

  @override
  void initState() {
    super.initState();
    _text.addListener(_onChanged);
  }

  @override
  void dispose() {
    _text.removeListener(_onChanged);
    _text.dispose();
    super.dispose();
  }

  void _onChanged() {
    final value = _text.text;
    if (value == _anchor) return;
    _text.value = const TextEditingValue(
      text: _anchor,
      selection: TextSelection.collapsed(offset: 1),
    );
    if (!widget.enabled) return;
    final controller = ref.read(consoleSessionProvider(widget.target).notifier);
    if (value.isEmpty) {
      // The anchor is gone, so this was the keyboard's own backspace.
      controller.sendKey(keysym: RfbKeys.backspace, down: true);
      controller.sendKey(keysym: RfbKeys.backspace, down: false);
      return;
    }
    controller.sendCharacterKeys(value.replaceFirst(_anchor, ''));
  }

  @override
  Widget build(BuildContext context) => SizedBox(
    width: 1,
    height: 1,
    child: EditableText(
      key: const Key('rfb-keyboard-input'),
      controller: _text,
      focusNode: widget.focusNode,
      style: const TextStyle(
        fontSize: 1,
        height: 0.01,
        color: Colors.transparent,
      ),
      cursorColor: Colors.transparent,
      backgroundCursorColor: Colors.transparent,
      cursorWidth: 0,
      cursorHeight: 0,
      showCursor: false,
      selectionColor: Colors.transparent,
      keyboardType: TextInputType.multiline,
      textInputAction: TextInputAction.newline,
      maxLines: null,
      autocorrect: false,
      enableSuggestions: false,
      smartDashesType: SmartDashesType.disabled,
      smartQuotesType: SmartQuotesType.disabled,
      rendererIgnoresPointer: true,
    ),
  );
}

/// The keys a VM's BIOS, installer or OS needs but a soft keyboard cannot
/// send: Esc/Tab/Enter/arrows, a deliberate Ctrl-Alt-Delete chord, wheel
/// notches, the soft-keyboard toggle and one reviewed "type text" path.
class RfbKeyBar extends ConsumerWidget {
  const RfbKeyBar({
    super.key,
    required this.target,
    required this.enabled,
    this.dark = false,
    this.onToggleKeyboard,
    this.onToggleFullscreen,
  });

  final ConsoleTarget target;
  final bool enabled;
  final bool dark;
  final VoidCallback? onToggleKeyboard;
  final VoidCallback? onToggleFullscreen;

  @override
  Widget build(BuildContext context, WidgetRef ref) => Consumer(
    builder: (context, ref, _) {
      final controller = ref.watch(consoleSessionProvider(target).notifier);
      void press(int keysym) {
        if (!enabled) return;
        controller.sendKey(keysym: keysym, down: true);
        controller.sendKey(keysym: keysym, down: false);
      }

      // The same flat tile the terminal's row uses, so a VM's console and an
      // LXC's console are one interface rather than two.
      Widget key(String label, String id, VoidCallback action) => Padding(
        padding: const EdgeInsets.only(right: 6),
        child: ConsoleKeyTile(
          key: Key('console-key-$id'),
          label: label,
          dark: dark,
          armed: false,
          onPressed: enabled ? action : null,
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
            if (onToggleKeyboard != null)
              key('⌨ Keyboard', 'Keyboard', onToggleKeyboard!),
            if (onToggleFullscreen != null)
              key('⛶', 'Fullscreen', onToggleFullscreen!),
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
