import 'dart:typed_data';

import 'service_icon_store.dart';

ServiceIconStore createServiceIconStore() => const _NoServiceIconStore();

/// Platforms without a writable app directory (web) keep no icon library:
/// tiles fall back to letter monograms instead of pretending to have one.
class _NoServiceIconStore implements ServiceIconStore {
  const _NoServiceIconStore();

  @override
  Future<Map<String, Uint8List>> scan() async => const {};

  @override
  Future<Uint8List?> download(String fileSlug, {required String ref}) async =>
      null;
}
