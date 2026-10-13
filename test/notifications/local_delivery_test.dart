import 'dart:async';
import 'dart:convert';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/services.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/connections/application/headless_mode.dart';
import 'package:proxmie/features/notifications/data/background_scheduler.dart';
import 'package:proxmie/features/notifications/application/local_delivery_controller.dart';
import 'package:proxmie/features/notifications/application/notification_commits.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/data/local_delivery_store.dart';
import 'package:proxmie/features/notifications/data/system_alerts.dart';
import 'package:proxmie/features/notifications/domain/local_delivery.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';

class MemoryDeliveryStore implements LocalDeliveryStore {
  LocalDeliveryPreferences preferences = const LocalDeliveryPreferences();
  bool failLoad = false, failSave = false;
  @override
  Future<LocalDeliveryPreferences> load() async {
    if (failLoad) throw const FormatException();
    return preferences;
  }

  @override
  Future<void> save(LocalDeliveryPreferences value) async {
    if (failSave) throw const FormatException();
    preferences = value;
  }
}

class FakeAlerts implements SystemAlerts {
  @override
  bool supported = true;
  bool granted = true, enabled = false;
  int generation = -1, requests = 0, previews = 0;
  final shown = <NoticeEvent>[];
  Completer<bool>? pendingPermission;
  LocalAlertLink? launch;
  late void Function(LocalAlertLink) open;
  @override
  Future<LocalAlertLink?> initialize(
    void Function(LocalAlertLink) onOpen,
  ) async {
    open = onOpen;
    return launch;
  }

  @override
  Future<bool> permission({bool request = false}) async {
    if (request) requests++;
    return pendingPermission == null
        ? granted
        : await pendingPermission!.future;
  }

  @override
  Future<void> enable(bool value, int next) async {
    if (next >= generation) {
      generation = next;
      enabled = value;
    }
  }

  @override
  Future<void> show(NoticeEvent event, int next) async {
    if (enabled && next == generation) shown.add(event);
  }

  @override
  Future<void> preview() async {
    previews++;
  }

  @override
  Future<void> configure(
    LocalDeliveryPreferences preferences, {
    required bool headless,
  }) async {}
  @override
  Future<void> openSettings() async {}

  @override
  void dispose() {}
}

class FixedConnection extends LiveConnectionController {
  @override
  LiveConnectionState build() => LiveConnectionState(
    saved: fixtureConnection(),
    phase: LivePhase.connected,
  );
  void disable() => state = LiveConnectionState(
    saved: fixtureConnection(autoConnect: false),
    phase: LivePhase.disconnected,
  );
  void removeFixture() => state = const LiveConnectionState();
}

class FakeScheduler implements BackgroundScheduler {
  final intervals = <int>[];
  int cancellations = 0, checks = 0;
  @override
  Future<void> schedule(int minutes) async => intervals.add(minutes);
  @override
  Future<void> checkNow() async => checks++;
  @override
  Future<void> cancel() async => cancellations++;
}

class FixedHistory extends NotificationHistoryController {
  FixedHistory(this.ledger);
  final NotificationLedger ledger;
  @override
  NotificationHistoryState build() =>
      NotificationHistoryState(ledger: ledger, ready: true);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final owner = fixtureConnection().id;
  final event = fixtureNotificationHistory().events.firstWhere(
    (e) =>
        e.decision == AlertDecision.allowed &&
        e.code.severity == NoticeSeverity.warning,
  );
  Future<void> flush() async {
    for (var i = 0; i < 10; i++) {
      await Future<void>.delayed(Duration.zero);
    }
  }

