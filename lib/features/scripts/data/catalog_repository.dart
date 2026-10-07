import 'dart:async';
import 'dart:convert';

import 'package:dio/dio.dart';

import 'catalog_parser.dart';
import '../domain/script_catalog.dart';

class CatalogResponse {
  const CatalogResponse({
    this.html,
    this.notModified = false,
    this.etag,
    this.lastModified,
  });
  final String? html, etag, lastModified;
  final bool notModified;
}

abstract interface class CatalogRepository {
  Future<CatalogResponse> fetch({
    String? etag,
    String? lastModified,
    required CancelToken cancellation,
  });
}

/// One fixed, public page. This client has no relationship to a user's server
/// client or credentials, and never calls the site's disallowed /api routes.
class PublicCatalogRepository implements CatalogRepository {
  PublicCatalogRepository({Dio? dio})
    : _dio =
          dio ??
          Dio(
            BaseOptions(
              connectTimeout: const Duration(seconds: 8),
              receiveTimeout: const Duration(seconds: 20),
              followRedirects: false,
            ),
          );
  final Dio _dio;
  static const timeout = Duration(seconds: 25);
  void close() => _dio.close(force: true);

  @override
  Future<CatalogResponse> fetch({
    String? etag,
    String? lastModified,
    required CancelToken cancellation,
  }) async {
    try {
      return await _fetch(etag, lastModified, cancellation).timeout(
        timeout,
        onTimeout: () {
          cancellation.cancel();
          throw const CatalogFailure(
            'The catalog did not answer in time. Your saved catalog is still available.',
          );
        },
      );
    } on CatalogFailure {
      rethrow;
    } on DioException catch (error) {
      if (CancelToken.isCancel(error)) {
        throw const CatalogFailure('Catalog refresh was interrupted.');
      }
      throw const CatalogFailure(
        'The catalog could not be reached. Check your internet connection and try again.',
      );
    } catch (_) {
      throw const CatalogFailure(
        'The catalog response could not be read. Your last usable catalog was kept.',
      );
    }
  }

  Future<CatalogResponse> _fetch(
    String? etag,
    String? lastModified,
    CancelToken cancellation,
  ) async {
    final response = await _dio.get<ResponseBody>(
      ScriptCatalog.source.toString(),
      cancelToken: cancellation,
      options: Options(
        responseType: ResponseType.stream,
        followRedirects: false,
        validateStatus: (_) => true,
        headers: {
          'Accept': 'text/html',
          if (CatalogParser.safeValidator(etag) != null) 'If-None-Match': etag,
          if (CatalogParser.safeValidator(lastModified) != null)
            'If-Modified-Since': lastModified,
        },
      ),
    );
    final body = response.data;
    if (body == null) throw CatalogParser.changed;
    final responseEtag = CatalogParser.safeValidator(
      response.headers.value('etag'),
    );
    final responseModified = CatalogParser.safeValidator(
      response.headers.value('last-modified'),
    );
    if (response.statusCode != 200) {
      await body.stream.listen((_) {}).cancel();
      if (response.statusCode == 304) {
        return CatalogResponse(
          notModified: true,
          etag: responseEtag,
          lastModified: responseModified,
        );
      }
      final retry = int.tryParse(response.headers.value('retry-after') ?? '');
      throw CatalogFailure(
        response.statusCode == 429
            ? 'The catalog is limiting requests. Wait before refreshing again.'
            : 'The catalog is temporarily unavailable. Your last usable catalog was kept.',
        retryAfter: retry == null
            ? null
            : Duration(seconds: retry.clamp(30, 86400)),
      );
    }
    if (!(response.headers.value('content-type') ?? '')
        .toLowerCase()
        .startsWith('text/html')) {
      await body.stream.listen((_) {}).cancel();
      throw CatalogParser.changed;
    }
    final length = int.tryParse(response.headers.value('content-length') ?? '');
    if (length != null && length > CatalogParser.maxBytes) {
      await body.stream.listen((_) {}).cancel();
      throw CatalogParser.changed;
    }
    final bytes = <int>[];
    await for (final chunk in body.stream) {
      if (bytes.length + chunk.length > CatalogParser.maxBytes) {
        cancellation.cancel();
        throw CatalogParser.changed;
      }
      bytes.addAll(chunk);
    }
    return CatalogResponse(
      html: utf8.decode(bytes),
      etag: responseEtag,
      lastModified: responseModified,
    );
  }
}
