import 'dart:typed_data';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/catalog_icon_cache_platform.dart';
import '../data/catalog_icon_repository.dart';

final catalogIconRepositoryProvider = Provider<CatalogIconRepository>((ref) {
  final repository = PublicCatalogIconRepository(
    cache: createCatalogIconCache(),
  );
  ref.onDispose(repository.close);
  return repository;
});

final catalogIconProvider = FutureProvider.autoDispose.family<Uint8List?, Uri>(
  (ref, uri) => ref.watch(catalogIconRepositoryProvider).load(uri),
);
