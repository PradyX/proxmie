import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart'
    show companionPrefProvider;
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/maintenance/application/maintenance_controller.dart';
import 'package:proxmie/features/maintenance/domain/maintenance_window.dart';
import 'package:proxmie/features/maintenance/presentation/maintenance_panel.dart';

import '../connections/helpers.dart';

class MemoryPrefStore implements CompanionPrefStore {
  MemoryPrefStore([Map<String, String>? seed]) : values = {...?seed};
  final Map<String, String> values;
  @override
  Future<String?> load(String key) async => values[key];
  @override
  Future<void> save(String key, String value) async => values[key] = value;
}

class FixedConnection extends LiveConnectionController {
  FixedConnection(this.value);
  final LiveConnectionState value;
  @override
  LiveConnectionState build() => value;
}

final saved = fixtureConnection();
final now = DateTime(2026, 10, 5, 12);

String maintenancePrefKey(String connectionId) =>
    'proxmie.maintenance.v1.$connectionId';

String listPayload(Iterable<String> values) =>
    jsonEncode({'schemaVersion': 1, 'values': values.toList()});

ProviderContainer containerFor(MemoryPrefStore store) {
  final container = ProviderContainer(
    overrides: [
      companionPrefProvider.overrideWithValue(store),
      liveConnectionProvider.overrideWith(
        () => FixedConnection(
          LiveConnectionState(saved: saved, phase: LivePhase.connected),
        ),
      ),
    ],
  );
  addTearDown(container.dispose);
  // Kick off the provider so its load is in flight before tests settle.
  container.read(maintenanceProvider);
  return container;
}

