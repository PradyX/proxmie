import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/data/rfb_client.dart';
import 'package:proxmie/features/console/data/rfb_protocol.dart';
import 'package:proxmie/features/console/domain/rfb.dart';

Uint8List u16(int value) =>
    Uint8List.fromList([(value >> 8) & 0xff, value & 0xff]);

Uint8List u32(int value) => Uint8List.fromList([
  (value >> 24) & 0xff,
  (value >> 16) & 0xff,
  (value >> 8) & 0xff,
  value & 0xff,
]);

Uint8List pixelFormat({
  int bitsPerPixel = 32,
  int depth = 24,
  bool bigEndian = false,
  bool trueColour = true,
  int redMax = 255,
  int greenMax = 255,
  int blueMax = 255,
  int redShift = 0,
  int greenShift = 8,
  int blueShift = 16,
}) => Uint8List.fromList([
  bitsPerPixel,
  depth,
  bigEndian ? 1 : 0,
  trueColour ? 1 : 0,
  (redMax >> 8) & 0xff,
  redMax & 0xff,
  (greenMax >> 8) & 0xff,
  greenMax & 0xff,
  (blueMax >> 8) & 0xff,
  blueMax & 0xff,
  redShift,
  greenShift,
  blueShift,
  0,
  0,
  0,
]);

Uint8List serverInit({
  required int width,
  required int height,
  Uint8List? format,
  String name = 'fixture-vm',
}) {
  final nameBytes = utf8.encode(name);
  return Uint8List.fromList([
    ...u16(width),
    ...u16(height),
    ...(format ?? pixelFormat()),
    ...u32(nameBytes.length),
    ...nameBytes,
  ]);
}

Uint8List rect(
  int x,
  int y,
  int width,
  int height,
  int encoding, [
  List<int> extra = const [],
]) => Uint8List.fromList([
  ...u16(x),
  ...u16(y),
  ...u16(width),
  ...u16(height),
  ...u32(encoding & 0xffffffff),
  ...extra,
]);

Uint8List framebufferUpdate(List<Uint8List> rects) => Uint8List.fromList([
  0,
  0,
  ...u16(rects.length),
  for (final r in rects) ...r,
]);

class Harness {
  final outgoing = <Uint8List>[];
  ConnectionFailure? failure;
  bool ready = false;
  int updates = 0;
  RfbClient? client;

  Harness({String? password = 'password'}) {
    client = RfbClient(
      password: password,
      outgoing: outgoing.add,
      ready: () => ready = true,
      failed: (error) => failure = error,
      updated: () => updates++,
    );
    addTearDown(() => client!.dispose());
  }

  void feed(List<int> bytes, {bool split = false}) {
    final data = Uint8List.fromList(bytes);
    if (!split) {
      client!.write(data);
      return;
    }
    for (final byte in data) {
      client!.write(Uint8List.fromList([byte]));
    }
  }

  /// Drives the handshake up to (but not including) ServerInit.
  void handshake({
    Uint8List? format,
    int security = RfbProtocol.vncSecurity,
    int width = 4,
    int height = 2,
  }) {
    feed(utf8.encode('RFB 003.008\n'));
    feed([1, security]);
    if (security == RfbProtocol.vncSecurity) {
      feed(List.generate(16, (index) => index));
    }
    feed(u32(0));
    feed(serverInit(width: width, height: height, format: format));
  }

  Uint8List get sentVersion => outgoing[0];
  Uint8List get securityChoice => outgoing[1];
  Uint8List get authResponse => outgoing[2];
}

