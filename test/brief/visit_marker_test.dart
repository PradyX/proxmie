import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart'
    show companionPrefProvider;
import 'package:proxmie/features/brief/application/visit_marker.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/brief/domain/lab_brief.dart';
import 'package:proxmie/features/brief/domain/visit_marker.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';

import '../connections/helpers.dart';

class CountingPrefStore implements CompanionPrefStore {
  CountingPrefStore([Map<String, String>? seed]) : values = {...?seed};
  final Map<String, String> values;
  int saves = 0;
  @override
  Future<String?> load(String key) async => values[key];
  @override
  Future<void> save(String key, String value) async {
    saves++;
    values[key] = value;
  }
}

class FixedConnection extends LiveConnectionController {
  FixedConnection(this.value);
  final LiveConnectionState value;
  @override
  LiveConnectionState build() => value;
}

final saved = fixtureConnection();
final now = DateTime(2026, 10, 5, 12);

String markerPrefKey(String connectionId) =>
    'proxmie.visit.marker.v1.$connectionId';

String listPayload(Iterable<String> values) =>
    jsonEncode({'schemaVersion': 1, 'values': values.toList()});

VisitSnapshot snapshot({
  int running = 0,
  int stopped = 0,
  int offlineNodes = 0,
  String? backupOutcome,
  DateTime? backupAt,
  int monitoredNodes = 0,
  int journalFindings = 0,
  DateTime? checkedAt,
}) => VisitSnapshot(
  checkedAt: checkedAt ?? now,
  running: running,
  stopped: stopped,
  offlineNodes: offlineNodes,
  backupOutcome: backupOutcome,
  backupAt: backupAt,
  monitoredNodes: monitoredNodes,
  journalFindings: journalFindings,
);

LiveInventory inventoryFixture({
  int running = 0,
  int stopped = 0,
  int offline = 0,
}) => LiveInventory(
  connectionId: saved.id,
  sourceUrl: 'https://primary.example:8006',
  checkedAt: now,
  nodes: [
    for (var i = 0; i < offline; i++)
      LiveNode(
        name: 'down$i',
        status: NodeStatus.offline,
        metrics: const ResourceMetrics(),
      ),
    const LiveNode(
      name: 'pve1',
      status: NodeStatus.online,
      metrics: ResourceMetrics(),
    ),
  ],
  guests: [
    for (var i = 0; i < running; i++)
      LiveGuest(
        connectionId: saved.id,
        id: 100 + i,
        kind: GuestKind.container,
        node: 'pve1',
        name: 'run$i',
        status: GuestStatus.running,
        template: false,
        metrics: const ResourceMetrics(),
      ),
    for (var i = 0; i < stopped; i++)
      LiveGuest(
        connectionId: saved.id,
        id: 200 + i,
        kind: GuestKind.vm,
        node: 'pve1',
        name: 'stop$i',
        status: GuestStatus.stopped,
        template: false,
        metrics: const ResourceMetrics(),
      ),
  ],
);

ProviderContainer containerFor(CountingPrefStore store) {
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
  container.read(visitMarkerProvider);
  return container;
}

