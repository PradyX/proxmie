import 'dart:async';
import 'dart:collection';
import 'dart:typed_data';

import 'package:dio/dio.dart';

import 'catalog_icon_cache.dart';
import 'catalog_parser.dart';

abstract interface class CatalogIconRepository {
  Future<Uint8List?> load(Uri uri);
}

/// Public, constrained icon GETs never share Proxmox clients or credentials.
class PublicCatalogIconRepository implements CatalogIconRepository {
  PublicCatalogIconRepository({required this.cache, Dio? dio})
    : _dio =
          dio ?? Dio(BaseOptions(connectTimeout: const Duration(seconds: 8)));
  final CatalogIconCache cache;
  final Dio _dio;
  final _memory = <Uri, Uint8List>{};
  final _pending = <Uri, Future<Uint8List?>>{};
  final _failed = <Uri, DateTime>{};
  final _waiting = Queue<Completer<void>>();
  final _activeRequests = <CancelToken>{};
  int _active = 0;
  bool _closed = false;

  void close() {
    if (_closed) return;
    _closed = true;
    for (final token in _activeRequests) {
      token.cancel();
    }
    _dio.close(force: true);
  }

  @override
  Future<Uint8List?> load(Uri uri) {
    if (_closed || CatalogParser.iconUrl('$uri') != uri) {
      return Future.value(null);
    }
    final stored = _memory.remove(uri);
    if (stored != null) {
      _memory[uri] = stored;
      return Future.value(stored);
    }
    if (_failed[uri]?.isAfter(DateTime.now()) == true) {
      return Future.value(null);
    }
    return _pending.putIfAbsent(
      uri,
      () => _load(uri).whenComplete(() {
        _pending.remove(uri);
      }),
    );
  }

  Future<Uint8List?> _load(Uri uri) async {
    if (_active >= 4) {
      final slot = Completer<void>();
      _waiting.add(slot);
      await slot.future;
    } else {
      _active++;
    }
    try {
      if (_closed) return null;
      Uint8List? bytes;
      try {
        bytes = await cache.read(uri);
      } catch (_) {
        // Public icon cache failures do not block browsing.
      }
      if (bytes == null || !validRaster(bytes)) {
        final token = CancelToken();
        _activeRequests.add(token);
        try {
          bytes = await _fetch(uri, token).timeout(
            const Duration(seconds: 15),
            onTimeout: () {
              token.cancel();
              return null;
            },
          );
        } finally {
          _activeRequests.remove(token);
        }
        if (bytes != null && !_closed) {
          try {
            await cache.write(uri, bytes);
          } catch (_) {
            // Retain the fetched artwork for this session.
          }
        }
      }
      if (_closed) return null;
      if (bytes == null) {
        if (_failed.length >= 128) _failed.remove(_failed.keys.first);
        _failed[uri] = DateTime.now().add(const Duration(minutes: 5));
      } else {
        _memory[uri] = bytes;
        while (_memory.length > 64) {
          _memory.remove(_memory.keys.first);
        }
        _failed.remove(uri);
      }
      return bytes;
    } catch (_) {
      return null;
    } finally {
      if (_waiting.isNotEmpty) {
        _waiting.removeFirst().complete();
      } else {
        _active--;
      }
    }
  }

  Future<Uint8List?> _fetch(Uri uri, CancelToken token) async {
    try {
      final response = await _dio.get<ResponseBody>(
        '$uri',
        cancelToken: token,
        options: Options(
          responseType: ResponseType.stream,
          followRedirects: false,
          validateStatus: (_) => true,
          sendTimeout: const Duration(seconds: 8),
          receiveTimeout: const Duration(seconds: 10),
          headers: {'Accept': 'image/png, image/webp'},
        ),
      );
      final body = response.data;
      if (body == null) return null;
      final type = (response.headers.value('content-type') ?? '')
          .split(';')
          .first
          .toLowerCase()
          .trim();
      final size = int.tryParse(response.headers.value('content-length') ?? '');
      if (response.statusCode != 200 ||
          !{'image/png', 'image/webp'}.contains(type) ||
          (size != null && size > CatalogIconCache.maxBytes)) {
        await body.stream.listen((_) {}).cancel();
        return null;
      }
      final bytes = BytesBuilder(copy: false);
      await for (final chunk in body.stream) {
        if (bytes.length + chunk.length > CatalogIconCache.maxBytes) {
          token.cancel();
          return null;
        }
        bytes.add(chunk);
      }
      final result = bytes.takeBytes();
      return validRaster(result) ? result : null;
    } catch (_) {
      return null;
    }
  }

  /// Bound both compressed data and image dimensions before Flutter decodes it.
  static bool validRaster(Uint8List bytes) {
    if (bytes.length < 30 || bytes.length > CatalogIconCache.maxBytes) {
      return false;
    }
    final data = ByteData.sublistView(bytes);
    bool dimensions(int w, int h) => w > 0 && h > 0 && w <= 1024 && h <= 1024;
    if (data.getUint32(0) == 0x89504e47 &&
        data.getUint32(4) == 0x0d0a1a0a &&
        data.getUint32(12) == 0x49484452) {
      return dimensions(data.getUint32(16), data.getUint32(20));
    }
    if (data.getUint32(0) != 0x52494646 ||
        data.getUint32(8) != 0x57454250 ||
        data.getUint32(4, Endian.little) + 8 != bytes.length) {
      return false;
    }
    for (var offset = 12; offset + 8 <= bytes.length;) {
      final length = data.getUint32(offset + 4, Endian.little);
      final start = offset + 8;
      if (start + length > bytes.length) return false;
      switch (data.getUint32(offset)) {
        case 0x56503858: // VP8X extended header; reject animation.
          if (length < 10 || (bytes[start] & 2) != 0) return false;
          int uint24(int at) =>
              bytes[at] | bytes[at + 1] << 8 | bytes[at + 2] << 16;
          return dimensions(uint24(start + 4) + 1, uint24(start + 7) + 1);
        case 0x5650384c: // VP8L lossless header.
          if (length < 5 || bytes[start] != 0x2f) return false;
          final bits = data.getUint32(start + 1, Endian.little);
          return dimensions((bits & 0x3fff) + 1, ((bits >> 14) & 0x3fff) + 1);
        case 0x56503820: // VP8 lossy key-frame header.
          if (length < 10 ||
              bytes[start + 3] != 0x9d ||
              bytes[start + 4] != 1 ||
              bytes[start + 5] != 0x2a) {
            return false;
          }
          return dimensions(
            data.getUint16(start + 6, Endian.little) & 0x3fff,
            data.getUint16(start + 8, Endian.little) & 0x3fff,
          );
      }
      offset = start + length + (length & 1);
    }
    return false;
  }
}