void main() {
  test('VNC authentication matches an independent DES reference vector', () {
    // Reference ciphertext generated with LibreSSL: key 0E86CECEEEF64E26 is
    // the bit-reversed "password"; the challenge is 00..FF.
    final challenge = Uint8List.fromList(List.generate(16, (i) => i * 17));
    final response = RfbProtocol.vncResponse('password', challenge);
    expect(response, isNotNull);
    expect(
      response!.map((b) => b.toRadixString(16).padLeft(2, '0')).join(),
      'b7b9c87777661a7a2299733209bfdfce',
    );
  });

  test('a short password is zero-padded and an empty password is refused', () {
    final challenge = Uint8List(16);
    expect(RfbProtocol.vncResponse('', challenge), isNull);
    expect(RfbProtocol.vncResponse(null, challenge), isNull);
    expect(RfbProtocol.vncResponse('p', challenge), isNotNull);
  });

  test('the handshake negotiates VNC auth and completes on ServerInit', () {
    final harness = Harness();
    harness.handshake();
    expect(harness.sentVersion, utf8.encode('RFB 003.008\n'));
    expect(harness.securityChoice, [RfbProtocol.vncSecurity]);
    expect(harness.authResponse, hasLength(16));
    expect(harness.failure, isNull);
    expect(harness.ready, true);
    expect(harness.client!.framebuffer!.width, 4);
    expect(harness.client!.framebuffer!.height, 2);
    // The last two messages advertise Raw/DesktopSize and request the screen.
    expect(harness.outgoing[harness.outgoing.length - 2][0], 2);
    expect(
      harness.outgoing.last,
      RfbProtocol.framebufferUpdateRequest(
        incremental: false,
        x: 0,
        y: 0,
        width: 4,
        height: 2,
      ),
    );
  });

  test('the handshake survives a byte-at-a-time transport', () {
    final harness = Harness();
    harness.feed(utf8.encode('RFB 003.008\n'), split: true);
    harness.feed([1, RfbProtocol.vncSecurity], split: true);
    harness.feed(List.generate(16, (index) => 0), split: true);
    harness.feed(u32(0), split: true);
    harness.feed(serverInit(width: 3, height: 3), split: true);
    expect(harness.ready, true);
    expect(harness.failure, isNull);
  });

  test('an unoffered security type fails honestly instead of guessing', () {
    final harness = Harness();
    harness.feed(utf8.encode('RFB 003.008\n'));
    harness.feed([1, 19]);
    expect(harness.failure, RfbClient.unsupportedSecurity);
    expect(harness.ready, false);
  });

  test('a refused VNC result never becomes a session', () {
    final harness = Harness();
    harness.feed(utf8.encode('RFB 003.008\n'));
    harness.feed([1, RfbProtocol.vncSecurity]);
    harness.feed(List.generate(16, (index) => 0));
    harness.feed(u32(1));
    expect(harness.failure, RfbClient.refused);
    expect(harness.ready, false);
  });

  test('a None-security session still expects the 3.8 SecurityResult', () {
    final harness = Harness(password: null);
    harness.feed(utf8.encode('RFB 003.008\n'));
    harness.feed([1, RfbProtocol.noneSecurity]);
    expect(harness.outgoing.last, [RfbProtocol.noneSecurity]);
    expect(harness.ready, false);
    harness.feed(u32(0));
    harness.feed(serverInit(width: 2, height: 2));
    expect(harness.ready, true);
  });

  test('raw pixels are converted from the server format, not a guess', () {
    // PVE's common layout: 32bpp little-endian with red at shift 16.
    final harness = Harness();
    harness.handshake(
      format: pixelFormat(redShift: 16, greenShift: 8, blueShift: 0),
    );
    harness.feed(
      framebufferUpdate([
        rect(0, 0, 2, 1, RfbProtocol.rawEncoding, [
          0x00, 0x00, 0xff, 0x00, // red
          0x00, 0xff, 0x00, 0x00, // green
        ]),
      ]),
    );
    final pixels = harness.client!.framebuffer!.pixels;
    expect(pixels.sublist(0, 8), [255, 0, 0, 255, 0, 255, 0, 255]);
    expect(harness.updates, 1);
  });

  test('16-bit and big-endian formats decode correctly', () {
    final harness = Harness(password: null);
    harness.handshake(
      security: RfbProtocol.noneSecurity,
      format: pixelFormat(
        bitsPerPixel: 16,
        depth: 16,
        bigEndian: true,
        redMax: 31,
        greenMax: 63,
        blueMax: 31,
        redShift: 11,
        greenShift: 5,
        blueShift: 0,
      ),
    );
    // Pure red in big-endian RGB565 is 0xF800.
    harness.feed(
      framebufferUpdate([
        rect(0, 0, 1, 1, RfbProtocol.rawEncoding, [0xf8, 0x00]),
      ]),
    );
    expect(harness.client!.framebuffer!.pixels.sublist(0, 4), [255, 0, 0, 255]);
  });

  test('an 8-bit colour map is applied to mapped pixels', () {
    final harness = Harness(password: null);
    harness.handshake(
      security: RfbProtocol.noneSecurity,
      format: pixelFormat(
        bitsPerPixel: 8,
        depth: 8,
        trueColour: false,
        redMax: 255,
        greenMax: 255,
        blueMax: 255,
      ),
    );
    // Index 1 becomes pure blue through SetColourMapEntries.
    harness.feed([1, 0, 0, 1, 0, 1, 0x00, 0x00, 0x00, 0x00, 0xff, 0xff]);
    harness.feed(
      framebufferUpdate([
        rect(0, 0, 1, 1, RfbProtocol.rawEncoding, [1]),
      ]),
    );
    expect(harness.client!.framebuffer!.pixels.sublist(0, 4), [0, 0, 255, 255]);
  });

  test('a desktop resize reallocates and asks for a full refresh', () {
    final harness = Harness();
    harness.handshake();
    harness.outgoing.clear();
    harness.feed(
      framebufferUpdate([rect(0, 0, 6, 3, RfbProtocol.desktopSizeEncoding)]),
    );
    expect(harness.client!.framebuffer!.width, 6);
    expect(harness.client!.framebuffer!.height, 3);
    expect(
      harness.outgoing.single,
      RfbProtocol.framebufferUpdateRequest(
        incremental: false,
        x: 0,
        y: 0,
        width: 6,
        height: 3,
      ),
    );
  });

  test('an unadvertised encoding fails honestly', () {
    final harness = Harness();
    harness.handshake();
    harness.feed(framebufferUpdate([rect(0, 0, 1, 1, 5)]));
    expect(harness.failure, RfbClient.unsupportedEncoding);
  });

  test('an unsupported pixel format is refused before any pixels decode', () {
    final harness = Harness();
    harness.feed(utf8.encode('RFB 003.008\n'));
    harness.feed([1, RfbProtocol.noneSecurity]);
    harness.feed(u32(0));
    harness.feed(
      serverInit(
        width: 2,
        height: 2,
        format: pixelFormat(bitsPerPixel: 24, depth: 24),
      ),
    );
    expect(harness.failure, RfbClient.unsupportedFormat);
    expect(harness.ready, false);
  });

  test('an oversized display is refused instead of allocated', () {
    final harness = Harness();
    harness.feed(utf8.encode('RFB 003.008\n'));
    harness.feed([1, RfbProtocol.noneSecurity]);
    harness.feed(u32(0));
    harness.feed(serverInit(width: 4096, height: 3000));
    expect(harness.failure, RfbClient.tooLarge);
  });

  test('bell and remote clipboard messages surface as events', () async {
    final harness = Harness();
    final events = <RfbServerEvent>[];
    harness.client!.events.listen(events.add);
    harness.handshake();
    harness.feed([2]);
    final text = utf8.encode('copied');
    harness.feed([3, 0, 0, 0, ...u32(text.length), ...text]);
    await Future<void>.delayed(Duration.zero);
    expect(events.whereType<RfbBell>(), hasLength(1));
    expect(events.whereType<RfbCutText>().single.text, 'copied');
  });

  test('input messages use the documented RFB wire form', () {
    final harness = Harness();
    harness.handshake();
    harness.outgoing.clear();
    harness.client!.pointer(x: 2, y: 1, buttons: 1);
    harness.client!.key(keysym: RfbKeys.enter, down: true);
    harness.client!.key(keysym: RfbKeys.enter, down: false);
    // A wheel notch carries whatever buttons are currently held...
    harness.client!.scroll(up: true);
    // ...and the released state once the user lets go.
    harness.client!.pointer(x: 2, y: 1, buttons: 0);
    harness.client!.scroll(up: true);
    expect(harness.outgoing[0], [5, 1, 0, 2, 0, 1]);
    expect(harness.outgoing[1], [4, 1, 0, 0, 0, 0, 0xff, 0x0d]);
    expect(harness.outgoing[2], [4, 0, 0, 0, 0, 0, 0xff, 0x0d]);
    expect(harness.outgoing[3], [5, 0x09, 0, 2, 0, 1]);
    expect(harness.outgoing[4], [5, 0x01, 0, 2, 0, 1]);
    expect(harness.outgoing[5], [5, 0, 0, 2, 0, 1]);
    expect(harness.outgoing[6], [5, 0x08, 0, 2, 0, 1]);
    expect(harness.outgoing[7], [5, 0, 0, 2, 0, 1]);
  });

  test('input is refused until the session is ready', () {
    final harness = Harness();
    harness.feed(utf8.encode('RFB 003.008\n'));
    harness.outgoing.clear();
    harness.client!.pointer(x: 0, y: 0, buttons: 1);
    harness.client!.key(keysym: 65, down: true);
    expect(harness.outgoing, isEmpty);
  });
}
