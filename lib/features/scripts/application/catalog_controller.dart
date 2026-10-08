import 'dart:async';
import 'dart:convert';

import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../brief/application/guest_pins.dart';
import '../../brief/data/companion_pref_store.dart';
import '../data/catalog_parser.dart';
import '../data/catalog_repository.dart';
import '../data/catalog_store.dart';
import '../data/catalog_store_platform.dart';
import '../domain/script_catalog.dart';

final catalogStoreProvider = Provider<CatalogStore>(
  (ref) => createCatalogStore(),
);
final catalogRepositoryProvider = Provider<CatalogRepository>((ref) {
  final repository = PublicCatalogRepository();
  ref.onDispose(repository.close);
  return repository;
});
final catalogClockProvider = Provider<DateTime Function()>(
  (ref) => DateTime.now,
);
final scriptCatalogProvider =
    StateNotifierProvider<CatalogController, CatalogState>((ref) {
      final controller = CatalogController(
        ref.read(catalogRepositoryProvider),
        ref.read(catalogStoreProvider),
        ref.read(catalogClockProvider),
      );
      unawaited(controller.load());
      return controller;
    });

class CatalogState {
  const CatalogState({
    this.catalog,
    this.loading = false,
    this.ready = false,
    this.failure,
    this.storageWarning,
    this.retryAt,
  });
  final ScriptCatalog? catalog;
  final bool loading, ready;
  final String? failure, storageWarning;
  final DateTime? retryAt;
}

class CatalogController extends StateNotifier<CatalogState> {
  static const automaticRefreshInterval = Duration(days: 3);

  CatalogController(this.repository, this.store, this.clock)
    : super(const CatalogState());
  final CatalogRepository repository;
  final CatalogStore store;
  final DateTime Function() clock;
  CancelToken? _cancellation;
  bool _alive = true, _loadingStore = false, _writable = true;
  int _failures = 0;

  @override
  void dispose() {
    _alive = false;
    _cancellation?.cancel();
    super.dispose();
  }

  Future<void> load() async {
    if (_loadingStore || state.ready) return;
    _loadingStore = true;
    ScriptCatalog? catalog;
    String? warning;
    try {
      final raw = await store.read();
      if (raw != null) catalog = CatalogParser.fromCache(raw);
    } catch (_) {
      _writable = false;
      warning =
          'The saved catalog is unreadable or from a newer app. It was preserved; fresh results will stay in memory.';
    }
    if (!_alive) return;
    state = CatalogState(
      catalog: catalog,
      ready: true,
      storageWarning: warning,
    );
    if (catalog == null ||
        clock().difference(catalog.fetchedAt) >= automaticRefreshInterval) {
      await refresh();
    }
  }

  Future<void> refresh() async {
    if (!_alive ||
        !state.ready ||
        state.loading ||
        (state.retryAt != null && clock().isBefore(state.retryAt!))) {
      return;
    }
    final previous = state.catalog;
    final cancellation = CancelToken();
    _cancellation = cancellation;
    state = CatalogState(
      catalog: previous,
      ready: true,
      loading: true,
      storageWarning: state.storageWarning,
    );
    try {
      final response = await repository.fetch(
        etag: previous?.etag,
        lastModified: previous?.lastModified,
        cancellation: cancellation,
      );
      if (!_alive) return;
      final ScriptCatalog catalog;
      if (response.notModified) {
        if (previous == null) throw CatalogParser.changed;
        catalog = previous.checkedAt(
          clock(),
          etag: response.etag,
          lastModified: response.lastModified,
        );
      } else {
        catalog = CatalogParser.fromPage(
          response.html ?? '',
          clock(),
          etag: response.etag,
          lastModified: response.lastModified,
        );
      }
      String? warning = state.storageWarning;
      if (_writable) {
        try {
          await store.write(jsonEncode(catalog.toJson()));
        } catch (_) {
          warning =
              'The catalog loaded, but could not be saved. It will be available for this app session.';
        }
      }
      if (!_alive) return;
      _failures = 0;
      state = CatalogState(
        catalog: catalog,
        ready: true,
        storageWarning: warning,
      );
    } catch (error) {
      if (!_alive) return;
      _failures++;
      final backoff = error is CatalogFailure && error.retryAfter != null
          ? error.retryAfter!
          : Duration(
              seconds: (30 * (1 << (_failures - 1).clamp(0, 5))).clamp(30, 600),
            );
      state = CatalogState(
        catalog: previous,
        ready: true,
        storageWarning: state.storageWarning,
        failure: error is CatalogFailure
            ? error.message
            : CatalogParser.changed.message,
        retryAt: clock().add(backoff),
      );
    }
  }
}

final scriptFavoritesProvider =
    StateNotifierProvider<ScriptFavoritesController, ScriptFavorites>((ref) {
      final controller = ScriptFavoritesController(
        ref.read(companionPrefProvider),
      );
      unawaited(controller.load());
      return controller;
    });

class ScriptFavorites {
  const ScriptFavorites({
    this.slugs = const {},
    this.ready = false,
    this.saving = false,
    this.error,
  });
  final Set<String> slugs;
  final bool ready, saving;
  final String? error;
}

/// Catalog favorites are device preferences, independent of server selection.
/// Serialize writes and publish only after a verified save, preserving corrupt
/// or future-version records instead of silently resetting them.
class ScriptFavoritesController extends StateNotifier<ScriptFavorites> {
  ScriptFavoritesController(this.store) : super(const ScriptFavorites());
  final CompanionPrefStore store;
  static const key = 'proxmie.scripts.favorites.v1';
  bool _alive = true, _writable = true;
  @override
  void dispose() {
    _alive = false;
    super.dispose();
  }

  Future<void> load() async {
    try {
      final raw = await store.load(key);
      var slugs = <String>{};
      if (raw != null) {
        if (raw.length > 50000) throw const FormatException();
        final data = jsonDecode(raw);
        if (data is! Map ||
            data['schemaVersion'] != 1 ||
            data['values'] is! List) {
          throw const FormatException();
        }
        final values = data['values'] as List;
        if (values.length > 200 ||
            values.any((v) => !CatalogParser.validSlug(v))) {
          throw const FormatException();
        }
        slugs = values.cast<String>().toSet();
      }
      if (_alive) {
        state = ScriptFavorites(slugs: Set.unmodifiable(slugs), ready: true);
      }
    } catch (_) {
      _writable = false;
      if (_alive) {
        state = const ScriptFavorites(
          ready: true,
          error:
              'Saved script favorites could not be read. They were preserved.',
        );
      }
    }
  }

  Future<void> toggle(String slug) async {
    if (!_alive ||
        !state.ready ||
        state.saving ||
        !_writable ||
        !CatalogParser.validSlug(slug)) {
      return;
    }
    final previous = state.slugs;
    final next = {...previous};
    if (!next.remove(slug)) next.add(slug);
    if (next.length > 200) {
      state = ScriptFavorites(
        slugs: previous,
        ready: true,
        error: 'You can save up to 200 script favorites.',
      );
      return;
    }
    state = ScriptFavorites(slugs: previous, ready: true, saving: true);
    final raw = jsonEncode({
      'schemaVersion': 1,
      'values': next.toList()..sort(),
    });
    try {
      await store.save(key, raw);
      if (await store.load(key) != raw) throw const FormatException();
      if (_alive) {
        state = ScriptFavorites(slugs: Set.unmodifiable(next), ready: true);
      }
    } catch (_) {
      if (_alive) {
        state = ScriptFavorites(
          slugs: previous,
          ready: true,
          error: 'The favorite could not be saved. Try again.',
        );
      }
    }
  }
}