Future<void> settle() async {
  for (var i = 0; i < 8; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  group('maintenance window model', () {
    test('status transitions are exact at the boundaries', () {
      final window = MaintenanceWindow(
        id: 'w-1',
        title: 'Upgrade',
        startsAt: now.add(const Duration(hours: 1)),
        expiresAt: now.add(const Duration(hours: 5)),
      );
      expect(
        window.statusAt(now),
        MaintenanceStatus.scheduled,
        reason: 'before the start the window is only planned',
      );
      expect(
        window.statusAt(now.add(const Duration(hours: 1))),
        MaintenanceStatus.active,
        reason: 'at the start the window is active',
      );
      expect(
        window.statusAt(now.add(const Duration(hours: 4, minutes: 59))),
        MaintenanceStatus.active,
      );
      expect(
        window.statusAt(now.add(const Duration(hours: 5))),
        MaintenanceStatus.expired,
        reason: 'at expiry the window stops applying',
      );
      expect(
        window.statusAt(now.add(const Duration(hours: 6))),
        MaintenanceStatus.expired,
      );
    });

    test('a window without a start is active immediately', () {
      final window = MaintenanceWindow(
        id: 'w-1',
        title: 'Now',
        expiresAt: now.add(const Duration(hours: 1)),
      );
      expect(window.statusAt(now), MaintenanceStatus.active);
    });

    test('parse validates title, note, size and the expiry gate', () {
      final ok = MaintenanceWindow.parse(
        title: '  Upgrade pve1  ',
        note: 'Watch backups',
        expiresAt: now.add(const Duration(hours: 4)),
        now: now,
        steps: ['Check backups', '', 'Confirm pve1 responds'],
      );
      expect(ok, isNotNull);
      expect(ok!.title, 'Upgrade pve1');
      expect(ok.note, 'Watch backups');
      expect(ok.statusAt(now), MaintenanceStatus.active);
      expect(ok.steps.length, 2, reason: 'blank lines are not steps');
      expect(ok.doneSteps, 0);

      expect(
        MaintenanceWindow.parse(
          title: '',
          expiresAt: now.add(const Duration(hours: 1)),
          now: now,
        ),
        isNull,
      );
      expect(
        MaintenanceWindow.parse(
          title: 'x' * 81,
          expiresAt: now.add(const Duration(hours: 1)),
          now: now,
        ),
        isNull,
      );
      expect(
        MaintenanceWindow.parse(
          title: 'x',
          note: 'n' * 401,
          expiresAt: now.add(const Duration(hours: 1)),
          now: now,
        ),
        isNull,
      );
      expect(
        MaintenanceWindow.parse(
          title: 'x',
          expiresAt: now,
          now: now,
          steps: const [],
        ),
        isNull,
        reason: 'a window that expires now cannot be created',
      );
      expect(
        MaintenanceWindow.parse(
          title: 'x',
          expiresAt: now.subtract(const Duration(minutes: 1)),
          now: now,
        ),
        isNull,
        reason: 'an already-expired window cannot be created',
      );
      expect(
        MaintenanceWindow.parse(
          title: 'x',
          expiresAt: now.add(const Duration(hours: 1)),
          now: now,
          steps: [for (var i = 0; i < 11; i++) 'step $i'],
        ),
        isNull,
        reason: 'more than ten steps is refused, not truncated',
      );
      expect(
        MaintenanceWindow.parse(
          title: 'x',
          startsAt: now.add(const Duration(hours: 2)),
          expiresAt: now.add(const Duration(hours: 1)),
          now: now,
        ),
        isNull,
        reason: 'a start after the expiry is refused',
      );
    });

    test('fromMap keeps the stored id, expiry and step state', () {
      final window = MaintenanceWindow(
        id: 'seed-1',
        title: 'Upgrade',
        note: 'note',
        expiresAt: now.add(const Duration(hours: 1)),
        steps: const [
          MaintenanceStep(id: 's-1', text: 'Backups', done: true),
          MaintenanceStep(id: 's-2', text: 'Smoke test'),
        ],
      );
      final restored = MaintenanceWindow.fromMap(window.toMap());
      expect(restored!.id, 'seed-1');
      expect(restored.expiresAt.toUtc(), window.expiresAt.toUtc());
      expect(restored.steps.length, 2);
      expect(restored.steps.first.done, isTrue);
      expect(restored.doneSteps, 1);

      expect(MaintenanceWindow.fromMap('nope'), isNull);
      expect(MaintenanceWindow.fromMap({'id': '', 'title': 'x'}), isNull);
      expect(
        MaintenanceWindow.fromMap({
          'id': 'a-1',
          'title': 'x',
          'expiresAt': 'not-a-date',
        }),
        isNull,
      );
      expect(
        MaintenanceWindow.fromMap({
          'id': 'a-1',
          'title': 'x',
          'expiresAt': now.toUtc().toIso8601String(),
          'steps': [
            for (var i = 0; i < 11; i++) {'id': 's$i', 'text': 'x'},
          ],
        }),
        isNull,
      );
    });

    test('an expired stored window still loads and reports expired', () {
      final expired = MaintenanceWindow(
        id: 'old-1',
        title: 'Last week',
        expiresAt: now.subtract(const Duration(days: 2)),
      );
      final restored = MaintenanceWindow.fromMap(expired.toMap());
      expect(restored, isNotNull);
      expect(restored!.statusAt(now), MaintenanceStatus.expired);
    });
  });

  group('maintenance controller', () {
    test(
      'add validates, persists and a fresh container restores the id',
      () async {
        final store = MemoryPrefStore();
        final container = containerFor(store);
        final controller = container.read(maintenanceProvider.notifier);
        final added = await controller.add(
          title: 'Upgrade pve1',
          expiresAt: DateTime.now().add(const Duration(hours: 4)),
          steps: ['Backups green', 'Reboot'],
        );
        expect(added, isTrue);
        final window = container.read(maintenanceProvider).single;
        expect(window.title, 'Upgrade pve1');
        expect(window.steps.length, 2);

        final restored = containerFor(store);
        await settle();
        final restoredWindow = restored.read(maintenanceProvider).single;
        expect(restoredWindow.id, window.id);
        expect(restoredWindow.steps.length, 2);
      },
    );

    test('an expiry in the past is refused and changes nothing', () async {
      final store = MemoryPrefStore();
      final container = containerFor(store);
      final added = await container
          .read(maintenanceProvider.notifier)
          .add(
            title: 'Too late',
            expiresAt: DateTime.now().subtract(const Duration(minutes: 1)),
          );
      expect(added, isFalse);
      expect(container.read(maintenanceProvider), isEmpty);
      expect(store.values[maintenancePrefKey(saved.id)], isNull);
    });

    test('toggleStep flips exactly one step and persists', () async {
      final store = MemoryPrefStore();
      final container = containerFor(store);
      final controller = container.read(maintenanceProvider.notifier);
      await controller.add(
        title: 'Upgrade',
        expiresAt: DateTime.now().add(const Duration(hours: 2)),
        steps: ['Backups green', 'Reboot'],
      );
      final window = container.read(maintenanceProvider).single;
      await controller.toggleStep(window.id, window.steps.first.id);
      final toggled = container.read(maintenanceProvider).single;
      expect(toggled.doneSteps, 1);
      expect(toggled.steps.last.done, isFalse);

      final restored = containerFor(store);
      await settle();
      expect(restored.read(maintenanceProvider).single.doneSteps, 1);
    });

    test('remove drops the window and persists the drop', () async {
      final store = MemoryPrefStore();
      final container = containerFor(store);
      final controller = container.read(maintenanceProvider.notifier);
      await controller.add(
        title: 'Upgrade',
        expiresAt: DateTime.now().add(const Duration(hours: 2)),
      );
      final id = container.read(maintenanceProvider).single.id;
      await controller.remove(id);
      expect(container.read(maintenanceProvider), isEmpty);
      expect(
        await store.load(maintenancePrefKey(saved.id)),
        isNotNull,
        reason: 'the store keeps a schema-1 record even when empty',
      );
    });

    test('the window shortlist is capped', () async {
      final store = MemoryPrefStore();
      final container = containerFor(store);
      final controller = container.read(maintenanceProvider.notifier);
      for (var i = 0; i < 8; i++) {
        await controller.add(
          title: 'Window $i',
          expiresAt: DateTime.now().add(const Duration(hours: 1)),
        );
      }
      expect(container.read(maintenanceProvider).length, 5);
    });

    test('malformed stored entries are dropped, valid ones survive', () async {
      final store = MemoryPrefStore({
        maintenancePrefKey(saved.id): listPayload([
          jsonEncode({
            'id': 'seed-1',
            'title': 'Upgrade',
            'expiresAt': now
                .add(const Duration(hours: 2))
                .toUtc()
                .toIso8601String(),
            'steps': [
              {'id': 's-1', 'text': 'Backups', 'done': true},
            ],
          }),
          'not-json',
          jsonEncode({'id': 'seed-2', 'title': ''}),
        ]),
      });
      final container = containerFor(store);
      await settle();
      final windows = container.read(maintenanceProvider);
      expect(windows.length, 1);
      expect(windows.single.id, 'seed-1');
      expect(windows.single.doneSteps, 1);
    });
  });

  group('maintenance panel', () {
    Widget harness(MemoryPrefStore store) => ProviderScope(
      overrides: [
        companionPrefProvider.overrideWithValue(store),
        liveConnectionProvider.overrideWith(
          () => FixedConnection(
            LiveConnectionState(saved: saved, phase: LivePhase.connected),
          ),
        ),
      ],
      child: const MaterialApp(
        home: Scaffold(body: SingleChildScrollView(child: MaintenancePanel())),
      ),
    );

    testWidgets('shows honest empty state and the add action', (tester) async {
      await tester.pumpWidget(harness(MemoryPrefStore()));
      await tester.pumpAndSettle();
      expect(
        find.textContaining('No maintenance window is planned or running'),
        findsOneWidget,
      );
      expect(find.text('Plan a maintenance window'), findsOneWidget);
    });

    testWidgets('renders status, expiry and a working recovery checklist', (
      tester,
    ) async {
      final store = MemoryPrefStore({
        maintenancePrefKey(saved.id): listPayload([
          jsonEncode({
            'id': 'seed-1',
            'title': 'Upgrade pve1',
            'expiresAt': DateTime.now()
                .add(const Duration(hours: 3))
                .toUtc()
                .toIso8601String(),
            'steps': [
              {'id': 's-1', 'text': 'Confirm backups ran', 'done': false},
              {'id': 's-2', 'text': 'Reboot pve1', 'done': false},
            ],
          }),
          jsonEncode({
            'id': 'seed-2',
            'title': 'Last week',
            'expiresAt': DateTime.now()
                .subtract(const Duration(days: 2))
                .toUtc()
                .toIso8601String(),
          }),
        ]),
      });
      await tester.pumpWidget(harness(store));
      await tester.pumpAndSettle();

      expect(find.text('Upgrade pve1'), findsOneWidget);
      expect(find.text('Active now'), findsOneWidget);
      expect(find.textContaining('Expires in'), findsOneWidget);
      expect(
        find.text('Expired'),
        findsOneWidget,
        reason: 'an expired window stays visible and says so',
      );
      expect(find.textContaining('Expired 2 d'), findsOneWidget);
      expect(find.text('Recovery checklist · 0 of 2 done'), findsOneWidget);

      await tester.tap(
        find.byKey(const ValueKey('maintenance-step/seed-1/s-1')),
      );
      await tester.pumpAndSettle();
      expect(find.text('Recovery checklist · 1 of 2 done'), findsOneWidget);
      final persisted = await StringListPref(
        store: store,
        key: maintenancePrefKey(saved.id),
      ).load();
      final storedWindow = MaintenanceWindow.fromMap(
        jsonDecode(persisted.first) as Object?,
      );
      expect(
        storedWindow!.doneSteps,
        1,
        reason: 'the checked step is persisted, not just shown',
      );
    });

    testWidgets('the dialog refuses an unnamed window and then saves', (
      tester,
    ) async {
      final store = MemoryPrefStore();
      await tester.pumpWidget(harness(store));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Plan a maintenance window'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Start tracking'));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('maintenance-error')), findsOneWidget);
      expect(
        store.values[maintenancePrefKey(saved.id)],
        isNull,
        reason: 'nothing is persisted for an invalid window',
      );

      await tester.enterText(
        find.byKey(const Key('maintenance-title')),
        'Reboot pve1',
      );
      await tester.enterText(
        find.byKey(const Key('maintenance-steps')),
        'Confirm backups ran\nReboot',
      );
      await tester.tap(find.text('Start tracking'));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('maintenance-error')), findsNothing);
      expect(find.text('Reboot pve1'), findsOneWidget);
      expect(find.text('Recovery checklist · 0 of 2 done'), findsOneWidget);
    });
  });
}
