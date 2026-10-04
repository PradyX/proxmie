import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/widgets/domain/lab_snapshot.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';
import '../inventory/fixtures.dart';

void main() {
  const id = 'server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  final saved = SavedConnection(
    id: id,
    name: 'Lab',
    primary: ServerAddress.parse('https://private.example:8006'),
    kind: AddressKind.other,
    tokenId: 'private@pve!secret-id',
    primaryFingerprint: 'a' * 64,
  );
  final now = DateTime.utc(2026, 10, 4, 12);
  final snapshot = ResourceParser().parse(
    resourceFixture(),
    connectionId: id,
    sourceUrl: saved.primary.url,
    checkedAt: now,
  );
  final live = LiveConnectionState(saved: saved, phase: LivePhase.disconnected);
  final inventory = LiveInventoryState(snapshot: snapshot, fresh: true);

  Map<String, Object?> project([
    BackupObserverState backup = const BackupObserverState(),
  ]) =>
      labSnapshot(live, inventory, 0, backup: backup)!['backup']!
          as Map<String, Object?>;

  ObservedBackup task({
    required String taskId,
    required ObservedBackupResult result,
    required DateTime startedAt,
    DateTime? endedAt,
    int? guestId,
    String node = 'alpha',
    bool verified = false,
  }) => ObservedBackup(
    taskId: taskId,
    node: node,
    startedAt: startedAt,
    endedAt: endedAt,
    guestId: guestId,
    result: result,
    verified: verified,
  );

  test('a running task wins and maps its guest by ID', () {
    final backup = project(
      BackupObserverState(
        connectionId: id,
        sourceUrl: saved.primary.url,
        checkedAt: now,
        tasks: [
          task(
            taskId: 'finished',
            result: ObservedBackupResult.succeeded,
            startedAt: now.subtract(const Duration(hours: 8)),
            endedAt: now.subtract(const Duration(hours: 7)),
            guestId: 100,
            verified: true,
          ),
          task(
            taskId: 'current',
            result: ObservedBackupResult.running,
            startedAt: now.subtract(const Duration(minutes: 2)),
            guestId: 101,
          ),
        ],
        coverage: [
          BackupCoverage(
            node: 'alpha',
            from: now.subtract(const Duration(days: 7)),
            through: now,
            complete: true,
          ),
        ],
      ),
    );
    expect(backup['status'], 'running');
    expect(backup['reason'], isNull);
    expect(backup['guestId'], 'container-101');
    expect(backup['guestName'], 'Garden');
    expect(backup['node'], 'alpha');
    expect(backup['endedAt'], isNull);
    expect(backup['startedAt'], isNotNull);
    expect(backup['coverage'], 'complete');
  });

  test('the most recent terminal result carries time and duration', () {
    final backup = project(
      BackupObserverState(
        connectionId: id,
        sourceUrl: saved.primary.url,
        checkedAt: now,
        tasks: [
          task(
            taskId: 'older',
            result: ObservedBackupResult.failed,
            startedAt: now.subtract(const Duration(days: 1)),
            endedAt: now
                .subtract(const Duration(days: 1))
                .add(const Duration(minutes: 5)),
            guestId: 103,
            verified: true,
          ),
          task(
            taskId: 'newer',
            result: ObservedBackupResult.succeeded,
            startedAt: now.subtract(const Duration(hours: 3)),
            endedAt: now
                .subtract(const Duration(hours: 3))
                .add(const Duration(minutes: 12, seconds: 4)),
            guestId: 100,
            verified: true,
          ),
        ],
        coverage: [
          BackupCoverage(
            node: 'alpha',
            from: now.subtract(const Duration(days: 7)),
            through: now,
            complete: false,
          ),
        ],
      ),
    );
    expect(backup['status'], 'succeeded');
    expect(backup['guestId'], 'vm-100');
    expect(backup['guestName'], 'Atlas');
    expect(backup['durationSeconds'], 724);
    expect(backup['coverage'], 'partial');
  });

  test('no visible task stays unknown, never "no backup happened"', () {
    expect(project()['status'], 'unknown');
    expect(project()['coverage'], 'unknown');
    expect(project()['guestId'], isNull);
    final covered = project(
      BackupObserverState(
        connectionId: id,
        sourceUrl: saved.primary.url,
        checkedAt: now,
        coverage: [
          BackupCoverage(
            node: 'alpha',
            from: now.subtract(const Duration(days: 7)),
            through: now,
            complete: true,
          ),
        ],
      ),
    );
    expect(covered['status'], 'unknown');
    expect(covered['coverage'], 'complete');
  });

  test('permission and reachability failures stay explainable and private', () {
    for (final (problem, reason) in [
      (ConnectionProblem.permission, 'permission'),
      (ConnectionProblem.unreachable, 'unreachable'),
      (ConnectionProblem.authentication, 'unreachable'),
    ]) {
      final backup = project(
        BackupObserverState(
          connectionId: id,
          sourceUrl: saved.primary.url,
          failure: ConnectionFailure(problem, 'PRIVATE RAW ERROR'),
        ),
      );
      expect(backup['status'], 'unavailable');
      expect(backup['reason'], reason);
      expect(jsonEncode(backup), isNot(contains('PRIVATE')));
      expect(jsonEncode(backup), isNot(contains('private.example')));
    }
    // A current read problem does not erase the last observed evidence.
    final retained = project(
      BackupObserverState(
        connectionId: id,
        sourceUrl: saved.primary.url,
        failure: const ConnectionFailure(
          ConnectionProblem.permission,
          'PRIVATE RAW ERROR',
        ),
        tasks: [
          task(
            taskId: 'earlier',
            result: ObservedBackupResult.warning,
            startedAt: now.subtract(const Duration(hours: 4)),
            endedAt: now.subtract(const Duration(hours: 4)),
            guestId: 100,
            verified: true,
          ),
        ],
      ),
    );
    expect(retained['status'], 'warning');
    expect(retained['reason'], 'permission');
  });

  test('foreign connection or route evidence never leaks', () {
    for (final foreign in [
      BackupObserverState(
        connectionId: 'other',
        sourceUrl: saved.primary.url,
        checkedAt: now,
        tasks: [
          task(
            taskId: 'x',
            result: ObservedBackupResult.succeeded,
            startedAt: now,
            endedAt: now,
            guestId: 100,
            verified: true,
          ),
        ],
      ),
      BackupObserverState(
        connectionId: id,
        sourceUrl: 'https://elsewhere:8006',
        checkedAt: now,
        tasks: [
          task(
            taskId: 'x',
            result: ObservedBackupResult.succeeded,
            startedAt: now,
            endedAt: now,
            guestId: 100,
            verified: true,
          ),
        ],
      ),
    ]) {
      final backup = project(foreign);
      expect(backup['status'], 'unknown');
      expect(backup['coverage'], 'unknown');
      expect(backup['guestId'], isNull);
      expect(backup['guestName'], isNull);
      expect(backup['node'], isNull);
    }
  });
}
