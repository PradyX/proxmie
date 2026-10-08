import 'dart:async';
import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import 'package:dio/dio.dart';

import '../../companion/domain/server_address.dart';
import '../../connections/domain/live_connection.dart';
import '../../console/data/console_framing.dart';
import '../../console/data/console_proxy_parser.dart';
import '../../console/data/console_socket.dart';

/// Separate from guest consoles and API-token transport capabilities.
abstract interface class NodeShellTransport {
  Future<Object?> nodeShellProxy(
    ServerAddress address,
    RequestAuthentication authentication,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  });
}

abstract interface class InstallationShell {
  Future<String> run(String script);
  Future<void> close();
}

/// Short-lived root@pam termproxy. No transcript, prompt matching, credentials,
/// or replay. Only a unique structured result frame leaves this boundary.
class NodeShell implements InstallationShell {
  NodeShell._(this._socket);
  final ConsoleSocket _socket;
  StreamSubscription<Uint8List>? _subscription;
  Timer? _keepAlive;
  final _connected = Completer<void>();
  Completer<String>? _result;
  String? _marker;
  String _buffer = '';
  final List<int> _handshake = [];
  bool _ready = false, _closed = false, _running = false, _broken = false;
  static const failure = ConnectionFailure(
    ConnectionProblem.unreachable,
    'The internal node shell was interrupted or returned an invalid result. Any submitted installation may still be running. Check its record; nothing is resent.',
  );
  static String nonce() => List.generate(
    16,
    (_) => Random.secure().nextInt(256),
  ).map((v) => v.toRadixString(16).padLeft(2, '0')).join();

  static Future<NodeShell> open({
    required NodeShellTransport transport,
    required ConsoleSocketFactory sockets,
    required ConnectionVerification verification,
    required RequestAuthentication authentication,
    required String node,
  }) async {
    if (authentication is! TicketAuthentication ||
        authentication.id != 'root@pam') {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'Installation needs a root@pam password sign-in inside Proxmie. API tokens cannot provide this node shell.',
      );
    }
    final proxy = ConsoleProxyParser.parse(
      await transport.nodeShellProxy(
        ServerAddress.parse(verification.activeUrl),
        authentication,
        verification.certificate,
        CancelToken(),
        node: node,
      ),
      graphical: false,
    );
    if (proxy.user != 'root@pam') throw ConsoleProxyParser.unsupported;
    final server = Uri.parse(verification.activeUrl);
    final socket = await sockets.open(
      uri: Uri(
        scheme: 'wss',
        host: server.host,
        port: server.port,
        path: '/api2/json/nodes/${Uri.encodeComponent(node)}/vncwebsocket',
        queryParameters: {'port': '${proxy.port}', 'vncticket': proxy.ticket},
      ),
      certificate: verification.certificate,
      headers: {
        ...authentication.headersFor('GET'),
        'Origin': verification.activeUrl,
      },
    );
    final shell = NodeShell._(socket);
    shell._subscription = socket.incoming.listen(
      shell._frame,
      onError: (Object _) => shell._fail(),
      onDone: shell._fail,
    );
    socket.send(ConsoleFraming.login(proxy.user!, proxy.ticket));
    try {
      await shell._connected.future.timeout(const Duration(seconds: 15));
      // Disable echo before sending any reviewed script. The marker is a
      // protocol delimiter, not a shell-prompt or screen-content heuristic.
      final marker = 'PROXMIE_READY_${nonce()}';
      shell._marker = marker;
      shell._result = Completer<String>();
      socket.send(ConsoleFraming.input("stty -echo; printf '\\n$marker\\n'\n"));
      await shell._result!.future.timeout(const Duration(seconds: 15));
      shell._keepAlive = Timer.periodic(
        const Duration(seconds: 30),
        (_) => socket.send(ConsoleFraming.keepAlive),
      );
      return shell;
    } catch (error) {
      await shell.close();
      throw error is ConnectionFailure ? error : failure;
    }
  }

  void _frame(Uint8List bytes) {
    if (_closed) return;
    if (!_ready) {
      _handshake.addAll(bytes);
      if (_handshake.length < 2) return;
      final parsed = ConsoleFraming.handshake(Uint8List.fromList(_handshake));
      _handshake.clear();
      if (!parsed.connected) {
        _fail();
        return;
      }
      _ready = true;
      _connected.complete();
      bytes = parsed.rest;
    }
    _buffer += utf8.decode(bytes, allowMalformed: true);
    if (_buffer.length > 64 * 1024) {
      _fail();
      return;
    }
    final marker = _marker;
    if (marker == null || _result == null || _result!.isCompleted) return;
    final expression = marker.startsWith('PROXMIE_READY_')
        ? RegExp('(?:^|\\n)${RegExp.escape(marker)}\\r?\\n')
        : RegExp(
            '(?:^|\\n)${RegExp.escape(marker)}:([0-9]{1,3}):([A-Za-z0-9+/=]*)\\r?\\n',
          );
    final match = expression.firstMatch(_buffer);
    if (match == null) return;
    _buffer = '';
    if (marker.startsWith('PROXMIE_READY_')) {
      _result!.complete('');
    } else {
      try {
        if (match.group(1) != '0') throw failure;
        final output = utf8.decode(base64Decode(match.group(2)!));
        if (output.length > 16 * 1024) throw failure;
        _result!.complete(output);
      } catch (_) {
        _result!.completeError(failure);
      }
    }
  }

  void _fail() {
    _broken = true;
    if (!_connected.isCompleted) _connected.completeError(failure);
    if (_result != null && !_result!.isCompleted) {
      _result!.completeError(failure);
    }
  }

  @override
  Future<String> run(String script) async {
    if (_closed || _broken || _running || script.length > 128 * 1024) {
      throw failure;
    }
    _running = true;
    _buffer = '';
    final nonceValue = nonce();
    _marker = 'PROXMIE_RESULT_$nonceValue';
    _result = Completer<String>();
    final encoded = base64Encode(utf8.encode(script));
    // Each input line is below the terminal canonical-line ceiling. Never
    // place a long base64 upload into a single interactive command line.
    final lines = <String>[];
    for (var i = 0; i < encoded.length; i += 768) {
      lines.add(encoded.substring(i, min(i + 768, encoded.length)));
    }
    final delimiter = 'PROXMIE_SCRIPT_$nonceValue';
    final command =
        "__proxmie_out=\$(base64 --decode <<'$delimiter' | bash 2>/dev/null\n${lines.join('\n')}\n$delimiter\n)\n"
        "__proxmie_rc=\$?; printf '\\n$_marker:%s:%s\\n' \"\$__proxmie_rc\" \"\$(printf '%s' \"\$__proxmie_out\" | base64 | tr -d '\\r\\n')\"; unset __proxmie_out __proxmie_rc\n";
    try {
      final results = await Future.wait<String>([
        _result!.future.timeout(const Duration(seconds: 45)),
        _sendLines(command),
      ], eagerError: true);
      return results.first;
    } catch (_) {
      throw failure;
    } finally {
      _running = false;
    }
  }

  Future<String> _sendLines(String command) async {
    for (final line in command.split('\n')) {
      if (_closed || _broken) throw failure;
      _socket.send(ConsoleFraming.input('$line\n'));
      // Give the pseudo-terminal time to drain each short input line.
      await Future<void>.delayed(const Duration(milliseconds: 10));
    }
    return '';
  }

  @override
  Future<void> close() async {
    if (_closed) return;
    _closed = true;
    _keepAlive?.cancel();
    _fail();
    await _subscription?.cancel();
    await _socket.close();
    _buffer = '';
  }
}
