import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/data/service_icon_store_io.dart';
import 'package:proxmie/features/brief/domain/service_address.dart';
import 'package:proxmie/features/brief/domain/service_icon.dart';

const ref = '0123456789abcdef0123456789abcdef01234567';

final pngBytes = Uint8List.fromList([
  0x89,
  0x50,
  0x4e,
  0x47,
  0x0d,
  0x0a,
  0x1a,
  0x0a,
  0x00,
  0x01,
]);

String catalogJson(List<Object?> icons) =>
    jsonEncode({'schemaVersion': 1, 'ref': ref, 'icons': icons});

/// Answers every request with [body], recording the URL. The pinned revision
/// can be made to fail on its own, so the documented second address is
/// exercised the way a cold jsDelivr edge behaves.
class _RecordingAdapter implements HttpClientAdapter {
  _RecordingAdapter(
    this.body, {
    this.pinnedStatus = 200,
    this.defaultStatus = 200,
  });
  final List<int> body;
  final int pinnedStatus;
  final int defaultStatus;
  final List<String> requested = [];

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    final url = options.uri.toString();
    requested.add(url);
    final status = url.contains('@') ? pinnedStatus : defaultStatus;
    return ResponseBody.fromBytes(
      status == 200 ? body : utf8.encode('not found'),
      status,
    );
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  group('service icon catalog', () {
    test('parses and drops entries it cannot download', () {
      final catalog = ServiceIconCatalog.fromJsonString(
        catalogJson([
          {'s': 'jellyfin'},
          {'s': 'Plex Media Server'},
          {
            's': 'plex',
            'a': ['Plex Media Server'],
            'l': 'plex-light',
          },
          {'s': 'proxmox', 'd': '../escape', 'l': 'proxmox-light'},
          {'s': ''},
          'nope',
        ]),
      );
      expect(catalog, isNotNull);
      expect(catalog!.length, 3);
      expect(catalog['plex']!.aliases, ['Plex Media Server']);
      expect(catalog['plex']!.light, 'plex-light');
      // A variant the app could not build a CDN path from is ignored.
      expect(catalog['proxmox']!.dark, isNull);
      expect(catalog['proxmox']!.fileSlug(ServiceIconVariant.dark), 'proxmox');
    });

    test('rejects payloads that are not this schema', () {
      for (final raw in [
        'not json',
        '{"schemaVersion":2,"ref":"$ref","icons":[{"s":"plex"}]}',
        '{"schemaVersion":1,"ref":"main","icons":[{"s":"plex"}]}',
        '{"schemaVersion":1,"ref":"$ref","icons":[]}',
      ]) {
        expect(ServiceIconCatalog.fromJsonString(raw), isNull, reason: raw);
      }
    });

    test('ranks exact names first and shortens ties by the canonical slug', () {
      final catalog = ServiceIconCatalog.fromJsonString(
        catalogJson([
          {'s': 'plex-requests'},
          {'s': 'plex', 'l': 'plex-light'},
          {
            's': 'home-assistant',
            'a': ['Home Assistant OS'],
          },
          {'s': 'jellyfin'},
          {'s': 'jellyseerr'},
        ]),
      )!;

      expect(catalog.search('Plex').first.slug, 'plex');
      expect(catalog.search('plex requests').first.slug, 'plex-requests');
      expect(catalog.search('Home Assistant').first.slug, 'home-assistant');
      expect(catalog.search('jellyfin').first.slug, 'jellyfin');
      // Substring matches still surface, behind prefix matches.
      expect(catalog.search('seerr').map((icon) => icon.slug), ['jellyseerr']);
      expect(catalog.search('').isEmpty, isTrue);
      expect(catalog.search('nothing-like-this').isEmpty, isTrue);
    });

    test('exactMatch only fires on the whole name', () {
      final catalog = ServiceIconCatalog.fromJsonString(
        catalogJson([
          {'s': 'jellyfin'},
          {'s': 'jellyseerr'},
        ]),
      )!;
      expect(catalog.exactMatch('jellyfin')!.slug, 'jellyfin');
      expect(catalog.exactMatch('  Jellyfin '), isNotNull);
      expect(catalog.exactMatch('jelly'), isNull);
      expect(catalog.exactMatch('jellyfi'), isNull);
    });

    test('prefers the artwork drawn for the surface, never the wrong one', () {
      const both = ServiceIconEntry(
        slug: 'plex',
        dark: 'plex-dark',
        light: 'plex-light',
      );
      const lightOnly = ServiceIconEntry(slug: 'medium', light: 'medium-light');
      const plain = ServiceIconEntry(slug: 'jellyfin');

      expect(both.preferredVariant(darkSurface: true), ServiceIconVariant.dark);
      expect(
        both.preferredVariant(darkSurface: false),
        ServiceIconVariant.light,
      );
      expect(both.fileSlug(ServiceIconVariant.base), 'plex');
      expect(both.fileSlug(ServiceIconVariant.dark), 'plex-dark');
      // A single-variant icon keeps its own background rather than being
      // drawn on a surface it was not made for.
      expect(
        lightOnly.preferredVariant(darkSurface: true),
        ServiceIconVariant.light,
      );
      expect(
        plain.preferredVariant(darkSurface: true),
        ServiceIconVariant.base,
      );
      expect(plain.fileSlug(ServiceIconVariant.light), 'jellyfin');
    });

    test('titles read like service names', () {
      expect(serviceIconTitle('home-assistant'), 'Home Assistant');
      expect(serviceIconTitle('1panel'), '1panel');
      expect(serviceIconTitle('1337x'), '1337x');
      expect(serviceIconTitle('actual_budget'), 'Actual Budget');
    });
  });

