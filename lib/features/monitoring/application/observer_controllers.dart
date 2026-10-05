import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../brief/application/guest_pins.dart' show companionPrefProvider;
import '../../brief/data/companion_pref_store.dart' show StringListPref;
import '../../connections/application/live_connection_controller.dart';
import '../data/observer_client.dart';
import '../domain/observer_models.dart';

final observerTransportProvider = Provider<ObserverTransport>(
  (ref) => HttpObserverTransport(),
);

final observerClientProvider = Provider<ObserverClient>(
  (ref) => ObserverClient(ref.watch(observerTransportProvider)),
);

/// The observer configured for the active connection. Null means "not loaded
/// yet" or "none configured"; the page only offers status reads once a config
/// is reported, so the distinction never misleads.
final observerConfigProvider =
    NotifierProvider<ObserverConfigController, ObserverConfig?>(
      ObserverConfigController.new,
    );

class ObserverConfigController extends Notifier<ObserverConfig?> {
  static const _prefix = 'proxmie.observer.config.v1.';
  String? _loadedFor;
  bool _loading = false;
  int _commits = 0;
  ObserverConfig? _reported;

  @override
  ObserverConfig? build() {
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

  void _commit(ObserverConfig? config, String connectionId) {
    _commits++;
    _reported = config;
    _loadedFor = connectionId;
    state = config;
  }

  Future<void> _load(String connectionId) async {
    final commitsBefore = _commits;
    try {
      final values = await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).load();
      if (ref.read(liveConnectionProvider).saved?.id != connectionId) return;
      if (_commits != commitsBefore) return;
      ObserverConfig? config;
      if (values.isNotEmpty) {
        try {
          config = ObserverConfig.fromMap(jsonDecode(values.first) as Object?);
        } on FormatException {
          config = null;
        }
      }
      _commit(config, connectionId);
    } catch (_) {
      // Access failed: report "none configured" rather than guessing. The
      // stored value is left untouched for later recovery.
      if (ref.read(liveConnectionProvider).saved?.id == connectionId &&
          _commits == commitsBefore) {
        _commit(null, connectionId);
      }
    } finally {
      _loading = false;
    }
  }

  /// Validates and stores exactly what the user typed. Returns false when the
  /// values cannot be used; nothing is stored in that case.
  Future<bool> save({required String url, required String token}) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return false;
    final config = ObserverConfig.parse(url: url, token: token);
    if (config == null) return false;
    _commit(config, connectionId);
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).save([jsonEncode(config.toMap())]);
    } catch (_) {
      // The in-memory config stays; persistence retries on the next save.
    }
    return true;
  }

  /// Removes the local configuration (and with it the stored token). The
  /// observer keeps running until the user stops it or revokes the token —
  /// this action never claims otherwise.
  Future<void> clear() async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    _commit(null, connectionId);
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).save(const []);
    } catch (_) {
      // In-memory state stays cleared for this session regardless.
    }
  }
}

class ObserverStatusState {
  const ObserverStatusState({
    this.connectionId,
    this.loading = false,
    this.loaded = false,
    this.status,
    this.failure,
  });

  final String? connectionId;
  final bool loading;
  final bool loaded;
  final ObserverStatus? status;

  /// The user-facing failure message, already phrased honestly.
  final String? failure;
}

final observerStatusProvider =
    NotifierProvider<ObserverStatusController, ObserverStatusState>(
      ObserverStatusController.new,
    );

class ObserverStatusController extends Notifier<ObserverStatusState> {
  ObserverStatusState _reported = const ObserverStatusState();

  @override
  ObserverStatusState build() {
    final identity = ref.watch(liveConnectionProvider).saved?.id;
    if (_reported.connectionId != identity) {
      _reported = ObserverStatusState(connectionId: identity);
    }
    return _reported;
  }

  void _commit(ObserverStatusState next) {
    _reported = next;
    state = next;
  }

  /// Reads the observer once. Every outcome is reported: loading, a parsed
  /// status, or a failure phrased from the failure kind.
  Future<void> refresh() async {
    final identity = ref.read(liveConnectionProvider).saved?.id;
    final config = ref.read(observerConfigProvider);
    if (identity == null) return;
    if (config == null) {
      _commit(
        ObserverStatusState(
          connectionId: identity,
          loaded: true,
          failure: 'No observer is configured on this device yet.',
        ),
      );
      return;
    }
    _commit(ObserverStatusState(connectionId: identity, loading: true));
    try {
      final status = await ref.read(observerClientProvider).fetch(config);
      if (ref.read(liveConnectionProvider).saved?.id != identity) return;
      _commit(
        ObserverStatusState(
          connectionId: identity,
          loaded: true,
          status: status,
        ),
      );
    } on ObserverFailure catch (error) {
      if (ref.read(liveConnectionProvider).saved?.id != identity) return;
      _commit(
        ObserverStatusState(
          connectionId: identity,
          loaded: true,
          failure: error.userMessage,
        ),
      );
    } catch (_) {
      if (ref.read(liveConnectionProvider).saved?.id != identity) return;
      _commit(
        ObserverStatusState(
          connectionId: identity,
          loaded: true,
          failure: 'Reading the observer failed for an unknown reason.',
        ),
      );
    }
  }
}
