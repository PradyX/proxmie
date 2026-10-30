import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:proxmie/features/connections/domain/live_connection.dart';

import '../domain/rfb.dart';
import 'rfb_protocol.dart';

/// A bounded RFB 3.8 client that turns one already-authenticated byte channel
/// into a live framebuffer plus input messages. It never opens its own socket
/// and never sees the connection's TLS pin or API token: the console controller
/// owns the transport and this class only reads and writes bytes.
class RfbClient {
  RfbClient({
    required String? password,
    required void Function(Uint8List bytes) outgoing,
    required void Function() ready,
    required void Function(ConnectionFailure failure) failed,
    required void Function() updated,
  }) : _password = password,
       _outgoing = outgoing,
       _ready = ready,
       _failed = failed,
       _updated = updated;

  /// The largest display this build will allocate, about 33 MB of RGBA. A
  /// larger framebuffer is refused honestly instead of exhausting phone memory.
  static const maxPixels = 8 * 1024 * 1024;

  static const protocolFailure = ConnectionFailure(
    ConnectionProblem.response,
    'The VM display stream did not follow the expected format, so no picture was shown. Reopen the console for a fresh session.',
  );
  static const unsupportedVersion = ConnectionFailure(
    ConnectionProblem.unsupported,
    'This VM display uses a console protocol version Proxmie does not support yet.',
  );
  static const unsupportedSecurity = ConnectionFailure(
    ConnectionProblem.unsupported,
    'This VM display requires an encryption mode Proxmie does not support yet, so the picture cannot be shown.',
  );
  static const refused = ConnectionFailure(
    ConnectionProblem.response,
    'The server refused the password for this VM display. Reopen the console for a fresh session; nothing from this attempt was kept.',
  );
  static const unsupportedEncoding = ConnectionFailure(
    ConnectionProblem.unsupported,
    'This VM display sent a picture format Proxmie does not support yet, so the picture cannot be shown.',
  );
  static const unsupportedFormat = ConnectionFailure(
    ConnectionProblem.unsupported,
    'This VM display uses a pixel format Proxmie does not support yet, so the picture cannot be shown.',
  );
  static const tooLarge = ConnectionFailure(
    ConnectionProblem.unsupported,
    'This VM display is larger than Proxmie can render in memory on a phone.',
  );

  final String? _password;
  final void Function(Uint8List bytes) _outgoing;
  final void Function() _ready;
  final void Function(ConnectionFailure failure) _failed;
  final void Function() _updated;

  final _queue = _RfbByteQueue();
  final _events = StreamController<RfbServerEvent>.broadcast();
  _RfbStage _stage = _RfbStage.version;
  RfbFramebuffer? _framebuffer;
  RfbPixelFormat? _format;
  List<List<int>>? _colourMap;
  int _minor = 8;
  int _security = 0;
  int _rectsRemaining = 0;
  bool _inRect = false;
  bool _needsFullRefresh = false;
  bool _done = false;
  int _rectX = 0;
  int _rectY = 0;
  int _rectWidth = 0;
  int _rectHeight = 0;
  int _rectEncoding = 0;
  int _pointerX = 0;
  int _pointerY = 0;
  int _buttons = 0;

  /// The live framebuffer, or null until the server has sent its display
  /// geometry. Its [RfbFramebuffer.revision] increases on every completed
  /// change.
  RfbFramebuffer? get framebuffer => _framebuffer;

  /// Server-pushed notices (bell, remote clipboard text, resizes).
  Stream<RfbServerEvent> get events => _events.stream;

  bool get ready => _stage == _RfbStage.ready;

  /// Feeds the next chunk of the console WebSocket into the state machine.
  /// Nothing is ever sent back until the handshake reaches the server-init
  /// stage, and a failed session stays failed.
  void write(Uint8List chunk) {
    if (_done || chunk.isEmpty) return;
    _queue.add(chunk);
    try {
      _parse();
    } on ConnectionFailure catch (error) {
      _fail(error);
    } catch (_) {
      _fail(protocolFailure);
    }
  }

