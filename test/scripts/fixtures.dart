import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_repository.dart';
import 'package:proxmie/features/scripts/data/catalog_repository.dart';
import 'package:proxmie/features/scripts/data/catalog_store.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';

final catalogTime = DateTime.utc(2026, 10, 7, 12);

class FixtureCatalogIcons implements CatalogIconRepository {
  Uint8List? bytes;
  @override
  Future<Uint8List?> load(Uri uri) async => bytes;
}

Map<String, dynamic> upstreamFixture() =>
    jsonDecode(File('test/scripts/upstream_fixture.json').readAsStringSync())
        as Map<String, dynamic>;

String fixturePage({Map<String, dynamic>? data, bool split = true}) {
  final payload =
      '21:["\$","\$L28",null,{"initData":${jsonEncode(data ?? upstreamFixture())}}]\n';
  final mid = payload.length ~/ 2;
  final chunks = split
      ? [payload.substring(0, mid), payload.substring(mid)]
      : [payload];
  return '<html>${chunks.map((c) => '<script>self.__next_f.push([1,${jsonEncode(c)}])</script>').join()}</html>';
}

ScriptCatalog fixtureCatalog() =>
    CatalogParser.fromPage(fixturePage(), catalogTime, etag: '"catalog-1"');

class MemoryCatalogStore implements CatalogStore {
  String? raw;
  bool failWrites = false;
  int writes = 0;
  @override
  Future<String?> read() async => raw;
  @override
  Future<void> write(String value) async {
    if (failWrites) throw const FormatException();
    writes++;
    raw = value;
  }
}

class FixtureCatalogRepository implements CatalogRepository {
  CatalogResponse? response;
  Object? failure;
  Future<CatalogResponse>? pending;
  int calls = 0;
  String? sentEtag, sentModified;
  CancelToken? cancellation;
  @override
  Future<CatalogResponse> fetch({
    String? etag,
    String? lastModified,
    required CancelToken cancellation,
  }) async {
    calls++;
    sentEtag = etag;
    sentModified = lastModified;
    this.cancellation = cancellation;
    if (failure != null) throw failure!;
    return pending ??
        Future.value(
          response ?? CatalogResponse(html: fixturePage(), etag: '"catalog-2"'),
        );
  }
}

class CatalogPrefStore implements CompanionPrefStore {
  final values = <String, String>{};
  bool failWrites = false, ignoreWrites = false;
  int writes = 0;
  @override
  Future<String?> load(String key) async => values[key];
  @override
  Future<void> save(String key, String value) async {
    if (failWrites) throw const FormatException();
    writes++;
    if (!ignoreWrites) values[key] = value;
  }
}
