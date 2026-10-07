import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';
import 'package:crypto/crypto.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';

/// A bounded byte bridge. It exposes only what the renderer needs: incoming
/// frames and a one-way send. It never reveals the ticket or the URL.
abstract interface class ConsoleSocket {
  Stream<Uint8List> get incoming;
  void send(List<int> bytes);

  /// Completes when the socket has closed or failed. `null` means a clean
  /// close; a failure keeps only a safe message.
  Future<ConnectionFailure?> get done;

  Future<void> close();
}

abstract interface class ConsoleSocketFactory {
  Future<ConsoleSocket> open({
    required Uri uri,
    required CertificateDetails certificate,
    required Map<String, String> headers,
  });
}

ConsoleSocketFactory createConsoleSocketFactory() =>
    const NativeConsoleSocketFactory();

/// The console channel is verified against the exact leaf certificate that
/// belongs to the active connection before any console bytes are exchanged.
/// The proxy's returned `cert` is never allowed to replace this pin.
class NativeConsoleSocketFactory implements ConsoleSocketFactory {
  const NativeConsoleSocketFactory();
  static const timeout = Duration(seconds: 15);

  @override
  Future<ConsoleSocket> open({
    required Uri uri,
    required CertificateDetails certificate,
    required Map<String, String> headers,
  }) async {
    if (uri.scheme != 'wss' || uri.userInfo.isNotEmpty || uri.hasFragment) {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Console sessions require a secure WebSocket.',
      );
    }
    final host = uri.host;
    final client = HttpClient(
      context: SecurityContext(withTrustedRoots: false),
    );
    client.badCertificateCallback = (cert, peerHost, port) =>
        peerHost == host &&
        port == uri.port &&
        sha256.convert(cert.der).toString() == certificate.fingerprint &&
        !DateTime.now().isBefore(cert.startValidity) &&
        DateTime.now().isBefore(cert.endValidity);
    WebSocket socket;
    try {
      socket = await _upgrade(client, uri, headers).timeout(timeout);
    } on TimeoutException {
      client.close(force: true);
      throw const ConnectionFailure(
        ConnectionProblem.unreachable,
        'The console did not answer in time. Check the server and try again.',
      );
    } on HandshakeException {
      client.close(force: true);
      throw const ConnectionFailure(
        ConnectionProblem.certificateChanged,
        'The console endpoint could not be verified against this connection’s certificate. No console session was opened.',
      );
    } on SocketException {
      client.close(force: true);
      throw const ConnectionFailure(
        ConnectionProblem.unreachable,
        'The console could not be reached. Check your network and server, then retry.',
      );
    } on WebSocketException {
      client.close(force: true);
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The server refused this console session. Reopen the console; nothing was kept from this attempt.',
      );
    } on HttpException {
      client.close(force: true);
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The server refused this console session. Reopen the console; nothing was kept from this attempt.',
      );
    }
    return _NativeConsoleSocket(socket, client);
  }

  /// The SDK WebSocket.connect helper follows redirects. Use an explicit
  /// upgrade so neither authentication headers nor a query ticket can move to
  /// another endpoint, even if that endpoint presents the same certificate.
  Future<WebSocket> _upgrade(
    HttpClient client,
    Uri uri,
    Map<String, String> headers,
  ) async {
    final request = await client.getUrl(uri.replace(scheme: 'https'));
    request.followRedirects = false;
    final random = Random.secure();
    final nonce = base64Encode(List.generate(16, (_) => random.nextInt(256)));
    headers.forEach((name, value) => request.headers.set(name, value));
    request.headers
      ..set(HttpHeaders.connectionHeader, 'Upgrade')
      ..set(HttpHeaders.upgradeHeader, 'websocket')
      ..set('Sec-WebSocket-Key', nonce)
      ..set('Sec-WebSocket-Version', '13')
      ..set('Sec-WebSocket-Protocol', 'binary');
    final response = await request.close();
    final expected = base64Encode(
      sha1
          .convert(
            utf8.encode(
              '$nonce'
              '258EAFA5-E914-47DA-95CA-C5AB0DC85B11',
            ),
          )
          .bytes,
    );
    final protocol = response.headers.value('Sec-WebSocket-Protocol');
    final valid =
        response.statusCode == HttpStatus.switchingProtocols &&
        response.headers.value(HttpHeaders.upgradeHeader)?.toLowerCase() ==
            'websocket' &&
        (response.headers[HttpHeaders.connectionHeader] ?? [])
            .expand((h) => h.toLowerCase().split(','))
            .any((h) => h.trim() == 'upgrade') &&
        response.headers.value('Sec-WebSocket-Accept') == expected &&
        (protocol == null || protocol == 'binary') &&
        response.headers.value('Sec-WebSocket-Extensions') == null;
    if (!valid) throw WebSocketException('Invalid console upgrade');
    final socket = await response.detachSocket();
    return WebSocket.fromUpgradedSocket(
      socket,
      serverSide: false,
      protocol: protocol,
    );
  }
}

class _NativeConsoleSocket implements ConsoleSocket {
  _NativeConsoleSocket(this._socket, this._client) {
    _subscription = _socket.listen(
      (frame) {
        if (frame is String) {
          _incoming.add(Uint8List.fromList(utf8.encode(frame)));
        } else if (frame is List<int>) {
          _incoming.add(Uint8List.fromList(frame));
        }
      },
      onError: (Object _) => _finish(
        const ConnectionFailure(
          ConnectionProblem.unreachable,
          'The console connection was interrupted. Reopen it to continue; nothing was resent.',
        ),
      ),
      onDone: () => _finish(null),
      cancelOnError: true,
    );
  }
  final WebSocket _socket;
  final HttpClient _client;
  final _incoming = StreamController<Uint8List>();
  final _done = Completer<ConnectionFailure?>();
  StreamSubscription<dynamic>? _subscription;
  bool _closed = false;

  void _finish(ConnectionFailure? failure) {
    if (_closed) return;
    _closed = true;
    if (!_incoming.isClosed) _incoming.close();
    if (!_done.isCompleted) _done.complete(failure);
    _client.close(force: true);
  }

  @override
  Stream<Uint8List> get incoming => _incoming.stream;

  @override
  Future<ConnectionFailure?> get done => _done.future;

  @override
  void send(List<int> bytes) {
    if (_closed) return;
    _socket.add(bytes);
  }

  @override
  Future<void> close() async {
    if (_closed) return;
    try {
      await _socket.close();
    } catch (_) {
      // Closing an already-broken socket is not an error the user can act on.
    }
    await _subscription?.cancel();
    _finish(null);
  }
}