  void pointer({required int x, required int y, required int buttons}) {
    final fb = _framebuffer;
    if (_stage != _RfbStage.ready || fb == null) return;
    _pointerX = x.clamp(0, fb.width - 1);
    _pointerY = y.clamp(0, fb.height - 1);
    _buttons = buttons & 0xff;
    _outgoing(
      RfbProtocol.pointerEvent(x: _pointerX, y: _pointerY, buttons: _buttons),
    );
  }

  /// One wheel notch. Bit 3 is wheel up and bit 4 is wheel down; the server
  /// treats the press-and-clear pair as a single click.
  void scroll({required bool up, int notches = 1}) {
    if (_stage != _RfbStage.ready) return;
    for (var i = 0; i < notches.clamp(1, 8); i++) {
      final bit = up ? 0x08 : 0x10;
      _outgoing(
        RfbProtocol.pointerEvent(
          x: _pointerX,
          y: _pointerY,
          buttons: _buttons | bit,
        ),
      );
      _outgoing(
        RfbProtocol.pointerEvent(x: _pointerX, y: _pointerY, buttons: _buttons),
      );
    }
  }

  void key({required int keysym, required bool down}) {
    if (_stage != _RfbStage.ready) return;
    _outgoing(RfbProtocol.keyEvent(keysym, down: down));
  }

  void dispose() {
    if (_done) return;
    _done = true;
    _queue.clear();
    if (!_events.isClosed) _events.close();
  }

  void _fail(ConnectionFailure failure) {
    if (_done) return;
    _done = true;
    _queue.clear();
    if (!_events.isClosed) _events.close();
    _failed(failure);
  }

  void _parse() {
    while (!_done) {
      final progressed = switch (_stage) {
        _RfbStage.version => _readVersion(),
        _RfbStage.securityTypes => _readSecurityTypes(),
        _RfbStage.auth => _readAuth(),
        _RfbStage.result => _readSecurityResult(),
        _RfbStage.init => _readServerInit(),
        _RfbStage.ready => _readMessage(),
      };
      if (!progressed) return;
    }
  }

  bool _readVersion() {
    if (_queue.length < 12) return false;
    final text = String.fromCharCodes(_queue.copyRange(0, 12));
    final match = RegExp(r'^RFB (\d{3})\.(\d{3})\n$').firstMatch(text);
    if (match == null) throw protocolFailure;
    final major = int.parse(match.group(1)!);
    final minor = int.parse(match.group(2)!);
    if (major != 3 || minor < 3) throw unsupportedVersion;
    _minor = minor;
    _queue.consume(12);
    _outgoing(
      Uint8List.fromList(
        utf8.encode(minor >= 7 ? 'RFB 003.008\n' : 'RFB 003.003\n'),
      ),
    );
    _stage = _RfbStage.securityTypes;
    return true;
  }

  bool _readSecurityTypes() {
    if (_minor <= 3) {
      // RFB 3.3 sends one uint32 security type; 0 means the server refused and
      // a reason string follows, which this build does not need to read.
      if (_queue.length < 4) return false;
      final type = _queue.u32(0);
      _queue.consume(4);
      if (type == 0) throw refused;
      _beginSecurity(type);
      return true;
    }
    if (_queue.length < 1) return false;
    final count = _queue.peek8(0);
    if (count == 0) {
      // The server refused and sent a length-prefixed reason it selected.
      if (_queue.length < 4) return false;
      final reasonLength = _queue.u32(0);
      if (reasonLength > 4096) throw refused;
      if (_queue.length < 4 + reasonLength) return false;
      _queue.consume(4 + reasonLength);
      throw refused;
    }
    if (_queue.length < 1 + count) return false;
    final offered = _queue.copyRange(1, 1 + count);
    _queue.consume(1 + count);
    final int chosen;
    if (offered.contains(RfbProtocol.vncSecurity) && _password != null) {
      chosen = RfbProtocol.vncSecurity;
    } else if (offered.contains(RfbProtocol.noneSecurity)) {
      chosen = RfbProtocol.noneSecurity;
    } else if (offered.contains(19) || offered.contains(20)) {
      throw unsupportedSecurity;
    } else {
      throw refused;
    }
    _outgoing(Uint8List.fromList([chosen]));
    _beginSecurity(chosen);
    return true;
  }

