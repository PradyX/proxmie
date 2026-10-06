import 'dart:typed_data';

/// The wire pixel format the server announced in its ServerInit (RFC 6143
/// §7.4). Proxmie interprets whatever the server sends instead of assuming a
/// layout, so an unusual or refused format cannot silently corrupt the picture.
class RfbPixelFormat {
  const RfbPixelFormat({
    required this.bitsPerPixel,
    required this.depth,
    required this.bigEndian,
    required this.trueColour,
    required this.redMax,
    required this.greenMax,
    required this.blueMax,
    required this.redShift,
    required this.greenShift,
    required this.blueShift,
  });

  final int bitsPerPixel;
  final int depth;
  final bool bigEndian;
  final bool trueColour;
  final int redMax;
  final int greenMax;
  final int blueMax;
  final int redShift;
  final int greenShift;
  final int blueShift;

  int get bytesPerPixel => bitsPerPixel ~/ 8;

  /// True-colour 8/16/32-bit and mapped 8-bit colour are supported. Anything
  /// else is refused honestly rather than decoded into a wrong picture.
  bool get supported =>
      (trueColour &&
          (bitsPerPixel == 8 || bitsPerPixel == 16 || bitsPerPixel == 32)) ||
      (!trueColour && bitsPerPixel == 8);
}

/// One mutable RGBA8888 framebuffer. The client owns it and updates it in
/// place; [revision] increases on every completed change so a renderer can
/// coalesce repaints, and never decreases.
class RfbFramebuffer {
  RfbFramebuffer(this.width, this.height)
    : pixels = Uint8List(width * height * 4);

  int width;
  int height;
  Uint8List pixels;
  int revision = 0;

  void resize(int newWidth, int newHeight) {
    if (newWidth == width && newHeight == height) return;
    width = newWidth;
    height = newHeight;
    pixels = Uint8List(width * height * 4);
  }
}

/// A server-pushed event that is not part of the picture itself.
sealed class RfbServerEvent {
  const RfbServerEvent();
}

class RfbBell extends RfbServerEvent {
  const RfbBell();
}

class RfbCutText extends RfbServerEvent {
  const RfbCutText(this.text);
  final String text;
}

class RfbResized extends RfbServerEvent {
  const RfbResized(this.width, this.height);
  final int width;
  final int height;
}

/// The X11 keysyms (RFC 6143 §7.5.4) Proxmie sends for named keys. Printable
/// characters use their latin-1 code point directly.
abstract final class RfbKeys {
  static const backspace = 0xff08;
  static const tab = 0xff09;
  static const enter = 0xff0d;
  static const escape = 0xff1b;
  static const insert = 0xff63;
  static const delete = 0xffff;
  static const home = 0xff50;
  static const end = 0xff57;
  static const pageUp = 0xff55;
  static const pageDown = 0xff56;
  static const left = 0xff51;
  static const up = 0xff52;
  static const right = 0xff53;
  static const down = 0xff54;
  static const shiftLeft = 0xffe1;
  static const controlLeft = 0xffe3;
  static const altLeft = 0xffe9;
  static const metaLeft = 0xffeb;
  static const f1 = 0xffbe;

  /// The keysym for one character. Newline and tab become their named keys;
  /// anything outside latin-1 is refused so a stray glyph never becomes a
  /// random keystroke on the remote guest.
  static int? keysymForCharacter(int codeUnit) {
    if (codeUnit == 0x0a || codeUnit == 0x0d) return enter;
    if (codeUnit == 0x09) return tab;
    if (codeUnit >= 0x20 && codeUnit <= 0xff) return codeUnit;
    return null;
  }
}
