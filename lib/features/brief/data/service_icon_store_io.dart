import 'dart:io';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:proxmie/core/utils/logger.dart';

import 'service_icon_store.dart';

ServiceIconStore createServiceIconStore() => FileServiceIconStore();

/// Icons live in the app's support directory, not a cache directory the
/// system may clear: a service link should keep its icon. The store is a tiny
/// personal library — one file per icon the user picked — so nothing is ever
/// deleted behind their back.
class FileServiceIconStore implements ServiceIconStore {
  FileServiceIconStore({Dio? dio, Future<Directory> Function()? directory})
    : _dio = dio ?? _newDio(),
      _directory = directory ?? _supportIcons;

  static const _cdn = 'https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons';

  /// A dashboard icon is tens of kilobytes; anything larger is not an icon.
  static const _maxBytes = 2 * 1024 * 1024;
  static final _validFileSlug = RegExp(r'^[a-z0-9][a-z0-9._-]{0,79}$');
  static final _validRef = RegExp(r'^[a-f0-9]{40}$');
  static const _pngMagic = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];

  final Dio _dio;
  final Future<Directory> Function() _directory;

  static Dio _newDio() => Dio(
    BaseOptions(
      connectTimeout: const Duration(seconds: 8),
      receiveTimeout: const Duration(seconds: 20),
      followRedirects: true,
      maxRedirects: 3,
    ),
  );

  static Future<Directory> _supportIcons() async {
    final support = await getApplicationSupportDirectory();
    return Directory(p.join(support.path, 'service-icons'));
  }

  @override
  Future<Map<String, Uint8List>> scan() async {
    final stored = <String, Uint8List>{};
    try {
      final directory = await _directory();
      if (!await directory.exists()) return stored;
      await for (final entry in directory.list()) {
        if (entry is! File || !entry.path.endsWith('.png')) continue;
        final name = entry.uri.pathSegments.last;
        final slug = name.substring(0, name.length - 4);
        if (!_validFileSlug.hasMatch(slug)) continue;
        final bytes = await entry.readAsBytes();
        if (_isPng(bytes)) stored[slug] = bytes;
      }
    } catch (_) {
      // An unreadable library surfaces as "no icons yet"; links stay intact.
    }
    return stored;
  }

  /// The exact file URLs an icon is fetched from, in order: the pinned
  /// revision, then the project's default branch. jsDelivr resolves GitHub
  /// revisions on demand and a cold edge can answer a pinned path with 404
  /// while the default branch already serves the same file — so one
  /// documented second address follows, never an open-ended search.
  static List<String> iconUrls(String fileSlug, {required String ref}) => [
    '$_cdn@$ref/png/$fileSlug.png',
    '$_cdn/png/$fileSlug.png',
  ];

  @override
  Future<Uint8List?> download(String fileSlug, {required String ref}) async {
    if (!_validFileSlug.hasMatch(fileSlug) || !_validRef.hasMatch(ref)) {
      return null;
    }
    for (final url in iconUrls(fileSlug, ref: ref)) {
      final bytes = await _fetch(url);
      if (bytes == null) continue;
      if (await _store(fileSlug, bytes)) return bytes;
    }
    // Diagnostics only: the URL and slug are public, and nothing about the
    // user's server is involved.
    AppLogger.warning('Service icon unavailable: $fileSlug');
    return null;
  }

  Future<Uint8List?> _fetch(String url) async {
    try {
      final response = await _dio.get<List<int>>(
        url,
        options: Options(responseType: ResponseType.bytes),
      );
      if (response.statusCode != 200) return null;
      final bytes = Uint8List.fromList(response.data ?? const []);
      if (bytes.isEmpty || bytes.length > _maxBytes || !_isPng(bytes)) {
        return null;
      }
      return bytes;
    } catch (_) {
      return null;
    }
  }

  /// Writes the icon beside its final name first, so a torn download never
  /// looks like a stored icon.
  Future<bool> _store(String fileSlug, Uint8List bytes) async {
    File? partial;
    try {
      final directory = await _directory();
      await directory.create(recursive: true);
      final target = File(p.join(directory.path, '$fileSlug.png'));
      partial = File('${target.path}.part');
      await partial.writeAsBytes(bytes, flush: true);
      await partial.rename(target.path);
      return true;
    } catch (_) {
      try {
        await partial?.delete();
      } catch (_) {
        // Nothing left to clean up.
      }
      return false;
    }
  }

  static bool _isPng(Uint8List bytes) {
    if (bytes.length < _pngMagic.length) return false;
    for (var index = 0; index < _pngMagic.length; index++) {
      if (bytes[index] != _pngMagic[index]) return false;
    }
    return true;
  }
}
