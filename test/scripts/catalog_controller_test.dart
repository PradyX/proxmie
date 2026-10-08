import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/data/catalog_repository.dart';
import 'package:proxmie/features/scripts/data/catalog_store_io.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';

import 'fixtures.dart';

void main() {
  test(
    'cached catalog loads offline for three days without an upstream request',
    () async {
      final store = MemoryCatalogStore()
        ..raw = jsonEncode(fixtureCatalog().toJson());
      final repository = FixtureCatalogRepository();
      for (final age in [
        Duration.zero,
        const Duration(days: 1),
        const Duration(days: 2),
        const Duration(hours: 71, minutes: 59, seconds: 59),
      ]) {
        final controller = CatalogController(
          repository,
          store,
          () => catalogTime.add(age),
        );
        try {
          await controller.load();
          expect(controller.state.catalog!.scripts.length, 6);
        } finally {
          controller.dispose();
        }
      }
      expect(repository.calls, 0);
      expect(store.writes, 0);
    },
  );

  test('three-day cache check fetches once and persists freshness', () async {
    final store = MemoryCatalogStore()
      ..raw = jsonEncode(fixtureCatalog().toJson());
    final repository = FixtureCatalogRepository()
      ..response = const CatalogResponse(notModified: true);
    final now = catalogTime.add(const Duration(days: 3));
    final controller = CatalogController(repository, store, () => now);
    addTearDown(controller.dispose);
    await controller.load();
    await controller.load();
    expect(repository.calls, 1);
    expect(repository.sentEtag, '"catalog-1"');
    expect(controller.state.catalog!.fetchedAt, now);
    expect(store.writes, 1);

    final reopened = CatalogController(repository, store, () => now);
    addTearDown(reopened.dispose);
    await reopened.load();
    expect(reopened.state.catalog!.scripts.length, 6);
    expect(repository.calls, 1);
  });

  test('304 refresh updates freshness with conditional validators', () async {
    final store = MemoryCatalogStore()
      ..raw = jsonEncode(fixtureCatalog().toJson());
    final repository = FixtureCatalogRepository()
      ..response = const CatalogResponse(notModified: true);
    final controller = CatalogController(
      repository,
      store,
      () => catalogTime.add(const Duration(hours: 2)),
    );
    addTearDown(controller.dispose);
    await controller.load();
    await controller.refresh();
    expect(repository.sentEtag, '"catalog-1"');
    expect(
      controller.state.catalog!.fetchedAt,
      catalogTime.add(const Duration(hours: 2)),
    );
    expect(store.writes, 1);
  });

  test('malformed refresh preserves last good catalog and backs off', () async {
    var now = catalogTime;
    final store = MemoryCatalogStore()
      ..raw = jsonEncode(fixtureCatalog().toJson());
    final original = store.raw;
    final repository = FixtureCatalogRepository()
      ..response = const CatalogResponse(html: '<html>wrong contract</html>');
    final controller = CatalogController(repository, store, () => now);
    addTearDown(controller.dispose);
    await controller.load();
    await controller.refresh();
    expect(controller.state.catalog!.entry('adguard'), isNotNull);
    expect(controller.state.failure, contains('format changed'));
    expect(store.raw, original);
    expect(store.writes, 0);
    await controller.refresh();
    expect(repository.calls, 1);
    now = now.add(const Duration(seconds: 31));
    repository.response = CatalogResponse(html: fixturePage());
    await controller.refresh();
    expect(repository.calls, 2);
    expect(controller.state.failure, isNull);
  });

  test(
    'corrupt/future cache is preserved while fresh data stays in memory',
    () async {
      final store = MemoryCatalogStore()..raw = '{"schemaVersion":99}';
      final controller = CatalogController(
        FixtureCatalogRepository(),
        store,
        () => catalogTime,
      );
      addTearDown(controller.dispose);
      await controller.load();
      expect(controller.state.catalog!.scripts.length, 6);
      expect(controller.state.storageWarning, contains('preserved'));
      expect(store.raw, '{"schemaVersion":99}');
      expect(store.writes, 0);
    },
  );

  test(
    'write failure leaves usable results with an honest storage warning',
    () async {
      final store = MemoryCatalogStore()..failWrites = true;
      final controller = CatalogController(
        FixtureCatalogRepository(),
        store,
        () => catalogTime,
      );
      addTearDown(controller.dispose);
      await controller.load();
      expect(controller.state.catalog!.scripts.length, 6);
      expect(controller.state.storageWarning, contains('could not be saved'));
    },
  );

  test(
    'duplicate refresh taps submit one fetch; disposal cancels late updates',
    () async {
      final pending = Completer<CatalogResponse>();
      final repository = FixtureCatalogRepository()..pending = pending.future;
      final controller = CatalogController(
        repository,
        MemoryCatalogStore(),
        () => catalogTime,
      );
      final load = controller.load();
      await Future<void>.delayed(Duration.zero);
      await controller.refresh();
      expect(repository.calls, 1);
      controller.dispose();
      expect(repository.cancellation!.isCancelled, true);
      pending.complete(CatalogResponse(html: fixturePage()));
      await load;
    },
  );

  test('upstream retry-after prevents another request until allowed', () async {
    final repository = FixtureCatalogRepository()
      ..failure = const CatalogFailure(
        'Rate limited',
        retryAfter: Duration(minutes: 5),
      );
    final controller = CatalogController(
      repository,
      MemoryCatalogStore(),
      () => catalogTime,
    );
    addTearDown(controller.dispose);
    await controller.load();
    await controller.refresh();
    expect(
      controller.state.retryAt,
      catalogTime.add(const Duration(minutes: 5)),
    );
    expect(repository.calls, 1);
  });

  test(
    'file cache is atomic, reloadable and rejects invalid replacement',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'proxmie-catalog-test-',
      );
      addTearDown(() => directory.delete(recursive: true));
      final store = FileCatalogStore(directory: () async => directory);
      final raw = jsonEncode(fixtureCatalog().toJson());
      await store.write(raw);
      expect(await store.read(), raw);
      await expectLater(
        store.write('{"schemaVersion":2}'),
        throwsA(isA<CatalogFailure>()),
      );
      expect(await store.read(), raw);
      final next = jsonEncode(
        fixtureCatalog()
            .checkedAt(catalogTime.add(const Duration(days: 1)))
            .toJson(),
      );
      await store.write(next);
      expect(await store.read(), next);
    },
  );

  test(
    'favorites persist and restore independently of server identity',
    () async {
      final store = CatalogPrefStore();
      final first = ScriptFavoritesController(store);
      addTearDown(first.dispose);
      await first.load();
      await first.toggle('adguard');
      expect(first.state.slugs, {'adguard'});
      final restored = ScriptFavoritesController(store);
      addTearDown(restored.dispose);
      await restored.load();
      expect(restored.state.slugs, {'adguard'});
      await restored.toggle('adguard');
      expect(restored.state.slugs, isEmpty);
    },
  );

  test(
    'unverified or failed favorite saves do not claim persistence',
    () async {
      final store = CatalogPrefStore()..ignoreWrites = true;
      final controller = ScriptFavoritesController(store);
      addTearDown(controller.dispose);
      await controller.load();
      await controller.toggle('adguard');
      expect(controller.state.slugs, isEmpty);
      expect(controller.state.error, contains('could not be saved'));
    },
  );

  test(
    'future favorites are preserved and cannot be silently overwritten',
    () async {
      final store = CatalogPrefStore()
        ..values[ScriptFavoritesController.key] =
            '{"schemaVersion":2,"values":["adguard"]}';
      final controller = ScriptFavoritesController(store);
      addTearDown(controller.dispose);
      await controller.load();
      await controller.toggle('dockhand');
      expect(controller.state.error, contains('preserved'));
      expect(store.writes, 0);
    },
  );
}
