import 'catalog_store.dart';

CatalogStore createCatalogStore() => _MemoryCatalogStore();

class _MemoryCatalogStore implements CatalogStore {
  String? _raw;
  @override
  Future<String?> read() async => _raw;
  @override
  Future<void> write(String value) async {
    _raw = value;
  }
}
