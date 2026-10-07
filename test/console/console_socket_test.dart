import 'dart:convert';
import 'dart:io';
import 'package:crypto/crypto.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/data/console_socket_io.dart';

void main() {
  late Directory temporary;
  late SecurityContext context;
  late CertificateDetails certificate;
  late HttpServer server;
  var credentialRequests = 0;
  var destinationRequests = 0;
  final sockets = <WebSocket>[];
  const factory = NativeConsoleSocketFactory();
  setUpAll(() async {
    temporary = await Directory.systemTemp.createTemp('proxmie-console-tls-');
    final result = await Process.run('openssl', [
      'req',
      '-x509',
      '-newkey',
      'rsa:2048',
      '-sha256',
      '-nodes',
      '-keyout',
      '${temporary.path}/key.pem',
      '-out',
      '${temporary.path}/cert.pem',
      '-days',
      '1',
      '-subj',
      '/CN=synthetic-console-fixture',
    ]);
    expect(result.exitCode, 0);
    context = SecurityContext()
      ..useCertificateChain('${temporary.path}/cert.pem')
      ..usePrivateKey('${temporary.path}/key.pem');
    final pem = await File('${temporary.path}/cert.pem').readAsString();
    final pin = sha256
        .convert(
          base64Decode(pem.replaceAll(RegExp(r'-----[^-]+-----|\s'), '')),
        )
        .toString();
    certificate = CertificateDetails(
      fingerprint: pin,
      subject: 'fixture',
      issuer: 'fixture',
      validFrom: DateTime.now().subtract(const Duration(hours: 1)),
      validUntil: DateTime.now().add(const Duration(hours: 1)),
    );
  });
  tearDownAll(() => temporary.delete(recursive: true));
  setUp(() async {
    credentialRequests = destinationRequests = 0;
    server = await HttpServer.bindSecure(
      InternetAddress.loopbackIPv4,
      0,
      context,
    );
    server.listen((request) async {
      if (request.headers.value('Authorization') != null) credentialRequests++;
      if (request.uri.path == '/redirect') {
        request.response.statusCode = 302;
        request.response.headers.set(
          'Location',
          'https://127.0.0.1:${server.port}/console',
        );
        await request.response.close();
        return;
      }
      destinationRequests++;
      if (request.uri.path == '/bad-handshake') {
        request.response.statusCode = 101;
        request.response.headers
          ..set('Connection', 'Upgrade')
          ..set('Upgrade', 'websocket')
          ..set('Sec-WebSocket-Accept', 'invalid');
        await request.response.close();
        return;
      }
      final socket = await WebSocketTransformer.upgrade(
        request,
        protocolSelector: (protocols) => 'binary',
      );
      sockets.add(socket);
      socket.listen((data) => socket.add(data));
    });
  });
  tearDown(() async {
    for (final socket in sockets) {
      await socket.close();
    }
    sockets.clear();
    await server.close(force: true);
  });
  Uri uri(String path) => Uri.parse('wss://127.0.0.1:${server.port}$path');
  const headers = {'Authorization': 'synthetic-only'};

  test('pinned WSS upgrades and exchanges binary frames', () async {
    final socket = await factory.open(
      uri: uri('/console'),
      certificate: certificate,
      headers: headers,
    );
    final incoming = socket.incoming.first;
    socket.send([0, 1, 127, 255]);
    expect(await incoming, [0, 1, 127, 255]);
    await socket.close();
    expect(credentialRequests, 1);
  });
  test(
    'redirect rejects before credentials reach a same-certificate destination',
    () async {
      await expectLater(
        factory.open(
          uri: uri('/redirect'),
          certificate: certificate,
          headers: headers,
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.response,
          ),
        ),
      );
      expect(credentialRequests, 1);
      expect(destinationRequests, 0);
    },
  );
  test(
    'wrong certificate rejects before any HTTP authentication header',
    () async {
      final wrong = CertificateDetails(
        fingerprint: '0' * 64,
        subject: 'fixture',
        issuer: 'fixture',
        validFrom: certificate.validFrom,
        validUntil: certificate.validUntil,
      );
      await expectLater(
        factory.open(
          uri: uri('/console'),
          certificate: wrong,
          headers: headers,
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.certificateChanged,
          ),
        ),
      );
      expect(credentialRequests, 0);
    },
  );
  test('malformed upgrade cannot open a console', () async {
    await expectLater(
      factory.open(
        uri: uri('/bad-handshake'),
        certificate: certificate,
        headers: headers,
      ),
      throwsA(
        isA<ConnectionFailure>().having(
          (e) => e.problem,
          'problem',
          ConnectionProblem.response,
        ),
      ),
    );
  });
  test('insecure and embedded-credential URLs reject before HTTP', () async {
    for (final target in [
      Uri.parse('ws://127.0.0.1:${server.port}/console'),
      Uri.parse('wss://user:synthetic@127.0.0.1:${server.port}/console'),
    ]) {
      await expectLater(
        factory.open(uri: target, certificate: certificate, headers: headers),
        throwsA(isA<ConnectionFailure>()),
      );
    }
    expect(credentialRequests, 0);
  });
}
