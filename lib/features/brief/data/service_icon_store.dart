import 'dart:typed_data';

/// Stores service icons downloaded from dashboardicons.com for offline use.
///
/// Only the icon a user picks is ever fetched, and it is fetched once: after
/// that the tile draws the bytes from this device. Nothing here talks to the
/// user's server, and a failed download is never retried automatically.
abstract interface class ServiceIconStore {
  /// File slug → PNG bytes for every icon already stored on this device.
  Future<Map<String, Uint8List>> scan();

  /// Downloads `<fileSlug>.png` from the pinned dashboard-icons revision.
  /// Returns null when the icon could not be stored; callers fall back to a
  /// letter monogram rather than guessing.
  Future<Uint8List?> download(String fileSlug, {required String ref});
}