  group('bundled catalog asset', () {
    test('is the real dashboardicons.com index', () {
      final raw = File('assets/service_icons.json').readAsStringSync();
      final catalog = ServiceIconCatalog.fromJsonString(raw);
      expect(catalog, isNotNull);
      expect(catalog!.ref, matches(RegExp(r'^[a-f0-9]{40}$')));
      expect(catalog.length, greaterThan(3000));
      for (final slug in ['jellyfin', 'plex', 'proxmox', 'home-assistant']) {
        expect(catalog[slug], isNotNull, reason: slug);
      }
      expect(catalog['plex']!.light, 'plex-light');
      expect(catalog.search('jellyfin').first.slug, 'jellyfin');
    });
  });

  group('service address', () {
    test('takes its defaults from the connection address', () {
      final address = ServiceAddress.fromUrl('https://192.168.1.7:8006')!;
      expect(address.scheme, 'https');
      expect(address.location, '192.168.1.7');
      expect(address.port, '8006');
      expect(address.copyWith(port: '8096').url, 'https://192.168.1.7:8096');
      expect(address.copyWith(port: '').url, 'https://192.168.1.7');
    });

    test('swaps the connection host\'s first word for a service name', () {
      expect(
        ServiceAddress.hostPrefix('proxmox.tailnet.ts.net'),
        'proxmox',
      );
      expect(
        ServiceAddress.withHostPrefix(
          'proxmox.tailnet.ts.net',
          'jellyfin',
        ),
        'jellyfin.tailnet.ts.net',
      );
      // A path for a reverse proxy stays where it was.
      expect(
        ServiceAddress.withHostPrefix('proxy.example/jellyfin', 'media'),
        'media.example/jellyfin',
      );
      // IP literals and bare names have no word to stand in for.
      expect(ServiceAddress.hostPrefix('192.168.1.7'), isNull);
      expect(ServiceAddress.hostPrefix('[fd7a:115c:a1e0::1]'), isNull);
      expect(ServiceAddress.hostPrefix('localhost'), isNull);
      expect(ServiceAddress.withHostPrefix('192.168.1.7', 'jellyfin'), isNull);
    });

    test('turns a typed name into one DNS label', () {
      expect(ServiceAddress.hostLabelFromName('Jellyfin'), 'jellyfin');
      expect(
        ServiceAddress.hostLabelFromName('Home Assistant'),
        'home-assistant',
      );
      expect(ServiceAddress.hostLabelFromName('  Plex!!  '), 'plex');
      expect(ServiceAddress.hostLabelFromName('--'), isNull);
      expect(ServiceAddress.hostLabelFromName(''), isNull);
    });

    test('keeps IPv6 hosts bracketed and paths for reverse proxies', () {
      expect(
        ServiceAddress.fromUrl('https://[fd7a:115c:a1e0::1]:8006')!.location,
        '[fd7a:115c:a1e0::1]',
      );
      expect(
        ServiceAddress.fromUrl('https://proxy.example/jellyfin')!.location,
        'proxy.example/jellyfin',
      );
      expect(
        ServiceAddress.fromUrl('https://proxy.example/jellyfin')!.url,
        'https://proxy.example/jellyfin',
      );
      // A port pasted in a full URL wins over wherever it sat in the text.
      final pasted = ServiceAddress.fromUrl('http://media.lan:8096/web')!;
      expect(pasted.scheme, 'http');
      expect(pasted.url, 'http://media.lan:8096/web');
    });

    test('refuses to build a URL the app would have to guess around', () {
      for (final (scheme, location, port) in [
        ('ftp', 'media.lan', ''),
        ('https', '', ''),
        ('https', 'media.lan', '0'),
        ('https', 'media.lan', '65536'),
        ('https', 'media.lan', '80 x'),
        ('https', 'media lan', ''),
        ('https', 'localhost', ''),
      ]) {
        expect(
          ServiceAddress(scheme: scheme, location: location, port: port).url,
          isNull,
          reason: '$scheme $location $port',
        );
      }
      expect(ServiceAddress.fromUrl('media.lan:8096'), isNull);
    });
  });

