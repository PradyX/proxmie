import 'dart:convert';
import 'dart:typed_data';

import 'package:crypto/crypto.dart';

abstract interface class CatalogIconCache {
  Future<Uint8List?> read(Uri uri);
  Future<void> write(Uri uri, Uint8List bytes);

  static const maxBytes = 256 * 1024;
  static const maxFiles = 128;
  static const lifetime = Duration(days: 7);
  static String key(Uri uri) => sha256.convert(utf8.encode('$uri')).toString();
}
