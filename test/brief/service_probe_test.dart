import 'dart:io';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/data/service_probe.dart';

void main() {
  test(
    'native probes inspect headers without credentials or following redirects',
    () async {
      final destination = await HttpServer.bind(
        InternetAddress.loopbackIPv4,
        0,
      );
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      var redirected = 0;
      final requests = <HttpRequest>[];
      destination.listen((request) {
        redirected++;
        request.response.close();
      });
      server.listen((request) {
        requests.add(request);
        request.response.statusCode = 302;
        request.response.headers.set(
          'location',
          'http://127.0.0.1:${destination.port}',
        );
        request.response.close();
      });
      try {
        final endpoint = await createServiceProbe().probe(
          '127.0.0.1',
          server.port,
          CancelToken(),
        );
        expect(endpoint!.verified, true);
        expect(endpoint.scheme, 'http');
        expect(requests.single.method, 'HEAD');
        expect(requests.single.headers.value('authorization'), isNull);
        expect(requests.single.headers.value('cookie'), isNull);
        expect(redirected, 0);
        final cancellation = CancelToken()..cancel();
        expect(
          await createServiceProbe().probe(
            '127.0.0.1',
            server.port,
            cancellation,
          ),
          isNull,
        );
        expect(requests, hasLength(1));
      } finally {
        await server.close(force: true);
        await destination.close(force: true);
      }
    },
  );
}
