import 'dart:convert';
import 'dart:typed_data';

import 'package:dart_des/dart_des.dart';

/// The RFB wire messages Proxmie sends and the VNC authentication key
/// derivation (RFC 6143 §7.1.2, §7.2.2). Everything here is byte-only so it
/// can be exercised against fixtures without a socket.
abstract final class RfbProtocol {
  /// The version Proxmie offers; the server's own version wins if it is lower.
  static const version = 'RFB 003.008\n';

  static const noneSecurity = 1;
  static const vncSecurity = 2;

  static const rawEncoding = 0;
  static const copyRectEncoding = 1;
  static const desktopSizeEncoding = -223;

  static Uint8List clientInit({bool shared = true}) =>
      Uint8List.fromList([shared ? 1 : 0]);

  /// The encodings Proxmie can decode. Only Raw and DesktopSize are advertised
  /// so the server never sends a compressed encoding this build cannot read.
  static Uint8List setEncodings(List<int> encodings) {
    final out = Uint8List(4 + encodings.length * 4);
    out[0] = 2;
    _u16(out, 2, encodings.length);
    for (var i = 0; i < encodings.length; i++) {
      _u32(out, 4 + i * 4, encodings[i]);
    }
    return out;
  }

  static Uint8List framebufferUpdateRequest({
    required bool incremental,
    required int x,
    required int y,
    required int width,
    required int height,
  }) {
    final out = Uint8List(10);
    out[0] = 3;
    out[1] = incremental ? 1 : 0;
    _u16(out, 2, x);
    _u16(out, 4, y);
    _u16(out, 6, width);
    _u16(out, 8, height);
    return out;
  }

  /// A key press or release. [keysym] is an X11 keysym.
  static Uint8List keyEvent(int keysym, {required bool down}) {
    final out = Uint8List(8);
    out[0] = 4;
    out[1] = down ? 1 : 0;
    _u32(out, 4, keysym);
    return out;
  }

  /// An absolute pointer position plus the button mask. Bits 0-2 are the left,
  /// middle and right buttons; bits 3-4 are wheel up and wheel down.
  static Uint8List pointerEvent({
    required int x,
    required int y,
    required int buttons,
  }) {
    final out = Uint8List(6);
    out[0] = 5;
    out[1] = buttons & 0xff;
    _u16(out, 2, x);
    _u16(out, 4, y);
    return out;
  }

  static Uint8List clientCutText(String text) {
    final bytes = utf8.encode(text);
    final out = Uint8List(8 + bytes.length);
    out[0] = 6;
    _u32(out, 4, bytes.length);
    out.setRange(8, out.length, bytes);
    return out;
  }

  /// VNC authentication: the password is truncated to eight bytes, each byte's
  /// bits are reversed to form the DES key (RFC 6143 §7.2.2), and the 16-byte
  /// challenge is DES-ECB encrypted with that key. Returns null when no usable
  /// password exists, so the caller can refuse instead of guessing.
  static Uint8List? vncResponse(String? password, Uint8List challenge) {
    if (password == null || password.isEmpty || challenge.length != 16) {
      return null;
    }
    final raw = utf8.encode(password);
    final key = List<int>.filled(8, 0);
    for (var i = 0; i < 8 && i < raw.length; i++) {
      var value = raw[i] & 0xff;
      var flipped = 0;
      for (var bit = 0; bit < 8; bit++) {
        flipped = (flipped << 1) | (value & 1);
        value >>= 1;
      }
      key[i] = flipped;
    }
    try {
      final des = DES(
        key: key,
        mode: DESMode.ECB,
        paddingType: DESPaddingType.None,
      );
      final out = des.encrypt(challenge);
      return out.length == 16 ? Uint8List.fromList(out) : null;
    } catch (_) {
      return null;
    }
  }

  static void _u16(Uint8List out, int at, int value) {
    out[at] = (value >> 8) & 0xff;
    out[at + 1] = value & 0xff;
  }

  static void _u32(Uint8List out, int at, int value) {
    out[at] = (value >> 24) & 0xff;
    out[at + 1] = (value >> 16) & 0xff;
    out[at + 2] = (value >> 8) & 0xff;
    out[at + 3] = value & 0xff;
  }
}
