import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../connections/application/live_connection_controller.dart';
import '../data/companion_pref_store.dart';

/// A pin is a connection-scoped guest identity: the pin only ever appears
/// while that connection is the active one, and its key embeds the
/// connection id so removed connections cannot leak entries elsewhere.
String pinKey(String connectionId, String routeId) => '$connectionId/$routeId';

({String connectionId, String routeId})? parsePinKey(String key) {
  final parts = key.split('/');
  if (parts.length != 2 ||
      !parts[0].startsWith('server-') ||
      parts[0].length != 'server-'.length + 32 ||
      parts[1].isEmpty ||
      parts[1].length > 64) {
    return null;
  }
  return (connectionId: parts[0], routeId: parts[1]);
}

final companionPrefProvider = Provider<CompanionPrefStore>(
  (ref) => SecureCompanionPrefStore(),
);

final guestPinsProvider = NotifierProvider<GuestPinsController, Set<String>>(
  GuestPinsController.new,
);

/// Pinned guest keys for the active connection. Nothing is reported until
/// this connection's stored set has loaded, so another connection's pins
/// never flash through.
class GuestPinsController extends Notifier<Set<String>> {
  static const _prefix = 'proxmie.guest.pins.v1.';
  String? _loadedFor;
  bool _loading = false;
  int _commits = 0;
  Set<String> _reported = const {};

  @override
  Set<String> build() {
    final identity = ref.watch(liveConnectionProvider).saved?.id;
    if (identity == null) {
      _loadedFor = null;
      _reported = const {};
      return const {};
    }
    if (_loadedFor == identity) return _reported;
    if (!_loading) {
      _loading = true;
      unawaited(_load(identity));
    }
    return const {};
  }

  /// Pins for the active connection, derived from the full stored set.
  Set<String> pinsFor(String connectionId) =>
      _reported.where((key) => key.startsWith('$connectionId/')).toSet();

  /// The single commit path for reported state; keep build()'s copy in sync.
  void _commit(Set<String> pins, String connectionId) {
    _commits++;
    _reported = pins;
    _loadedFor = connectionId;
    state = pins;
  }

  Future<void> _load(String connectionId) async {
    final commitsBefore = _commits;
    try {
      final values = await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).load();
      if (ref.read(liveConnectionProvider).saved?.id != connectionId) return;
      // A user action that committed while this read was in flight wins;
      // the older stored value must not clobber it.
      if (_commits != commitsBefore) return;
      _commit(
        values.where((v) => parsePinKey(v) != null).toSet(),
        connectionId,
      );
    } catch (_) {
      // Persistence access failed: stay empty rather than guessing, and let
      // the next toggle persist whatever the user pins.
      if (ref.read(liveConnectionProvider).saved?.id == connectionId &&
          _commits == commitsBefore) {
        _commit(const {}, connectionId);
      }
    } finally {
      _loading = false;
    }
  }

  Future<void> toggle(String connectionId, String routeId) async {
    final key = pinKey(connectionId, routeId);
    final next = _reported.contains(key)
        ? _reported.where((k) => k != key).toSet()
        : {..._reported, key};
    _commit(next, connectionId);
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).save(next.toList());
    } catch (_) {
      // The in-memory pin stays; persistence retries on the next toggle.
    }
  }
}
