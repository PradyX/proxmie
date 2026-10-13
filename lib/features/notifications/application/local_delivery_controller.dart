import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/connections/application/headless_mode.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import '../data/local_delivery_store.dart';
import '../data/system_alerts.dart';
import '../domain/local_delivery.dart';
import '../domain/notification_history.dart';
import 'notification_commits.dart';
import 'notification_history_controller.dart';
import 'notification_observations.dart';
import '../data/background_scheduler.dart';
import '../data/background_check_store.dart';

final localDeliveryStoreProvider = Provider<LocalDeliveryStore>(
  (ref) => SecureLocalDeliveryStore(),
);
final systemAlertsProvider = Provider<SystemAlerts>(
  (ref) => NativeSystemAlerts(),
);
final localDeliveryProvider =
    NotifierProvider<LocalDeliveryController, LocalDeliveryState>(
      LocalDeliveryController.new,
    );

class LocalDeliveryState {
  const LocalDeliveryState({
    this.preferences = const LocalDeliveryPreferences(),
    this.ready = false,
    this.supported = false,
    this.permission = false,
    this.busy = false,
    this.backgroundScheduled = false,
    this.problem,
    this.link,
  });
  final LocalDeliveryPreferences preferences;
  final bool ready, supported, permission, busy;
  final bool backgroundScheduled;
  final String? problem;
  final LocalAlertLink? link;
}

class LocalDeliveryController extends Notifier<LocalDeliveryState> {
  bool _alive = true, _visible = true;
  int _generation = 0;
  Future<void> _tail = Future.value();
  late SystemAlerts _native;
  Future<void>? _restoring;
  bool get _headless => ref.read(headlessModeProvider);
  @override
  LocalDeliveryState build() {
    _native = ref.read(systemAlertsProvider);
    final subscription = ref.read(notificationCommitsProvider).stream.listen((
      events,
    ) {
      final generation = _generation;
      _serial(() => _deliver(events, generation));
    });
    ref.listen(liveConnectionProvider, (_, live) {
      final selected = state.preferences.connectionId;
      if (state.ready &&
          (state.preferences.enabled || state.preferences.backgroundEnabled) &&
          !live.busy &&
          (live.saved == null ||
              live.saved!.id != selected ||
              !live.saved!.autoConnect)) {
        unawaited(_stopForConnection());
      }
    });
    ref.onDispose(() {
      _alive = false;
      _generation++;
      subscription.cancel();
      if (_native.supported) {
        unawaited(_native.enable(false, _generation).catchError((Object _) {}));
      }
      _native.dispose();
    });
    unawaited(Future.microtask(restore));
    return LocalDeliveryState(supported: _native.supported);
  }

  Future<void> _serial(Future<void> Function() action) {
    final next = _tail.then((_) async {
      if (_alive) await action();
    });
    _tail = next.catchError((Object _) {});
    return next;
  }

  void _update({
    LocalDeliveryPreferences? preferences,
    bool? ready,
    bool? permission,
    bool? busy,
    bool? backgroundScheduled,
    String? problem,
    LocalAlertLink? link,
    bool clearLink = false,
  }) {
    if (!_alive) return;
    state = LocalDeliveryState(
      preferences: preferences ?? state.preferences,
      supported: _native.supported,
      ready: ready ?? state.ready,
      permission: permission ?? state.permission,
      busy: busy ?? state.busy,
      backgroundScheduled: backgroundScheduled ?? state.backgroundScheduled,
      problem: problem,
      link: clearLink ? null : link ?? state.link,
    );
  }

  Future<void> restore() =>
      _restoring ??= _restore().whenComplete(() => _restoring = null);

  Future<void> _restore() async {
    if (!_alive || !_native.supported) return;
    _update(busy: true);
    try {
      final preferences = await ref.read(localDeliveryStoreProvider).load();
      final link = await _native.initialize((link) => _update(link: link));
      await _native.enable(false, _generation);
      final permission = await _native.permission();
      if (!_alive) return;
      await _native.configure(preferences, headless: _headless);
      // Restoration never asks for permission or imports old events for delivery.
      _update(
        preferences: preferences,
        ready: true,
        busy: false,
        permission: permission,
        link: link,
      );
      await _native.enable(preferences.enabled, _generation);
      final live = ref.read(liveConnectionProvider);
      if (!live.busy &&
          (live.saved == null ||
              live.saved!.id != preferences.connectionId ||
              !live.saved!.autoConnect)) {
        if (preferences.backgroundEnabled && !_headless) {
          await setBackgroundEnabled(false);
        }
        if (preferences.enabled) await setEnabled(false);
      } else if (!_headless && preferences.backgroundEnabled) {
        await ref
            .read(backgroundSchedulerProvider)
            .schedule(preferences.backgroundIntervalMinutes);
        _update(backgroundScheduled: true);
      }
    } catch (_) {
      _update(
        busy: false,
        problem:
            'System alert settings could not be read. Saved records are preserved; delivery stays off.',
      );
    }
  }

