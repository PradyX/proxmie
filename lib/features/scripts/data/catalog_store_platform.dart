import 'catalog_store_stub.dart'
    if (dart.library.io) 'catalog_store_io.dart'
    as platform;
import 'catalog_store.dart';

CatalogStore createCatalogStore() => platform.createCatalogStore();
