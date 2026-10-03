import 'dart:async';
import 'dart:math';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../data/resource_parser.dart';
import '../domain/live_inventory.dart';

class RefreshPolicy {
  const RefreshPolicy({
    this.interval = const Duration(minutes: 1),
    this.freshFor = const Duration(minutes: 3),
    this.maxBackoff = const Duration(minutes: 5),
  });
  final Duration interval, freshFor, maxBackoff;
}

final inventoryRefreshPolicyProvider = Provider((ref) => const RefreshPolicy());
final inventoryClockProvider = Provider<DateTime Function()>(
  (ref) => DateTime.now,
);
final liveInventoryProvider =
    NotifierProvider<LiveInventoryController, LiveInventoryState>(
      LiveInventoryController.new,
    );

class LiveInventoryState {
  const LiveInventoryState({
    this.snapshot,
    this.loading = false,
    this.fresh = false,
    this.monitoring = false,
    this.failure,
  });
  final LiveInventory? snapshot;

  /// Freshness belongs to the last read; pausing polling does not invalidate it.
  final bool loading, fresh, monitoring;
  final ConnectionFailure? failure;
}

/// One request shared by the resource screens. Cache is memory-only and owned
/// by the selected connection, never by a globally unique VM ID.
class LiveInventoryController extends Notifier<LiveInventoryState> {
  Object? _identity, _owner;
  ConnectionVerification? _verification;
  LivePhase? _phase;
  CancelToken? _cancellation;
  Timer? _timer, _expiry;
  int _generation = 0, _failures = 0;
  bool _alive = true, _running = false, _queued = false;
  bool _reconnecting = false, _reportingFailure = false;

  @override
  LiveInventoryState build() {
    ref.listen(
      companionProvider.select((s) => s.activeProfile),
      (_, _) => _sync(),
    );
    ref.listen(liveConnectionProvider, (_, _) => _sync());
    ref.onDispose(() {
      _alive = false;
      _cancel();
    });
    return const LiveInventoryState();
  }

  Object? _key() {
    final profile = ref.read(companionProvider).activeProfile;
    final saved = ref.read(liveConnectionProvider).saved;
    if (profile == null || saved?.id != profile.id) {
      return null;
    }
    return (
      saved!.id,
      saved.primary.url,
      saved.localBackup?.url,
      saved.primaryFingerprint,
      saved.backupFingerprint,
      saved.authenticationMethod,
      saved.credentialId,
    );
  }

  void _cancel() {
    _generation++;
    _cancellation?.cancel();
    _timer?.cancel();
    _expiry?.cancel();
  }

  bool _current(int generation) =>
      _alive &&
      generation == _generation &&
      state.monitoring &&
      _identity != null &&
      _identity == _key();

  void _sync() {
    if (!_alive) return;
    final key = _key();
    final live = ref.read(liveConnectionProvider);
    final changed = key != _identity;
    final routeChanged =
        !identical(live.verification, _verification) || live.phase != _phase;
    _identity = key;
    _verification = live.verification;
    _phase = live.phase;
    if (changed) {
      _queued = false;
      _cancel();
      _failures = 0;
      state = LiveInventoryState(monitoring: state.monitoring);
    }
    if (key == null) return;
    if (!changed && (_reconnecting || _reportingFailure)) return;
    if (routeChanged || changed) {
      if (!changed) _cancel();
      state = LiveInventoryState(
        snapshot: state.snapshot,
        monitoring: state.monitoring,
        failure: live.failure,
      );
      if (state.monitoring && live.connected) {
        _requestSoon();
      } else {
        _schedule();
      }
    }
  }

  /// A lease keeps disposal of an old shell from pausing a replacement shell.
  void setMonitoring(Object owner, bool enabled) {
    if (!_alive) return;
    if (enabled) {
      _owner = owner;
      if (state.monitoring) return;
      state = LiveInventoryState(
        snapshot: state.snapshot,
        fresh: state.fresh,
        failure: state.failure,
        monitoring: true,
      );
      _sync();
      _scheduleExpiry();
      final live = ref.read(liveConnectionProvider);
      if (_identity != null && live.connected) {
        _requestSoon();
      } else {
        _schedule();
      }
    } else if (identical(_owner, owner)) {
      _owner = null;
      _queued = false;
      _cancel();
      state = LiveInventoryState(
        snapshot: state.snapshot,
        fresh: state.fresh,
        failure: state.failure,
      );
      _scheduleExpiry();
    }
  }

