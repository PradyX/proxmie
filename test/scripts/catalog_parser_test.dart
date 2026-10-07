import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';

import 'fixtures.dart';

void main() {
  test(
    'current public page imports real entries, source links and target types',
    () {
      final catalog = fixtureCatalog();
      expect(catalog.scripts.length, 6);
      final adguard = catalog.entry('adguard')!;
      expect(adguard.target, ScriptTarget.createLxc);
      expect(adguard.status, UpstreamScriptStatus.listed);
      expect(
        adguard.source.toString(),
        'https://github.com/community-scripts/ProxmoxVE/blob/main/ct/adguard.sh',
      );
      expect(adguard.icon?.host, 'cdn.jsdelivr.net');
      expect(adguard.privileged, false);
      expect(catalog.entry('haos-vm')!.target, ScriptTarget.createVm);
      expect(catalog.entry('dockhand')!.target, ScriptTarget.guestAddon);
      expect(catalog.entry('post-pdm-install')!.target, ScriptTarget.host);
      expect(catalog.entry('post-pdm-install')!.platformLabel, 'PDM');
      expect(catalog.entry('post-pbs-install')!.platformLabel, 'PBS');
      expect(
        catalog.entry('victorialogs')!.status,
        UpstreamScriptStatus.development,
      );
    },
  );

  test(
    'versioned cache round-trip preserves source metadata without shell commands',
    () {
      final original = fixtureCatalog();
      final raw = jsonEncode(original.toJson());
      expect(raw, isNot(contains('install_command')));
      expect(raw, isNot(contains('bash -c')));
      expect(raw, isNot(contains('curl -fsSL')));
      final restored = CatalogParser.fromCache(raw);
      expect(restored.toJson(), original.toJson());
    },
  );

  test('deduplicates identical entries and merges category membership', () {
    final data = upstreamFixture();
    final list = data['scripts'] as List;
    final first = Map<String, dynamic>.from(list.first as Map);
    first['categories'] = [(data['categories'] as List).last['id']];
    list.add(first);
    final catalog = CatalogParser.fromPage(
      fixturePage(data: data),
      catalogTime,
    );
    expect(catalog.scripts.length, 6);
    expect(catalog.entry(first['slug'])!.categories.length, 2);
  });

  test(
    'rejects conflicting identities, missing core data and changed page contracts',
    () {
      expect(
        () => CatalogParser.fromPage('<html>challenge</html>', catalogTime),
        throwsA(isA<CatalogFailure>()),
      );
      final data = upstreamFixture();
      (data['scripts'] as List).add({
        ...data['scripts'][0] as Map,
        'id': 'different',
      });
      expect(
        () => CatalogParser.fromPage(fixturePage(data: data), catalogTime),
        throwsA(isA<CatalogFailure>()),
      );
      final missing = upstreamFixture();
      missing['scripts'][0].remove('name');
      expect(
        () => CatalogParser.fromPage(fixturePage(data: missing), catalogTime),
        throwsA(isA<CatalogFailure>()),
      );
      final brokenCategories = upstreamFixture();
      brokenCategories['scripts'][0]['categories'] = ['not-found'];
      expect(
        () => CatalogParser.fromPage(
          fixturePage(data: brokenCategories),
          catalogTime,
        ),
        throwsA(isA<CatalogFailure>()),
      );
    },
  );

  test('sanitizes markup and controls; missing fields remain unknown', () {
    final data = upstreamFixture();
    final item = data['scripts'][0] as Map;
    item['description'] =
        '<script>bad()</script><p>hello &amp; world</p>\u202E';
    item.remove('privileged');
    item.remove('is_dev');
    item['expand'] = {};
    final entry = CatalogParser.fromPage(
      fixturePage(data: data),
      catalogTime,
    ).entry(item['slug'])!;
    expect(entry.description, 'hello & world');
    expect(entry.target, ScriptTarget.unknown);
    expect(entry.status, UpstreamScriptStatus.unknown);
    expect(entry.privileged, isNull);
  });

  test('upstream disabled and removed states never become support claims', () {
    final data = upstreamFixture();
    data['scripts'][0]['is_disabled'] = true;
    data['scripts'][1]['is_deleted'] = true;
    final catalog = CatalogParser.fromPage(
      fixturePage(data: data),
      catalogTime,
    );
    expect(
      catalog.entry(data['scripts'][0]['slug'])!.status,
      UpstreamScriptStatus.disabled,
    );
    expect(
      catalog.entry(data['scripts'][1]['slug'])!.status,
      UpstreamScriptStatus.deleted,
    );
  });

  test('missing categories stay browseable as Uncategorized', () {
    final data = upstreamFixture();
    data['scripts'][0]['categories'] = [];
    final catalog = CatalogParser.fromPage(
      fixturePage(data: data),
      catalogTime,
    );
    final entry = catalog.entry(data['scripts'][0]['slug'])!;
    expect(entry.categories, ['proxmie-uncategorized']);
    expect(catalog.categories.last.name, 'Uncategorized');
    expect(
      CatalogParser.fromCache(
        jsonEncode(catalog.toJson()),
      ).entry(entry.slug)!.categories,
      entry.categories,
    );
  });

  test('rejects unsafe source/icon hosts, credentials, traversal and ports', () {
    for (final url in [
      'http://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/adguard.sh',
      'https://raw.githubusercontent.com.evil.test/community-scripts/ProxmoxVE/main/ct/adguard.sh',
      'https://secret@raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/adguard.sh',
      'https://raw.githubusercontent.com:444/community-scripts/ProxmoxVE/main/ct/adguard.sh',
      'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/../adguard.sh',
      'https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/adguard.sh?x=1',
      'javascript:alert(1)',
    ]) {
      expect(CatalogParser.sourceUrl(url), isNull, reason: url);
    }
    expect(CatalogParser.iconUrl('https://evil.test/adguard.png'), isNull);
    expect(CatalogParser.safeValidator('etag\r\nCookie: secret'), isNull);
  });

  test(
    'never interprets command text; ambiguous source links remain unknown',
    () {
      final data = upstreamFixture();
      data['scripts'][0]['install_command'] =
          'dangerous text https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/adguard.sh https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/docker.sh';
      final entry = CatalogParser.fromPage(
        fixturePage(data: data),
        catalogTime,
      ).entry(data['scripts'][0]['slug'])!;
      expect(entry.source, isNull);
    },
  );

  test(
    'search, category, target and favorites combine over the entire catalog',
    () {
      final catalog = fixtureCatalog();
      expect(catalog.filter(query: 'adguard dns').single.slug, 'adguard');
      expect(
        catalog.filter(target: ScriptTarget.createVm).single.slug,
        'haos-vm',
      );
      expect(
        catalog
            .filter(favoritesOnly: true, favorites: {'adguard', 'dockhand'})
            .length,
        2,
      );
      expect(catalog.filter(category: 'scriptcat00005').map((s) => s.slug), [
        'adguard',
      ]);
      expect(catalog.filter(query: 'never-match'), isEmpty);
    },
  );

  test('rejects future cache schema and oversized public responses', () {
    final data = fixtureCatalog().toJson()..['schemaVersion'] = 2;
    expect(
      () => CatalogParser.fromCache(jsonEncode(data)),
      throwsA(isA<CatalogFailure>()),
    );
    expect(
      () => CatalogParser.fromPage(
        'x' * (CatalogParser.maxBytes + 1),
        catalogTime,
      ),
      throwsA(isA<CatalogFailure>()),
    );
  });
}