  group('service icon store', () {
    late Directory directory;

    setUp(() async {
      directory = await Directory.systemTemp.createTemp('proxmie-icons');
    });

    tearDown(() async {
      if (await directory.exists()) await directory.delete(recursive: true);
    });

    FileServiceIconStore storeFor(_RecordingAdapter adapter) =>
        FileServiceIconStore(
          dio: Dio(BaseOptions())..httpClientAdapter = adapter,
          directory: () async => directory,
        );

    test(
      'takes the revision after the repository name, not after the path',
      () {
        // Regression guard: `…/dashboard-icons/png@<ref>/…` is a 404 — the
        // revision belongs to the repository.
        expect(FileServiceIconStore.iconUrls('jellyfin', ref: ref), [
          'https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@$ref/png'
              '/jellyfin.png',
          'https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons/png'
              '/jellyfin.png',
        ]);
      },
    );

    test('stores a downloaded icon and finds it again', () async {
      final adapter = _RecordingAdapter(pngBytes);
      final store = storeFor(adapter);
      final bytes = await store.download('jellyfin', ref: ref);
      expect(bytes, pngBytes);
      expect(adapter.requested, [
        'https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@$ref/png'
            '/jellyfin.png',
      ]);
      expect(await store.scan(), {'jellyfin': pngBytes});

      // A second store over the same directory reads what the first wrote.
      final reopened = storeFor(_RecordingAdapter(pngBytes));
      expect(await reopened.scan(), {'jellyfin': pngBytes});
    });

    test('never stores a response that is not a PNG', () async {
      final store = storeFor(_RecordingAdapter(utf8.encode('not an image')));
      expect(await store.download('jellyfin', ref: ref), isNull);
      expect(await store.scan(), isEmpty);
      expect(
        Directory(directory.path).listSync().whereType<File>(),
        isEmpty,
        reason: 'a failed download must not leave a file behind',
      );
    });

    test('refuses slugs and revisions it would have to trust', () async {
      final adapter = _RecordingAdapter(pngBytes);
      final store = storeFor(adapter);
      expect(await store.download('../escape', ref: ref), isNull);
      expect(await store.download('jellyfin', ref: 'main'), isNull);
      expect(adapter.requested, isEmpty);
    });

    test(
      'falls back to the default branch when the revision is cold',
      () async {
        final adapter = _RecordingAdapter(pngBytes, pinnedStatus: 404);
        final store = storeFor(adapter);
        expect(await store.download('jellyfin', ref: ref), pngBytes);
        expect(adapter.requested, [
          'https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@$ref/png'
              '/jellyfin.png',
          'https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons/png'
              '/jellyfin.png',
        ]);
        expect(await store.scan(), {'jellyfin': pngBytes});
      },
    );

    test('surfaces a non-200 response as no icon', () async {
      final store = storeFor(
        _RecordingAdapter(pngBytes, pinnedStatus: 404, defaultStatus: 404),
      );
      expect(await store.download('jellyfin', ref: ref), isNull);
      expect(await store.scan(), isEmpty);
    });
  });
}
