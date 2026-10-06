import 'dart:convert';
import 'dart:typed_data';

/// The documented Proxmox termproxy WebSocket framing, matching the upstream
/// xterm.js client exactly:
///
/// * the server's first binary frame is `OK`, optionally followed by data;
/// * client input is `0:<byteLength>:<utf8 bytes>`;
/// * a resize is `1:<cols>:<rows>:`;
/// * a keepalive is `2`.
///
/// The declared length is the UTF-8 byte length, never the UTF-16 length.
abstract final class ConsoleFraming {
  static const okBytes = [0x4f, 0x4b]; // "OK"

  /// Result of reading the server's first frame.
  static ({bool connected, Uint8List rest}) handshake(Uint8List frame) {
    if (frame.length >= 2 && frame[0] == okBytes[0] && frame[1] == okBytes[1]) {
      return (
        connected: true,
        rest: Uint8List.sublistView(frame, 2),
      );
    }
    return (connected: false, rest: Uint8List(0));
  }

  static Uint8List input(String text, [Encoding encoding = utf8]) {
    final bytes = encoding.encode(text);
    final header = utf8.encode('0:${bytes.length}:');
    final out = Uint8List(header.length + bytes.length);
    out.setRange(0, header.length, header);
    out.setRange(header.length, out.length, bytes);
    return out;
  }

  static Uint8List resize(int columns, int rows) {
    if (columns < 1 || rows < 1 || columns > 1000 || rows > 1000) {
      throw ArgumentError('Invalid terminal size');
    }
    return Uint8List.fromList(utf8.encode('1:$columns:$rows:'));
  }

  static Uint8List get keepAlive => Uint8List.fromList(utf8.encode('2'));

  /// The login handshake the client sends once the socket opens.
  static Uint8List login(String username, String ticket) =>
      Uint8List.fromList(utf8.encode('$username:$ticket\n'));
}