  void _beginSecurity(int type) {
    _security = type;
    if (type == RfbProtocol.vncSecurity) {
      _stage = _RfbStage.auth;
    } else if (type == RfbProtocol.noneSecurity) {
      _afterAuthentication();
    } else {
      throw unsupportedSecurity;
    }
  }

  bool _readAuth() {
    if (_queue.length < 16) return false;
    final challenge = _queue.copyRange(0, 16);
    _queue.consume(16);
    final response = RfbProtocol.vncResponse(_password, challenge);
    // The challenge is private material: it is never logged or retained.
    if (response == null) throw refused;
    _outgoing(response);
    _stage = _RfbStage.result;
    return true;
  }

  bool _readSecurityResult() {
    if (_queue.length < 4) return false;
    final result = _queue.u32(0);
    _queue.consume(4);
    if (result != 0) throw refused;
    _sendClientInit();
    return true;
  }

  void _afterAuthentication() {
    // RFB 3.7 only sends a SecurityResult for VNC authentication; 3.8 always
    // sends one. After it, the client announces itself with ClientInit.
    if (_security == RfbProtocol.noneSecurity && _minor < 8) {
      _sendClientInit();
    } else {
      _stage = _RfbStage.result;
    }
  }

  void _sendClientInit() {
    _outgoing(RfbProtocol.clientInit());
    _stage = _RfbStage.init;
  }

  bool _readServerInit() {
    if (_queue.length < 24) return false;
    final width = _queue.u16(0);
    final height = _queue.u16(2);
    final format = _readPixelFormat(4);
    final nameLength = _queue.u32(20);
    if (nameLength > 1 << 16) throw protocolFailure;
    if (_queue.length < 24 + nameLength) return false;
    _queue.consume(24 + nameLength);
    if (width <= 0 || height <= 0 || width * height > maxPixels) {
      throw tooLarge;
    }
    if (!format.supported) throw unsupportedFormat;
    _format = format;
    _framebuffer = RfbFramebuffer(width, height);
    if (!format.trueColour && format.bitsPerPixel == 8) {
      _colourMap = List.generate(256, (index) => [index, index, index]);
    }
    _stage = _RfbStage.ready;
    _outgoing(
      RfbProtocol.setEncodings(const [
        RfbProtocol.rawEncoding,
        RfbProtocol.desktopSizeEncoding,
      ]),
    );
    _needsFullRefresh = true;
    _ready();
    _requestUpdate(incremental: false);
    return true;
  }

  RfbPixelFormat _readPixelFormat(int at) => RfbPixelFormat(
    bitsPerPixel: _queue.peek8(at),
    depth: _queue.peek8(at + 1),
    bigEndian: _queue.peek8(at + 2) != 0,
    trueColour: _queue.peek8(at + 3) != 0,
    redMax: _queue.u16(at + 4),
    greenMax: _queue.u16(at + 6),
    blueMax: _queue.u16(at + 8),
    redShift: _queue.peek8(at + 10),
    greenShift: _queue.peek8(at + 11),
    blueShift: _queue.peek8(at + 12),
  );

  bool _readMessage() {
    if (_queue.length < 1) return false;
    switch (_queue.peek8(0)) {
      case 0:
        return _readFramebufferUpdate();
      case 1:
        return _readColourMap();
      case 2:
        _queue.consume(1);
        _emit(const RfbBell());
        return true;
      case 3:
        return _readCutText();
      default:
        throw protocolFailure;
    }
  }

