import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';

/// A short-lived, resource- and port-bound proxy session. It is obtained for
/// one explicit Open action, used immediately, and never cached.
class ConsoleProxyTicket {
  const ConsoleProxyTicket({
    required this.ticket,
    required this.port,
    this.user,
    this.password,
  });
  final String ticket;
  final int port;

  /// The console server expects the authenticated identity it was created for.
  final String? user;

  /// VM graphical consoles carry a separate RFB password. It stays in memory
  /// and is never rendered, logged or persisted.
  final String? password;
}

abstract final class ConsoleProxyParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The server did not return a complete console session. Reopen the console; nothing was kept from this attempt.',
  );
  static const unsupported = ConnectionFailure(
    ConnectionProblem.unsupported,
    'This server did not allow a console for this sign-in. Proxmox documentation warns that API tokens may not be accepted for consoles; a supported password sign-in inside Proxmie may be required.',
  );

  static String? _text(Object? value, {int max = 8192}) {
    if (value is! String ||
        value.isEmpty ||
        value.length > max ||
        RegExp(r'[\x00-\x1f\x7f]').hasMatch(value)) {
      return null;
    }
    return value;
  }

  static ConsoleProxyTicket parse(Object? data, {required bool graphical}) {
    if (data is! Map) throw invalid;
    final ticket = _text(data['ticket']);
    final port = switch (data['port']) {
      final num n when n == n.roundToDouble() && n >= 1 && n <= 65535 =>
        n.toInt(),
      final String s => int.tryParse(s),
      _ => null,
    };
    if (ticket == null || port == null || port < 1 || port > 65535) {
      throw invalid;
    }
    final user = _text(data['user'], max: 256);
    final password = _text(data['password'], max: 1024);
    if (!graphical && user == null) throw invalid;
    if (graphical && password == null) throw unsupported;
    return ConsoleProxyTicket(
      ticket: ticket,
      port: port,
      user: user,
      password: password,
    );
  }

  /// The documented `vncwebsocket` path. The ticket stays in the transport's
  /// query string and must be redacted from any diagnostic.
  static Uri socketUri({
    required Uri server,
    required GuestKind kind,
    required String node,
    required int guestId,
    required ConsoleProxyTicket ticket,
  }) {
    final apiKind = kind == GuestKind.vm ? 'qemu' : 'lxc';
    return Uri(
      scheme: 'wss',
      host: server.host,
      port: server.port,
      path:
          '/api2/json/nodes/${Uri.encodeComponent(node)}/$apiKind/$guestId/vncwebsocket',
      queryParameters: {'port': '${ticket.port}', 'vncticket': ticket.ticket},
    );
  }
}