  /// Expire the observation at its original deadline even while reads are
  /// paused. This timer never fetches and resuming cannot extend freshness.
  void _scheduleExpiry() {
    _expiry?.cancel();
    final snapshot = state.snapshot;
    if (!state.fresh || snapshot == null) return;
    void expire() {
      if (!_alive || !identical(state.snapshot, snapshot) || !state.fresh) {
        return;
      }
      state = LiveInventoryState(
        snapshot: snapshot,
        monitoring: state.monitoring,
        loading: state.loading,
        failure: state.failure,
      );
    }

    final remaining =
        ref.read(inventoryRefreshPolicyProvider).freshFor -
        ref.read(inventoryClockProvider)().difference(snapshot.checkedAt);
    if (remaining <= Duration.zero) {
      expire();
    } else {
      _expiry = Timer(remaining, expire);
    }
  }

  void _requestSoon() {
    if (_running) {
      _queued = true;
      return;
    }
    unawaited(Future.microtask(() => refresh()));
  }

  bool get _retryAllowed {
    final live = ref.read(liveConnectionProvider);
    if (live.connected) {
      return state.failure?.problem != ConnectionProblem.permission;
    }
    return live.phase == LivePhase.failed &&
        live.saved?.autoConnect == true &&
        live.failure?.problem == ConnectionProblem.unreachable;
  }

  void _schedule() {
    _timer?.cancel();
    if (!_alive || !state.monitoring || _identity == null || !_retryAllowed) {
      return;
    }
    final policy = ref.read(inventoryRefreshPolicyProvider);
    final milliseconds = min(
      policy.maxBackoff.inMilliseconds,
      policy.interval.inMilliseconds * (1 << min(_failures, 3)),
    );
    _timer = Timer(
      Duration(milliseconds: milliseconds),
      () => unawaited(refresh()),
    );
  }

  Future<void> refresh({bool reconnect = false}) async {
    if (!_alive || !state.monitoring || _key() == null || _running) return;
    _timer?.cancel();
    _running = true;
    final generation = _generation;
    _cancellation = CancelToken();
    state = LiveInventoryState(
      snapshot: state.snapshot,
      fresh: state.fresh,
      monitoring: true,
      loading: true,
    );
    ConnectionVerification? verification;
    try {
      var live = ref.read(liveConnectionProvider);
      if (!live.connected || reconnect) {
        if (!reconnect && !_retryAllowed) return;
        _reconnecting = true;
        try {
          await ref.read(liveConnectionProvider.notifier).reconnect();
        } finally {
          _reconnecting = false;
        }
        if (!_current(generation)) return;
        live = ref.read(liveConnectionProvider);
        if (!live.connected) {
          throw live.failure ??
              const ConnectionFailure(
                ConnectionProblem.unreachable,
                'Reconnect to refresh your resources.',
              );
        }
      }
      verification = live.verification!;
      final saved = live.saved!;
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(verification);
      if (!_current(generation)) return;
      final data = await ref
          .read(proxmoxClientProvider)
          .transport
          .resources(
            ServerAddress.parse(verification.activeUrl),
            token,
            verification.certificate,
            _cancellation!,
          );
      if (!_current(generation) ||
          !identical(
            ref.read(liveConnectionProvider).verification,
            verification,
          )) {
        return;
      }
      final snapshot = ResourceParser().parse(
        data,
        connectionId: saved.id,
        sourceUrl: verification.activeUrl,
        checkedAt: ref.read(inventoryClockProvider)(),
      );
      _failures = 0;
      state = LiveInventoryState(
        snapshot: snapshot,
        fresh: true,
        monitoring: true,
      );
      _scheduleExpiry();
    } catch (error) {
      if (!_current(generation)) return;
      final failure = error is ConnectionFailure
          ? error
          : const ConnectionFailure(
              ConnectionProblem.response,
              'I couldn’t refresh your resources. Try again shortly.',
            );
      if (failure.problem == ConnectionProblem.cancelled) return;
      _failures++;
      _expiry?.cancel();
      state = LiveInventoryState(
        snapshot: state.snapshot,
        monitoring: true,
        failure: failure,
      );
      if (verification != null &&
          {
            ConnectionProblem.unreachable,
            ConnectionProblem.authentication,
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
          }.contains(failure.problem)) {
        _reportingFailure = true;
        try {
          ref
              .read(liveConnectionProvider.notifier)
              .reportReadFailure(verification, failure);
        } finally {
          _reportingFailure = false;
        }
      }
    } finally {
      _running = false;
      if (_current(generation) && state.loading) {
        state = LiveInventoryState(
          snapshot: state.snapshot,
          fresh: state.fresh,
          monitoring: true,
          failure: state.failure,
        );
      }
      if (_queued && _alive && state.monitoring && _identity != null) {
        _queued = false;
        _requestSoon();
      } else {
        _schedule();
      }
    }
  }
}