  Future<void> retryRestore() async {
    if (!_alive || state.busy || state.ready) return;
    await restore();
  }

  Future<void> _stopForConnection() async {
    if (state.preferences.backgroundEnabled && !_headless) {
      await setBackgroundEnabled(false);
    }
    await setEnabled(false);
  }

  Future<void> setEnabled(bool enabled) async {
    if (!_alive || !state.ready || !_native.supported) return;
    final saved = ref.read(liveConnectionProvider).saved;
    if (enabled && (saved == null || !saved.autoConnect)) return;
    final generation = ++_generation;
    final preferences = LocalDeliveryPreferences(
      connectionId: saved?.id ?? state.preferences.connectionId,
      enabled: enabled,
      backgroundEnabled: state.preferences.backgroundEnabled,
      backgroundIntervalMinutes: state.preferences.backgroundIntervalMinutes,
      backgroundGeneration: state.preferences.backgroundGeneration,
    );
    // In-memory and native opt-out happen before queued persistence/permission work.
    _update(preferences: preferences, busy: true);
    try {
      if (!enabled) await _native.configure(preferences, headless: _headless);
      await _native.enable(false, generation);
      await _serial(() async {
        await ref.read(localDeliveryStoreProvider).save(preferences);
        if (!_alive || generation != _generation) return;
        await _native.configure(preferences, headless: _headless);
        final permission = enabled
            ? await _native.permission(request: true)
            : state.permission;
        if (!_alive || generation != _generation) return;
        await _native.enable(enabled, generation);
        _update(permission: permission, busy: false);
      });
    } catch (_) {
      if (generation == _generation) {
        _update(
          preferences: LocalDeliveryPreferences(
            connectionId: preferences.connectionId,
          ),
          busy: false,
          problem:
              'The setting could not be verified. Delivery is off in this session; retry saving Off before quitting.',
        );
      }
    }
  }

  Future<void> setBackgroundEnabled(bool enabled) async {
    if (!_alive ||
        !state.ready ||
        !ref.read(platformCapabilitiesProvider).backgroundReads) {
      return;
    }
    final saved = ref.read(liveConnectionProvider).saved;
    if (enabled && (saved == null || !saved.autoConnect)) return;
    final bgGeneration = state.preferences.backgroundGeneration + 1;
    final preferences = LocalDeliveryPreferences(
      connectionId: saved?.id ?? state.preferences.connectionId,
      enabled: enabled || state.preferences.enabled,
      backgroundEnabled: enabled,
      backgroundIntervalMinutes: state.preferences.backgroundIntervalMinutes,
      backgroundGeneration: bgGeneration,
    );
    _update(preferences: preferences, busy: true);
    try {
      if (!enabled) await _native.configure(preferences, headless: _headless);
      await _serial(() async {
        await ref.read(localDeliveryStoreProvider).save(preferences);
        if (!_alive) return;
        await _native.configure(preferences, headless: _headless);
        final permission = enabled
            ? await _native.permission(request: true)
            : state.permission;
        await _native.enable(preferences.enabled, ++_generation);
        _update(busy: false, permission: permission);
      });
      if (enabled) {
        await ref
            .read(backgroundSchedulerProvider)
            .schedule(preferences.backgroundIntervalMinutes);
        _update(backgroundScheduled: true);
      } else {
        await ref.read(backgroundSchedulerProvider).cancel();
        _update(backgroundScheduled: false);
      }
    } catch (_) {
      _update(
        busy: false,
        backgroundScheduled: false,
        problem: 'Failed to save background monitoring preference.',
      );
    }
  }

  Future<void> setBackgroundInterval(int minutes) async {
    if (!_alive ||
        !state.ready ||
        !ref.read(platformCapabilitiesProvider).backgroundReads ||
        !state.preferences.backgroundEnabled) {
      return;
    }
    final preferences = LocalDeliveryPreferences(
      connectionId: state.preferences.connectionId,
      enabled: state.preferences.enabled,
      backgroundEnabled: state.preferences.backgroundEnabled,
      backgroundIntervalMinutes: minutes,
      backgroundGeneration: state.preferences.backgroundGeneration + 1,
    );
    _update(preferences: preferences, busy: true);
    try {
      await _serial(() async {
        await ref.read(localDeliveryStoreProvider).save(preferences);
        if (!_alive) return;
        await _native.configure(preferences, headless: _headless);
        _update(busy: false);
      });
      await ref.read(backgroundSchedulerProvider).schedule(minutes);
      _update(backgroundScheduled: true);
    } catch (_) {
      _update(
        busy: false,
        backgroundScheduled: false,
        problem: 'Failed to save interval preference.',
      );
    }
  }