  late ProviderContainer container;
  late FakeAlerts native;
  late MemoryDeliveryStore store;
  late FakeScheduler scheduler;
  Future<LocalDeliveryController> boot({
    bool enabled = false,
    bool failLoad = false,
    bool granted = true,
    bool background = false,
    bool headless = false,
    LocalAlertLink? link,
    AlertPreferences? preferences,
  }) async {
    native = FakeAlerts()
      ..granted = granted
      ..launch = link;
    scheduler = FakeScheduler();
    store = MemoryDeliveryStore()
      ..failLoad = failLoad
      ..preferences = LocalDeliveryPreferences(
        connectionId: owner,
        enabled: enabled,
        backgroundEnabled: background,
        backgroundGeneration: 2,
      );
    container = ProviderContainer(
      overrides: [
        headlessModeProvider.overrideWithValue(headless),
        platformCapabilitiesProvider.overrideWithValue(
          PlatformCapabilities.forOperatingSystem('android'),
        ),
        backgroundSchedulerProvider.overrideWithValue(scheduler),
        systemAlertsProvider.overrideWithValue(native),
        localDeliveryStoreProvider.overrideWithValue(store),
        liveConnectionProvider.overrideWith(FixedConnection.new),
        notificationHistoryProvider.overrideWith(
          () => FixedHistory(
            NotificationLedger(
              events: [event],
              preferences: {owner: preferences ?? const AlertPreferences()},
            ),
          ),
        ),
        notificationClockProvider.overrideWithValue(
          () => DateTime.utc(2026, 10, 4),
        ),
      ],
    );
    addTearDown(container.dispose);
    final controller = container.read(localDeliveryProvider.notifier);
    await flush();
    return controller;
  }

  void commit() => container.read(notificationCommitsProvider).add([event]);

  test(
    'restored background preference repairs its schedule without asking permission',
    () async {
      await boot(enabled: true, background: true);
      expect(scheduler.intervals, [30]);
      expect(native.requests, 0);
    },
  );
  test('background engines do not reschedule themselves', () async {
    await boot(enabled: true, background: true, headless: true);
    expect(scheduler.intervals, isEmpty);
    commit();
    await flush();
    expect(native.shown, [event]);
  });
  test(
    'headless delivery rechecks opt-out before posting a queued commit',
    () async {
      await boot(enabled: true, background: true, headless: true);
      store.preferences = LocalDeliveryPreferences(
        connectionId: owner,
        enabled: true,
      );
      commit();
      await flush();
      expect(native.shown, isEmpty);
    },
  );
  test(
    'enabling background monitoring also enables permission-controlled alerts',
    () async {
      final controller = await boot();
      await controller.setBackgroundEnabled(true);
      expect(store.preferences.enabled, true);
      expect(store.preferences.backgroundEnabled, true);
      expect(native.requests, 1);
      expect(scheduler.intervals, [30]);
      await controller.checkNow();
      expect(scheduler.checks, 1);
      await controller.setBackgroundEnabled(false);
      expect(scheduler.cancellations, 1);
    },
  );
  test(
    'preview tap opens History without supplying a server or action',
    () async {
      final controller = await boot(link: const LocalAlertLink.preview());
      expect(controller.takeRoute(), '/home/notifications?view=history');
      expect(controller.takeRoute(), isNull);
    },
  );

