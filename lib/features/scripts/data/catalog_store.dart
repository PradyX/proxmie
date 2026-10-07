abstract interface class CatalogStore {
  Future<String?> read();
  Future<void> write(String value);
}
