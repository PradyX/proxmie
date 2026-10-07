import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/presentation/service_icon_badge.dart';
import 'package:proxmie/features/scripts/application/catalog_icons.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_cache.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_cache_io.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_repository.dart';
import 'package:proxmie/features/scripts/presentation/script_icon_badge.dart';

import 'fixtures.dart';

final png = base64Decode(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8'
  'AAAAASUVORK5CYII=',
);
Uri icon(String name) =>
    Uri.parse('https://cdn.jsdelivr.net/gh/selfhst/icons@main/png/$name.png');

class MemoryIcons implements CatalogIconCache {
  final values = <Uri, Uint8List>{};
  int writes = 0;
  bool failWrites = false;
  @override
  Future<Uint8List?> read(Uri uri) async => values[uri];
  @override
  Future<void> write(Uri uri, Uint8List bytes) async {
    if (failWrites) throw const FileSystemException('unwritable');
    writes++;
    values[uri] = bytes;
  }
}

class IconAdapter implements HttpClientAdapter {
  final requests = <RequestOptions>[];
  final fourStarted = Completer<void>();
  Completer<void>? gate;
  int active = 0, maximum = 0;
  ResponseBody Function() response = () => ResponseBody.fromBytes(
    png,
    200,
    headers: {
      'content-type': ['image/png'],
    },
  );
  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    requests.add(options);
    if (requests.length == 4) fourStarted.complete();
    active++;
    if (active > maximum) maximum = active;
    try {
      await gate?.future;
      return response();
    } finally {
      active--;
    }
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  late MemoryIcons cache;
  late IconAdapter adapter;
  late PublicCatalogIconRepository repository;
  setUp(() {
    cache = MemoryIcons();
    adapter = IconAdapter();
    repository = PublicCatalogIconRepository(
      cache: cache,
      dio: Dio()..httpClientAdapter = adapter,
    );
  });
  tearDown(() => repository.close());

  test(
    'icon GET uses no server credentials and caches repeated requests',
    () async {
      expect(await repository.load(icon('adguard')), png);
      expect(await repository.load(icon('adguard')), png);
      expect(adapter.requests.length, 1);
      final request = adapter.requests.single;
      expect(request.method, 'GET');
      expect(request.followRedirects, false);
      expect(request.headers.containsKey('Authorization'), false);
      expect(request.headers.containsKey('Cookie'), false);
      expect(cache.writes, 1);
    },
  );

  test('unapproved URLs never reach the network', () async {
    for (final uri in [
      Uri.parse('https://other.example/icon.png'),
      Uri.parse('http://cdn.jsdelivr.net/gh/selfhst/icons@main/png/icon.png'),
      Uri.parse(
        'https://cdn.jsdelivr.net/gh/selfhst/icons@main/png/icon.png?q=1',
      ),
      Uri.parse('https://cdn.jsdelivr.net/gh/selfhst/icons@main/svg/icon.svg'),
    ]) {
      expect(await repository.load(uri), isNull);
    }
    expect(adapter.requests, isEmpty);
  });

  test('current upstream selfhst links without a revision also load', () async {
    for (final name in ['domain-monitor', 'dokploy']) {
      final uri = Uri.parse(
        'https://cdn.jsdelivr.net/gh/selfhst/icons/png/$name.png',
      );
      expect(await repository.load(uri), png);
    }
    expect(adapter.requests.length, 2);
  });

  test(
    'relaunch uses stored artwork while a corrupt cache is replaced',
    () async {
      cache.values[icon('adguard')] = png;
      expect(await repository.load(icon('adguard')), png);
      expect(adapter.requests, isEmpty);
      cache.values[icon('broken')] = Uint8List(40);
      expect(await repository.load(icon('broken')), png);
      expect(adapter.requests.length, 1);
      expect(cache.values[icon('broken')], png);
    },
  );

  test('a cache write failure still displays the fetched icon', () async {
    cache.failWrites = true;
    expect(await repository.load(icon('adguard')), png);
    expect(await repository.load(icon('adguard')), png);
    expect(adapter.requests.length, 1);
  });

  test(
    'redirects, missing icons and non-image responses fall back without retry loops',
    () async {
      final responses = [
        () => ResponseBody.fromString(
          '',
          302,
          headers: {
            'location': ['https://other.example/icon'],
          },
        ),
        () => ResponseBody.fromString('', 404),
        () => ResponseBody.fromString(
          '<html>error</html>',
          200,
          headers: {
            'content-type': ['text/html'],
          },
        ),
        () => ResponseBody.fromBytes(
          png,
          200,
          headers: {
            'content-type': ['image/png'],
            'content-length': ['${CatalogIconCache.maxBytes + 1}'],
          },
        ),
      ];
      for (var i = 0; i < responses.length; i++) {
        adapter.response = responses[i];
        expect(await repository.load(icon('invalid-$i')), isNull);
        expect(await repository.load(icon('invalid-$i')), isNull);
      }
      expect(adapter.requests.length, responses.length);
      expect(cache.writes, 0);
    },
  );