  test('schema defaults, round trip and corrupt/newer preservation', () {
    expect(const LocalDeliveryPreferences().enabled, false);
    final p = LocalDeliveryPreferences(connectionId: owner, enabled: true);
    expect(LocalDeliveryPreferences.decode(p.encode()).connectionId, owner);
    for (final raw in [
      '{}',
      '{',
      jsonEncode({'schemaVersion': 3, 'enabled': false}),
      jsonEncode({'schemaVersion': 1, 'enabled': true, 'connectionId': null}),
      jsonEncode({
        'schemaVersion': 1,
        'enabled': 'true',
        'connectionId': owner,
      }),
    ]) {
      expect(() => LocalDeliveryPreferences.decode(raw), throwsFormatException);
    }
  });
  test('opaque links accept IDs and reject routes or malformed IDs', () {
    expect(
      LocalAlertLink.parse({'connectionId': owner, 'eventId': event.id}),
      isNotNull,
    );
    expect(
      LocalAlertLink.parse({
        'connectionId': owner,
        'eventId': '/guests/100/start',
      }),
      isNull,
    );
    expect(
      LocalAlertLink.parse({'connectionId': 'other', 'eventId': event.id}),
      isNull,
    );
  });
  test('restored Off neither requests permission nor posts history', () async {
    await boot();
    commit();
    await flush();
    expect(native.requests, 0);
    expect(native.shown, isEmpty);
    expect(native.enabled, false);
  });
  test(
    'restored On does not replay history; only a new committed event posts',
    () async {
      await boot(enabled: true);
      expect(native.shown, isEmpty);
      expect(native.requests, 0);
      commit();
      await flush();
      expect(native.shown, [event]);
    },
  );
  test(
    'permission denial preserves preference and inbox without posting',
    () async {
      final controller = await boot(granted: false);
      await controller.setEnabled(true);
      commit();
      await flush();
      expect(store.preferences.enabled, true);
      expect(native.requests, 1);
      expect(native.shown, isEmpty);
      expect(container.read(notificationHistoryProvider).ledger.events, [
        event,
      ]);
    },
  );
  test(
    'local preview stays Off and does not write delivery preferences',
    () async {
      final controller = await boot();
      await controller.preview();
      expect(native.previews, 1);
      expect(native.requests, 1);
      expect(store.preferences.enabled, false);
    },
  );
  test(
    'Off rejects an in-flight permission result and survives restoration',
    () async {
      final controller = await boot(enabled: true);
      native.pendingPermission = Completer<bool>();
      commit();
      await flush();
      final off = controller.setEnabled(false);
      await flush();
      expect(native.enabled, false);
      native.pendingPermission!.complete(true);
      await off;
      await flush();
      expect(native.shown, isEmpty);
      expect(store.preferences.enabled, false);
    },
  );
  test('Off wins while enable is waiting for contextual permission', () async {
    final controller = await boot();
    native.pendingPermission = Completer<bool>();
    final on = controller.setEnabled(true);
    await flush();
    final off = controller.setEnabled(false);
    await flush();
    native.pendingPermission!.complete(true);
    await Future.wait([on, off]);
    expect(native.enabled, false);
    expect(store.preferences.enabled, false);
  });
  test('failed verified save leaves native delivery Off', () async {
    final controller = await boot();
    store.failSave = true;
    await controller.setEnabled(true);
    commit();
    await flush();
    expect(native.enabled, false);
    expect(native.requests, 0);
    expect(container.read(localDeliveryProvider).problem, isNotNull);
  });
  test(
    'corrupt settings leave delivery unavailable and preserve saved choice',
    () async {
      await boot(enabled: true, failLoad: true);
      expect(container.read(localDeliveryProvider).ready, false);
      expect(native.enabled, false);
      expect(store.preferences.enabled, true);
    },
  );
  test(
    'current mute rules suppress even previously eligible committed events',
    () async {
      await boot(
        enabled: true,
        preferences: AlertPreferences(muted: {event.code.category}),
      );
      commit();
      await flush();
      expect(native.shown, isEmpty);
    },
  );
  test(
    'explicit disconnect persists Off and cancels native delivery',
    () async {
      await boot(enabled: true);
      (container.read(liveConnectionProvider.notifier) as FixedConnection)
          .disable();
      await flush();
      expect(store.preferences.enabled, false);
      expect(native.enabled, false);
    },
  );
  test(
    'connection removal rejects notification link and turns alerts Off',
    () async {
      final controller = await boot(
        enabled: true,
        link: LocalAlertLink(owner, event.id),
      );
      (container.read(liveConnectionProvider.notifier) as FixedConnection)
          .removeFixture();
      await flush();
      expect(controller.takeRoute(), isNull);
      expect(store.preferences.enabled, false);
    },
  );
  test(
    'matching launch opens read-only inbox; wrong server never resolves',
    () async {
      final controller = await boot(link: LocalAlertLink(owner, event.id));
      expect(controller.takeRoute(), '/home/notifications?view=history');
      expect(controller.takeRoute(), isNull);
      native.open(
        LocalAlertLink('server-${List.filled(32, 'b').join()}', event.id),
      );
      expect(controller.takeRoute(), isNull);
    },
  );

