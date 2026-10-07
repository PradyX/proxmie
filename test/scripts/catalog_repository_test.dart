import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/data/catalog_repository.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';

import 'fixtures.dart';

class PageAdapter implements HttpClientAdapter {
  ResponseBody response = ResponseBody.fromString(
    fixturePage(),
    200,
    headers: {
      'content-type': ['text/html; charset=utf-8'],
      'etag': ['"upstream-1"'],
    },
  );
  RequestOptions? request;
  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    request = options;
    return response;
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  test(
    'fixed public GET carries validators without credentials or redirects',
    () async {
      final adapter = PageAdapter();
      final repository = PublicCatalogRepository(
        dio: Dio()..httpClientAdapter = adapter,
      );
      addTearDown(repository.close);
      final response = await repository.fetch(
        etag: '"old"',
        lastModified: 'Wed, 07 Oct 2026 12:00:00 GMT',
        cancellation: CancelToken(),
      );
      expect(adapter.request!.uri, ScriptCatalog.source);
      expect(adapter.request!.method, 'GET');
      expect(adapter.request!.followRedirects, false);
      expect(adapter.request!.headers['If-None-Match'], '"old"');
      expect(adapter.request!.headers.containsKey('Authorization'), false);
      expect(adapter.request!.headers.containsKey('Cookie'), false);
      expect(response.etag, '"upstream-1"');
      expect(
        CatalogParser.fromPage(response.html!, catalogTime).scripts.length,
        6,
      );
    },
  );

  test(
    'handles not-modified and rate limit without consuming a page',
    () async {
      final adapter = PageAdapter()
        ..response = ResponseBody.fromString('', 304);
      final repository = PublicCatalogRepository(
        dio: Dio()..httpClientAdapter = adapter,
      );
      addTearDown(repository.close);
      expect(
        (await repository.fetch(cancellation: CancelToken())).notModified,
        true,
      );
      adapter.response = ResponseBody.fromString(
        'busy',
        429,
        headers: {
          'retry-after': ['120'],
        },
      );
      await expectLater(
        repository.fetch(cancellation: CancelToken()),
        throwsA(
          isA<CatalogFailure>().having(
            (f) => f.retryAfter,
            'backoff',
            const Duration(seconds: 120),
          ),
        ),
      );
    },
  );

  test(
    'refuses redirects, JSON endpoints and declared oversized pages',
    () async {
      final adapter = PageAdapter();
      final repository = PublicCatalogRepository(
        dio: Dio()..httpClientAdapter = adapter,
      );
      addTearDown(repository.close);
      for (final response in [
        ResponseBody.fromString(
          '',
          302,
          headers: {
            'location': ['https://other.example/catalog'],
          },
        ),
        ResponseBody.fromString(
          '{}',
          200,
          headers: {
            'content-type': ['application/json'],
          },
        ),
        ResponseBody.fromString(
          '',
          200,
          headers: {
            'content-type': ['text/html'],
            'content-length': ['${CatalogParser.maxBytes + 1}'],
          },
        ),
      ]) {
        adapter.response = response;
        await expectLater(
          repository.fetch(cancellation: CancelToken()),
          throwsA(isA<CatalogFailure>()),
        );
      }
    },
  );

  test('stream ceiling applies even without a content length', () async {
    final adapter = PageAdapter()
      ..response = ResponseBody(
        Stream.fromIterable([Uint8List(CatalogParser.maxBytes), Uint8List(1)]),
        200,
        headers: {
          'content-type': ['text/html'],
        },
      );
    final repository = PublicCatalogRepository(
      dio: Dio()..httpClientAdapter = adapter,
    );
    addTearDown(repository.close);
    final cancellation = CancelToken();
    await expectLater(
      repository.fetch(cancellation: cancellation),
      throwsA(isA<CatalogFailure>()),
    );
    expect(cancellation.isCancelled, true);
  });
}