Future<void> settle() async {
  for (var i = 0; i < 8; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  group('visit snapshot', () {
    test('fromEvidence summarizes only what was observed', () {
      final older = ObservedBackup(
        taskId: 'a',
        node: 'pve1',
        guestId: 100,
        startedAt: now.subtract(const Duration(hours: 6)),
        result: ObservedBackupResult.failed,
      );
      final newest = ObservedBackup(
        taskId: 'b',
        node: 'pve2',
        guestId: 101,
        startedAt: now.subtract(const Duration(hours: 1)),
        result: ObservedBackupResult.succeeded,
      );
      final result = VisitSnapshot.fromEvidence(
        checkedAt: now,
        inventory: inventoryFixture(running: 3, stopped: 2, offline: 1),
        backupTasks: [older, newest],
        monitoredNodes: 2,
        journalFindings: 4,
      );
      expect(result.running, 3);
      expect(result.stopped, 2);
      expect(result.offlineNodes, 1);
      expect(result.backupOutcome, 'succeeded');
      expect(result.backupAt, newest.startedAt);
      expect(result.monitoredNodes, 2);
      expect(result.journalFindings, 4);
    });

    test('a missing inventory stays zeroed and keeps backup unknown', () {
      final result = VisitSnapshot.fromEvidence(
        checkedAt: now,
        inventory: null,
        backupTasks: const [],
        monitoredNodes: 0,
        journalFindings: 0,
      );
      expect(result.running, 0);
      expect(result.offlineNodes, 0);
      expect(result.backupOutcome, isNull);
      expect(result.backupAt, isNull);
    });

    test('round-trips through storage and rejects partial payloads', () {
      final original = snapshot(
        running: 2,
        stopped: 1,
        offlineNodes: 1,
        backupOutcome: 'warning',
        backupAt: now,
        monitoredNodes: 1,
        journalFindings: 3,
      );
      final restored = VisitSnapshot.fromMap(original.toMap());
      expect(restored, isNotNull);
      expect(restored!.running, 2);
      expect(restored.backupOutcome, 'warning');
      expect(restored.backupAt!.toUtc(), now.toUtc());
      expect(restored.monitoredNodes, 1);
      expect(restored.journalFindings, 3);

      expect(VisitSnapshot.fromMap('nope'), isNull);
      expect(VisitSnapshot.fromMap({}), isNull);
      expect(
        VisitSnapshot.fromMap({
          'checkedAt': 'not-a-date',
          'running': 1,
          'stopped': 0,
          'offlineNodes': 0,
        }),
        isNull,
      );
      expect(
        VisitSnapshot.fromMap({
          'checkedAt': now.toUtc().toIso8601String(),
          'running': -1,
          'stopped': 0,
          'offlineNodes': 0,
        }),
        isNull,
      );
      expect(
        VisitSnapshot.fromMap({
          'checkedAt': now.toUtc().toIso8601String(),
          'running': 0,
          'stopped': 0,
          'offlineNodes': 0,
          'backupOutcome': 'maybe',
        }),
        isNull,
        reason: 'an outcome outside the known set is discarded, not shown',
      );
    });
  });

  group('visit changes', () {
    test('describes count deltas with honest plurals', () {
      expect(describeVisitChanges(snapshot(running: 3), snapshot(running: 5)), [
        '2 more guests running',
      ]);
      expect(describeVisitChanges(snapshot(running: 3), snapshot(running: 4)), [
        '1 more guest running',
      ]);
      expect(describeVisitChanges(snapshot(running: 3), snapshot(running: 2)), [
        '1 fewer guest running',
      ]);
      expect(describeVisitChanges(snapshot(stopped: 1), snapshot(stopped: 4)), [
        '3 more guests stopped',
      ]);
    });

    test('describes node and journal movement', () {
      expect(describeVisitChanges(snapshot(), snapshot(offlineNodes: 1)), [
        '1 more node is not online',
      ]);
      expect(describeVisitChanges(snapshot(offlineNodes: 2), snapshot()), [
        '2 nodes are back online',
      ]);
      expect(
        describeVisitChanges(
          snapshot(monitoredNodes: 0),
          snapshot(monitoredNodes: 1, journalFindings: 3),
        ),
        ['Node journals now monitored on 1 node', '3 new journal findings'],
      );
    });

    test('describes backup movement without inventing a cause', () {
      final firstEvidence = describeVisitChanges(
        snapshot(),
        snapshot(backupOutcome: 'succeeded', backupAt: now),
      );
      expect(firstEvidence, ['First backup evidence appeared (finished OK)']);

      final newer = describeVisitChanges(
        snapshot(
          backupOutcome: 'succeeded',
          backupAt: now.subtract(const Duration(hours: 2)),
        ),
        snapshot(backupOutcome: 'failed', backupAt: now),
      );
      expect(newer, ['New backup: failed']);

      final gone = describeVisitChanges(
        snapshot(backupOutcome: 'succeeded', backupAt: now),
        snapshot(),
      );
      expect(gone, ['Backup evidence is no longer visible']);
    });

    test('is silent when nothing measured changed', () {
      expect(
        describeVisitChanges(
          snapshot(running: 2, backupOutcome: 'succeeded', backupAt: now),
          snapshot(running: 2, backupOutcome: 'succeeded', backupAt: now),
        ),
        isEmpty,
      );
    });

    test('caps the story at four lines', () {
      final lines = describeVisitChanges(
        snapshot(
          running: 1,
          stopped: 5,
          monitoredNodes: 0,
          backupOutcome: 'succeeded',
          backupAt: now.subtract(const Duration(hours: 1)),
        ),
        snapshot(
          running: 4,
          stopped: 1,
          offlineNodes: 2,
          monitoredNodes: 2,
          journalFindings: 5,
          backupOutcome: 'failed',
          backupAt: now,
        ),
      );
      expect(lines.length, 4);
    });
  });

  group('lab brief changes entry', () {
    test('inserts a changes line first with its provenance', () {
      final brief = buildLabBrief(
        previousVisit: snapshot(
          running: 3,
          checkedAt: now.subtract(const Duration(hours: 20)),
        ),
        currentVisit: snapshot(running: 5),
        now: now,
      );
      final entry = brief.entries.first;
      expect(entry.kind, BriefKind.changes);
      expect(
        entry.headline,
        'Since your last visit (${now.subtract(const Duration(hours: 20)).hour.toString().padLeft(2, '0')}:00)',
      );
      expect(entry.detail, contains('2 more guests running'));
      expect(entry.why, contains('last opened Home'));
      expect(entry.lastKnown, isTrue);
      expect(entry.checkedAt, now.subtract(const Duration(hours: 20)));
      expect(entry.route, isNull);
    });

    test('stays silent on a first visit or when nothing changed', () {
      final first = buildLabBrief(currentVisit: snapshot(running: 5), now: now);
      expect(
        first.entries.where((e) => e.kind == BriefKind.changes),
        isEmpty,
        reason: 'a first visit has nothing to compare against',
      );
      final quiet = buildLabBrief(
        previousVisit: snapshot(running: 5),
        currentVisit: snapshot(running: 5),
        now: now,
      );
      expect(
        quiet.entries.where((e) => e.kind == BriefKind.changes),
        isEmpty,
        reason: 'a quiet comparison stays silent rather than claiming health',
      );
    });
  });

  group('visit marker controller', () {
    test('loads the stored previous visit once', () async {
      final store = CountingPrefStore({
        markerPrefKey(saved.id): listPayload([
          jsonEncode(snapshot(running: 7).toMap()),
        ]),
      });
      final container = containerFor(store);
      expect(container.read(visitMarkerProvider), isNull);
      await settle();
      final previous = container.read(visitMarkerProvider);
      expect(previous, isNotNull);
      expect(previous!.running, 7);
    });

    test(
      'records the current visit once and never rewrites previous',
      () async {
        final store = CountingPrefStore({
          markerPrefKey(saved.id): listPayload([
            jsonEncode(snapshot(running: 3).toMap()),
          ]),
        });
        final container = containerFor(store);
        await settle();
        final controller = container.read(visitMarkerProvider.notifier);
        await controller.record(snapshot(running: 5));
        expect(store.saves, 1);

        final stored = await StringListPref(
          store: store,
          key: markerPrefKey(saved.id),
        ).load();
        final storedSnapshot = VisitSnapshot.fromMap(jsonDecode(stored.first));
        expect(storedSnapshot!.running, 5);

        // A second render in the same session must not write again or move the
        // reported previous visit.
        await controller.record(snapshot(running: 6));
        expect(store.saves, 1);
        expect(container.read(visitMarkerProvider)!.running, 3);
      },
    );

    test('ignores a malformed stored snapshot and still records', () async {
      final store = CountingPrefStore({
        markerPrefKey(saved.id): listPayload(['not-json']),
      });
      final container = containerFor(store);
      await settle();
      expect(container.read(visitMarkerProvider), isNull);
      await container.read(visitMarkerProvider.notifier).record(snapshot());
      expect(store.saves, 1);
    });
  });
}