  void setVisible(bool visible) {
    if (!_alive || _visible == visible) return;
    _visible = visible;
    // Invalidate queued delivery at lifecycle boundaries without changing the
    // persisted choice or interrupting a contextual permission request.
    if (!state.busy && state.ready) {
      final generation = ++_generation;
      unawaited(
        _native
            .enable(state.preferences.enabled, generation)
            .catchError((Object _) {}),
      );
    }
  }

  Future<void> refreshPermission() async {
    if (!_native.supported || !state.ready) return;
    try {
      ref.invalidate(backgroundCheckReportProvider);
      _update(permission: await _native.permission(), problem: state.problem);
    } catch (_) {
      _update(
        problem:
            'System notification access is unavailable. The inbox still works.',
      );
    }
  }

  Future<void> preview() async {
    if (!_native.supported || !state.ready || state.busy) return;
    final generation = _generation;
    try {
      final permission = await _native.permission(request: true);
      if (!_alive || generation != _generation) return;
      _update(permission: permission);
      if (permission) await _native.preview();
    } catch (_) {
      _update(
        problem:
            'The local preview could not be delivered. Check system notification settings.',
      );
    }
  }

  Future<void> openSystemSettings() => _native.openSettings();

  Future<void> checkNow() async {
    if (!state.ready || state.busy || !state.preferences.backgroundEnabled) {
      return;
    }
    _update(busy: true);
    try {
      await ref.read(backgroundSchedulerProvider).checkNow();
      ref.invalidate(backgroundCheckReportProvider);
      _update(busy: false);
    } catch (_) {
      _update(
        busy: false,
        problem: 'Android could not schedule a background check. Try again.',
      );
    }
  }

  Future<void> flush() => _tail;

  Future<void> _deliver(List<NoticeEvent> events, int generation) async {
    bool current() =>
        _alive &&
        generation == _generation &&
        state.ready &&
        ((!ref.read(headlessModeProvider) &&
                _visible &&
                state.preferences.enabled) ||
            (ref.read(headlessModeProvider) &&
                state.preferences.backgroundEnabled &&
                state.preferences.enabled));
    if (!current()) return;
    try {
      if (_headless) {
        final latest = await ref.read(localDeliveryStoreProvider).load();
        if (!latest.backgroundEnabled ||
            !latest.enabled ||
            latest.backgroundGeneration !=
                state.preferences.backgroundGeneration ||
            latest.connectionId != state.preferences.connectionId) {
          return;
        }
      }
      final permission = await _native.permission();
      if (!current()) return;
      _update(permission: permission);
      if (!permission) return;
      final live = ref.read(liveConnectionProvider);
      final history = ref.read(notificationHistoryProvider);
      if (!history.ready || live.saved?.autoConnect != true) return;
      final now = ref.read(notificationClockProvider)();
      for (final event in events.take(8)) {
        if (!current()) return;
        if (live.saved?.id != event.connectionId ||
            state.preferences.connectionId != event.connectionId ||
            event.decision != AlertDecision.allowed ||
            !history.ledger.events.any((e) => e.id == event.id) ||
            (history.ledger.preferences[event.connectionId] ??
                        const AlertPreferences())
                    .decide(event.code, now) !=
                AlertDecision.allowed) {
          continue;
        }
        await _native.show(event, generation);
      }
    } catch (_) {
      if (current()) {
        _update(
          problem:
              'System delivery is unavailable. Events remain in the inbox; failed alerts are not replayed.',
        );
      }
    }
  }

  /// Resolve opaque IDs against saved local history; native input cannot supply a route.
  String? takeRoute() {
    final link = state.link;
    if (link == null) return null;
    final live = ref.read(liveConnectionProvider);
    final history = ref.read(notificationHistoryProvider);
    if (live.busy || !history.ready) return null;
    _update(clearLink: true);
    if (link.isPreview) return '/home/notifications?view=history';
    if (live.saved?.id != link.connectionId) return null;
    for (final event in history.ledger.events) {
      if (event.id == link.eventId && event.connectionId == link.connectionId) {
        // The inbox retains evidence and offers the existing validated resource links.
        return '/home/notifications?view=history';
      }
    }
    return '/home/notifications?view=history';
  }
}