  test('streamed icon size is bounded without a content length', () async {
    adapter.response = () => ResponseBody(
      Stream.fromIterable([Uint8List(CatalogIconCache.maxBytes), Uint8List(1)]),
      200,
      headers: {
        'content-type': ['image/png'],
      },
    );
    expect(await repository.load(icon('oversized')), isNull);
    expect(adapter.requests.single.cancelToken!.isCancelled, true);
    expect(cache.writes, 0);
  });

  test(
    'duplicate card/detail requests share one download; concurrency is bounded',
    () async {
      adapter.gate = Completer<void>();
      final first = repository.load(icon('adguard'));
      final second = repository.load(icon('adguard'));
      final rest = [
        for (var i = 0; i < 10; i++) repository.load(icon('app-$i')),
      ];
      await adapter.fourStarted.future.timeout(const Duration(seconds: 5));
      expect(adapter.requests.length, 4);
      adapter.gate!.complete();
      expect(await first, png);
      expect(await second, png);
      expect(await Future.wait(rest), everyElement(png));
      expect(adapter.requests.length, 11);
      expect(adapter.maximum, lessThanOrEqualTo(4));
    },
  );

  test(
    'disposing the owner cancels active requests and drains queued icons',
    () async {
      adapter.gate = Completer<void>();
      final pending = [
        for (var i = 0; i < 8; i++) repository.load(icon('app-$i')),
      ];
      await adapter.fourStarted.future.timeout(const Duration(seconds: 5));
      repository.close();
      adapter.gate!.complete();
      expect(await Future.wait(pending), everyElement(isNull));
      expect(cache.writes, 0);
      expect(adapter.requests.length, 4);
    },
  );

  test('image dimensions, raster format and WebP animation are bounded', () {
    expect(PublicCatalogIconRepository.validRaster(png), true);
    final oversized = Uint8List.fromList(png);
    ByteData.sublistView(oversized).setUint32(16, 100000);
    expect(PublicCatalogIconRepository.validRaster(oversized), false);
    final webp = Uint8List(30);
    final data = ByteData.sublistView(webp);
    data.setUint32(0, 0x52494646);
    data.setUint32(4, 22, Endian.little);
    data.setUint32(8, 0x57454250);
    data.setUint32(12, 0x56503858);
    data.setUint32(16, 10, Endian.little);
    expect(PublicCatalogIconRepository.validRaster(webp), true);
    webp[20] = 2;
    expect(PublicCatalogIconRepository.validRaster(webp), false);
    expect(PublicCatalogIconRepository.validRaster(Uint8List(40)), false);
  });

  test(
    'native icon cache is private, bounded and expires disposable artwork',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'proxmie-icon-test-',
      );
      addTearDown(() => directory.delete(recursive: true));
      final store = FileCatalogIconCache(directory: () async => directory);
      final uri = icon('adguard');
      await store.write(uri, png);
      expect(await store.read(uri), png);
      final folder = Directory('${directory.path}/community-scripts/icons-v1');
      final sentinel = File('${folder.path}/keep.txt')
        ..writeAsStringSync('unrelated');
      for (var i = 0; i < CatalogIconCache.maxFiles; i++) {
        final file = File(
          '${folder.path}/${CatalogIconCache.key(icon('old-$i'))}.icon',
        );
        await file.writeAsBytes(png);
        await file.setLastModified(
          DateTime.now().subtract(const Duration(days: 8)),
        );
      }
      expect(await store.read(icon('old-0')), isNull);
      await store.write(uri, png);
      expect(
        folder.listSync().where((f) => f.path.endsWith('.icon')).length,
        CatalogIconCache.maxFiles,
      );
      expect(await sentinel.readAsString(), 'unrelated');
      expect(
        folder.listSync().where((f) => f.path.endsWith('.partial')),
        isEmpty,
      );
    },
  );

  testWidgets(
    'badge renders imported artwork and retains monogram on failure',
    (tester) async {
      final icons = FixtureCatalogIcons()..bytes = png;
      final entry = fixtureCatalog().entry('adguard')!;
      final container = ProviderContainer(
        overrides: [catalogIconRepositoryProvider.overrideWithValue(icons)],
      );
      addTearDown(container.dispose);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: MaterialApp(
            home: Scaffold(body: ScriptIconBadge(entry: entry)),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.byType(Image), findsOneWidget);
      expect(
        tester.widget<ServiceIconBadge>(find.byType(ServiceIconBadge)).bytes,
        png,
      );
      icons.bytes = null;
      container.invalidate(catalogIconProvider(entry.icon!));
      await tester.pumpAndSettle();
      expect(find.text('A'), findsOneWidget);
      expect(find.byType(Image), findsNothing);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    },
  );
}