  test('a failed preference save can be recovered by saving Off', () async {
    final controller = await boot(enabled: true);
    store.failSave = true;
    await controller.setEnabled(false);
    expect(store.preferences.enabled, true);
    expect(native.enabled, false);
    store.failSave = false;
    await controller.setEnabled(false);
    expect(store.preferences.enabled, false);
    expect(container.read(localDeliveryProvider).problem, isNull);
  });
  test(
    'retry loads preserved settings without requesting permission or replaying events',
    () async {
      final controller = await boot(enabled: true, failLoad: true);
      store.failLoad = false;
      await controller.retryRestore();
      expect(container.read(localDeliveryProvider).ready, true);
      expect(native.requests, 0);
      expect(native.shown, isEmpty);
    },
  );
  test(
    'hidden apps reject queued delivery across a foreground return',
    () async {
      final controller = await boot(enabled: true);
      native.pendingPermission = Completer<bool>();
      commit();
      await flush();
      controller.setVisible(false);
      controller.setVisible(true);
      native.pendingPermission!.complete(true);
      await flush();
      expect(native.shown, isEmpty);
      native.pendingPermission = null;
      commit();
      await flush();
      expect(native.shown, [event]);
    },
  );
  group('verified secure delivery preferences', () {
    final values = <String, String>{};
    var discard = false;
    setUp(() {
      values.clear();
      discard = false;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            (call) async {
              final args = call.arguments as Map;
              final key = args['key'] as String;
              if (call.method == 'read') return values[key];
              if (call.method == 'write') {
                if (!discard) values[key] = args['value'] as String;
                return null;
              }
              throw UnsupportedError(call.method);
            },
          );
    });
    tearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            null,
          ),
    );
    test(
      'fresh store restores verified Off without changing other keys',
      () async {
        values['unrelated.secret'] = 'synthetic-only';
        final store = SecureLocalDeliveryStore();
        expect((await store.load()).enabled, false);
        await store.save(
          LocalDeliveryPreferences(connectionId: owner, enabled: true),
        );
        await store.save(LocalDeliveryPreferences(connectionId: owner));
        expect((await SecureLocalDeliveryStore().load()).enabled, false);
        expect(values['unrelated.secret'], 'synthetic-only');
        discard = true;
        await expectLater(
          store.save(
            LocalDeliveryPreferences(connectionId: owner, enabled: true),
          ),
          throwsFormatException,
        );
        expect((await store.load()).enabled, false);
      },
    );
    test('unsupported persisted record is not reset or overwritten', () async {
      const raw = '{"schemaVersion":99,"enabled":true}';
      values[SecureLocalDeliveryStore.key] = raw;
      await expectLater(
        SecureLocalDeliveryStore().load(),
        throwsFormatException,
      );
      expect(values[SecureLocalDeliveryStore.key], raw);
    });
  });

  test(
    'history commit bus publishes only after a verified save and never on load',
    () async {
      final historyStore = MemoryNotificationStore();
      container = ProviderContainer(
        overrides: [
          notificationStoreProvider.overrideWithValue(historyStore),
          notificationObservationsProvider.overrideWithValue(null),
        ],
      );
      addTearDown(container.dispose);
      final commits = <List<NoticeEvent>>[];
      final sub = container
          .read(notificationCommitsProvider)
          .stream
          .listen(commits.add);
      addTearDown(sub.cancel);
      final controller = container.read(notificationHistoryProvider.notifier);
      await controller.restore();
      expect(commits, isEmpty);
      controller.setVisible(true);
      final now = DateTime.utc(2026, 10, 4);
      await controller.observe(
        ObservationBatch(owner, now, [
          NoticeObservation('connection', EventCode.connected, now),
        ]),
      );
      commits.clear();
      historyStore.pendingSave = Completer<void>();
      final pending = controller.observe(
        ObservationBatch(owner, now.add(const Duration(minutes: 1)), [
          NoticeObservation(
            'connection',
            EventCode.connectionFailed,
            now.add(const Duration(minutes: 1)),
          ),
        ]),
      );
      await flush();
      expect(commits, isEmpty);
      historyStore.pendingSave!.complete();
      expect(await pending, true);
      await flush();
      expect(commits.single.single.code, EventCode.connectionFailed);
      commits.clear();
      historyStore.failSave = true;
      expect(
        await controller.observe(
          ObservationBatch(owner, now.add(const Duration(minutes: 2)), [
            NoticeObservation(
              'connection',
              EventCode.connected,
              now.add(const Duration(minutes: 2)),
            ),
          ]),
        ),
        false,
      );
      await flush();
      expect(commits, isEmpty);
    },
  );
}
