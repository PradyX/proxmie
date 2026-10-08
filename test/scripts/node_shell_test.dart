import 'dart:convert';
import 'dart:io';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';

import '../connections/helpers.dart';
import '../console/console_session_test.dart' show ScriptedSocketFactory;

class FixtureNodeProxy implements NodeShellTransport {
  int requests = 0;
  @override
  Future<Object?> nodeShellProxy(
    ServerAddress a,
    RequestAuthentication t,
    CertificateDetails c,
    CancelToken x, {
    required String node,
  }) async {
    requests++;
    return {'ticket': 'PVEVNC:synthetic', 'user': 'root@pam', 'port': 5900};
  }
}

void main() {
  final verification = ConnectionVerification(
    version: '9.2.3',
    release: '9.2',
    permissions: const {},
    checkedAt: DateTime.now(),
    activeUrl: 'https://primary.example:8006',
    certificate: fixtureCertificate,
  );
  test('node shell rejects API-token identity before proxy creation', () async {
    final transport = FixtureNodeProxy();
    await expectLater(
      NodeShell.open(
        transport: transport,
        sockets: ScriptedSocketFactory(),
        verification: verification,
        authentication: fixtureToken(),
        node: 'alpha',
      ),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.requests, 0);
  });
  test(
    'split handshake, echo barrier and exact structured result; no prompt matching',
    () async {
      final transport = FixtureNodeProxy(), sockets = ScriptedSocketFactory();
      final pending = NodeShell.open(
        transport: transport,
        sockets: sockets,
        verification: verification,
        authentication: fixtureTicket('root@pam'),
        node: 'alpha',
      );
      await Future<void>.delayed(Duration.zero);
      final socket = sockets.socket!;
      expect(utf8.decode(socket.sent.single), 'root@pam:PVEVNC:synthetic\n');
      socket.push(utf8.encode('O'));
      socket.push(utf8.encode('KUntrusted motd\r\nroot prompt '));
      await Future<void>.delayed(Duration.zero);
      final ready = RegExp(
        r'PROXMIE_READY_[a-f0-9]+',
      ).firstMatch(utf8.decode(socket.sent.last))!.group(0)!;
      socket.push(utf8.encode('\r\n$ready\r\n'));
      final shell = await pending;
      expect(sockets.uri!.path, '/api2/json/nodes/alpha/vncwebsocket');
      expect(sockets.certificate, fixtureCertificate);
      final result = shell.run(
        'printf \'{"ok":true}\'\n${'# safe fixture\n' * 500}',
      );
      await Future<void>.delayed(const Duration(seconds: 1));
      final input = socket.sent.skip(2).map(utf8.decode).toList();
      final command = input
          .map((frame) => frame.substring(frame.indexOf(':', 2) + 1))
          .join();
      expect(command.split('\n').every((s) => s.length < 4096), true);
      final marker = RegExp(
        r'PROXMIE_RESULT_[a-f0-9]+',
      ).firstMatch(command)!.group(0)!;
      final executed = await Process.run('/bin/bash', ['-c', command]);
      expect(executed.exitCode, 0, reason: '${executed.stderr}');
      expect(
        '${executed.stdout}',
        contains('$marker:0:${base64Encode(utf8.encode('{"ok":true}'))}'),
      );
      socket.push(utf8.encode('\r\nPROXMIE_RESULT_wrong:0:e30=\r\n'));
      final frame =
          '\r\n$marker:0:${base64Encode(utf8.encode('{"ok":true}'))}\r\n';
      socket.push(utf8.encode(frame.substring(0, 10)));
      socket.push(utf8.encode(frame.substring(10)));
      expect(await result, '{"ok":true}');
      final interrupted = shell.run('printf fixture');
      socket.end();
      await expectLater(interrupted, throwsA(isA<ConnectionFailure>()));
      await shell.close();
      expect(socket.closed, true);
    },
  );
}