  bool _readFramebufferUpdate() {
    if (_rectsRemaining == 0 && !_inRect) {
      if (_queue.length < 4) return false;
      _rectsRemaining = _queue.u16(2);
      _queue.consume(4);
      if (_rectsRemaining == 0) {
        _completeUpdate();
        return true;
      }
    }
    while (_rectsRemaining > 0) {
      if (!_readRect()) return false;
      _rectsRemaining--;
    }
    _completeUpdate();
    return true;
  }

  bool _readRect() {
    if (!_inRect) {
      if (_queue.length < 12) return false;
      _rectX = _queue.u16(0);
      _rectY = _queue.u16(2);
      _rectWidth = _queue.u16(4);
      _rectHeight = _queue.u16(6);
      _rectEncoding = _queue.i32(8);
      _queue.consume(12);
      if (_rectWidth * _rectHeight > maxPixels) throw tooLarge;
      _inRect = true;
    }
    if (_rectEncoding == RfbProtocol.rawEncoding) {
      final fb = _framebuffer;
      final format = _format;
      if (fb == null || format == null) throw protocolFailure;
      final needed = _rectWidth * _rectHeight * format.bytesPerPixel;
      if (_queue.length < needed) return false;
      _blitRaw(fb, format, _queue, needed);
      _queue.consume(needed);
    } else if (_rectEncoding == RfbProtocol.desktopSizeEncoding) {
      _resize(_rectWidth, _rectHeight);
    } else {
      throw unsupportedEncoding;
    }
    _inRect = false;
    return true;
  }

  void _resize(int width, int height) {
    if (width <= 0 || height <= 0 || width * height > maxPixels) throw tooLarge;
    final fb = _framebuffer;
    if (fb == null) throw protocolFailure;
    fb.resize(width, height);
    _needsFullRefresh = true;
    _emit(RfbResized(width, height));
  }

  void _completeUpdate() {
    final fb = _framebuffer;
    if (fb == null) throw protocolFailure;
    fb.revision++;
    _updated();
    _requestUpdate(incremental: !_needsFullRefresh);
    _needsFullRefresh = false;
  }

  void _requestUpdate({required bool incremental}) {
    final fb = _framebuffer;
    if (fb == null || _stage != _RfbStage.ready) return;
    _outgoing(
      RfbProtocol.framebufferUpdateRequest(
        incremental: incremental,
        x: 0,
        y: 0,
        width: fb.width,
        height: fb.height,
      ),
    );
  }

  bool _readColourMap() {
    if (_queue.length < 6) return false;
    final first = _queue.u16(2);
    final count = _queue.u16(4);
    if (count > 256) throw protocolFailure;
    final needed = 6 + count * 6;
    if (_queue.length < needed) return false;
    final map = _colourMap ??= List.generate(
      256,
      (index) => [index, index, index],
    );
    for (var i = 0; i < count; i++) {
      final at = 6 + i * 6;
      final index = first + i;
      if (index >= 0 && index < map.length) {
        map[index] = [
          _queue.u16(at) >> 8,
          _queue.u16(at + 2) >> 8,
          _queue.u16(at + 4) >> 8,
        ];
      }
    }
    _queue.consume(needed);
    return true;
  }

  bool _readCutText() {
    if (_queue.length < 8) return false;
    final length = _queue.u32(4);
    if (length > 1 << 20) throw protocolFailure;
    if (_queue.length < 8 + length) return false;
    final bytes = _queue.copyRange(8, 8 + length);
    _queue.consume(8 + length);
    _emit(RfbCutText(utf8.decode(bytes, allowMalformed: true)));
    return true;
  }

  void _blitRaw(
    RfbFramebuffer fb,
    RfbPixelFormat format,
    _RfbByteQueue queue,
    int needed,
  ) {
    final bytesPerPixel = format.bytesPerPixel;
    final data = queue.bytes;
    final base = queue.offset;
    for (var row = 0; row < _rectHeight; row++) {
      final y = _rectY + row;
      if (y < 0 || y >= fb.height) continue;
      var source = base + row * _rectWidth * bytesPerPixel;
      var target = (y * fb.width + _rectX) * 4;
      for (var column = 0; column < _rectWidth; column++) {
        final x = _rectX + column;
        if (x >= 0 && x < fb.width) {
          final (red, green, blue) = _pixel(data, source, format);
          fb.pixels[target] = red;
          fb.pixels[target + 1] = green;
          fb.pixels[target + 2] = blue;
          fb.pixels[target + 3] = 255;
        }
        source += bytesPerPixel;
        target += 4;
      }
    }
  }

