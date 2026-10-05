import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../connections/application/live_connection_controller.dart';
import '../data/companion_pref_store.dart' show StringListPref;
import '../domain/visit_marker.dart';
import 'guest_pins.dart' show companionPrefProvider;

/// The snapshot captured when Home was last opened, for the active connection.
/// It is loaded once and never replaced during the session, so the marker
/// keeps comparing against the true last visit while the current session is
/// recorded for the next one.
final visitMarkerProvider =
    NotifierProvider<VisitMarkerController, VisitSnapshot?>(
      VisitMarkerController.new,
    );

class VisitMarkerController extends Notifier<VisitSnapshot?> {
  static const _prefix = 'proxmie.visit.marker.v1.';
  String? _loadedFor;
  String? _recordedFor;
  bool _loading = false;
  VisitSnapshot? _reported;

  @override
  VisitSnapshot? build() {
    final identity = ref.watch(liveConnectionProvider).saved?.id;
    if (identity == null) {
      _loadedFor = null;
      _reported = null;
      return null;
    }
    if (_loadedFor == identity) return _reported;
    if (!_loading) {
      _loading = true;
      unawaited(_load(identity));
    }
    return null;
  }

  /// Persists this session's opening snapshot once so the next session can
  /// compare against it. Never mutates the reported previous snapshot: the
  /// marker stays anchored to the last visit for the whole session.
  Future<void> record(VisitSnapshot current) async {
    final identity = ref.read(liveConnectionProvider).saved?.id;
    if (identity == null || _recordedFor == identity) return;
    _recordedFor = identity;
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$identity',
      ).save([jsonEncode(current.toMap())]);
    } catch (_) {
      // Recording is best-effort: a failed write simply means the next
      // session compares against the visit before this one.
    }
  }

  Future<void> _load(String connectionId) async {
    try {
      final values = await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).load();
      if (ref.read(liveConnectionProvider).saved?.id != connectionId) return;
      VisitSnapshot? previous;
      if (values.isNotEmpty) {
        try {
          previous = VisitSnapshot.fromMap(jsonDecode(values.first) as Object?);
        } on FormatException {
          previous = null;
        }
      }
      _reported = previous;
      _loadedFor = connectionId;
      state = previous;
    } catch (_) {
      if (ref.read(liveConnectionProvider).saved?.id == connectionId) {
        _reported = null;
        _loadedFor = connectionId;
        state = null;
      }
    } finally {
      _loading = false;
    }
  }
}