  (int, int, int) _pixel(Uint8List data, int at, RfbPixelFormat format) {
    int value;
    if (format.bitsPerPixel == 32) {
      value = format.bigEndian
          ? (data[at] << 24) |
                (data[at + 1] << 16) |
                (data[at + 2] << 8) |
                data[at + 3]
          : data[at] |
                (data[at + 1] << 8) |
                (data[at + 2] << 16) |
                (data[at + 3] << 24);
      value &= 0xffffffff;
    } else if (format.bitsPerPixel == 16) {
      value = format.bigEndian
          ? (data[at] << 8) | data[at + 1]
          : data[at] | (data[at + 1] << 8);
    } else {
      final index = data[at];
      if (!format.trueColour) {
        final map = _colourMap;
        if (map == null || index >= map.length) throw protocolFailure;
        final entry = map[index];
        return (entry[0], entry[1], entry[2]);
      }
      value = index;
    }
    int channel(int max, int shift) {
      if (max <= 0) return 0;
      final raw = (value >> shift) & max;
      return max == 255 ? raw : (raw * 255) ~/ max;
    }

    return (
      channel(format.redMax, format.redShift),
      channel(format.greenMax, format.greenShift),
      channel(format.blueMax, format.blueShift),
    );
  }

  void _emit(RfbServerEvent event) {
    if (!_events.isClosed) _events.add(event);
  }
}

enum _RfbStage { version, securityTypes, auth, result, init, ready }

/// A compact growable byte buffer with absolute reads, so a partial message is
/// never copied or consumed until it is complete.
class _RfbByteQueue {
  Uint8List _data = Uint8List(4096);
  int _start = 0;
  int _end = 0;

  int get length => _end - _start;
  Uint8List get bytes => _data;
  int get offset => _start;

  void add(Uint8List chunk) {
    if (_start > 0 && _start == _end) {
      _start = 0;
      _end = 0;
    }
    final needed = length + chunk.length;
    if (_end + chunk.length > _data.length) {
      if (needed <= _data.length) {
        _data.setRange(0, length, _data, _start);
        _start = 0;
        _end = length;
      } else {
        var capacity = _data.isEmpty ? 4096 : _data.length;
        while (capacity < needed) {
          capacity *= 2;
        }
        final bigger = Uint8List(capacity);
        bigger.setRange(0, length, _data, _start);
        _data = bigger;
        _start = 0;
        _end = length;
      }
    }
    _data.setRange(_end, _end + chunk.length, chunk);
    _end += chunk.length;
  }

  void clear() {
    _start = 0;
    _end = 0;
    _data = Uint8List(0);
  }

  void consume(int count) {
    _start += count;
    if (_start >= _end) {
      _start = 0;
      _end = 0;
    } else if (_start > 4096 && _start * 2 >= _end) {
      final remaining = length;
      _data.setRange(0, remaining, _data, _start);
      _start = 0;
      _end = remaining;
    }
  }

  int peek8(int at) => _data[_start + at];

  int u16(int at) => (_data[_start + at] << 8) | _data[_start + at + 1];

  int u32(int at) =>
      (_data[_start + at] << 24) |
      (_data[_start + at + 1] << 16) |
      (_data[_start + at + 2] << 8) |
      _data[_start + at + 3];

  int i32(int at) {
    final value = u32(at);
    return value >= 0x80000000 ? value - 0x100000000 : value;
  }

  Uint8List copyRange(int start, int end) =>
      Uint8List.fromList(_data.sublist(_start + start, _start + end));
}
