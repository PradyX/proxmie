import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/storage/data/backup_task_parser.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';

final backupEpoch = DateTime.utc(2026, 10, 3, 10);
String backupUpid({int sequence = 1, String id = '100', DateTime? start}) =>
    'UPID:alpha:${sequence.toRadixString(16).padLeft(8, '0')}:00000001:${((start ?? backupEpoch).millisecondsSinceEpoch ~/ 1000).toRadixString(16).toUpperCase()}:vzdump:$id:fixture@pve:';
Map<String, Object?> backupRow({
  String status = 'OK',
  int sequence = 1,
  String id = '100',
  DateTime? start,
  bool ended = true,
}) => {
  'upid': backupUpid(sequence: sequence, id: id, start: start),
  'node': 'alpha',
  'type': 'vzdump',
  'id': id,
  'starttime': (start ?? backupEpoch).millisecondsSinceEpoch ~/ 1000,
  if (ended)
    'endtime':
        (start ?? backupEpoch)
            .add(const Duration(seconds: 30))
            .millisecondsSinceEpoch ~/
        1000,
  'status': status,
  'user': 'fixture@pve',
};
Map<String, Object?> backupStatus(
  Map<String, Object?> row, {
  String status = 'stopped',
  String? exit = 'OK',
}) => {
  'upid': row['upid'],
  'node': row['node'],
  'type': row['type'],
  'id': row['id'],
  'starttime': row['starttime'],
  'status': status,
  if (exit != null) 'exitstatus': exit,
};
void main() {
  test('list RUNNING and exact running are separately validated', () {
    final row = backupRow(status: 'RUNNING', ended: false);
    final listed = BackupTaskParser.page([row], 'alpha').tasks.single;
    expect(listed.result, ObservedBackupResult.running);
    expect(listed.verified, false);
    expect(
      BackupTaskParser.status(
        backupStatus(row, status: 'running', exit: null),
        listed,
      ).result,
      ObservedBackupResult.running,
    );
    expect(
      () => BackupTaskParser.status(
        backupStatus(row, status: 'RUNNING', exit: null),
        listed,
      ),
      throwsA(isA<ConnectionFailure>()),
    );
  });
  test(
    'terminal encodings include warnings errors and unknown without raw text',
    () {
      for (final (status, result) in [
        ('OK', ObservedBackupResult.succeeded),
        ('WARNINGS: 2', ObservedBackupResult.warning),
        ('private raw error', ObservedBackupResult.failed),
        ('unexpected status', ObservedBackupResult.unknown),
        ('UNKNOWN', ObservedBackupResult.unknown),
      ]) {
        final row = backupRow(status: status);
        final task = BackupTaskParser.status(
          backupStatus(row, exit: status),
          BackupTaskParser.page([row], 'alpha').tasks.single,
        );
        expect(task.result, result);
        expect(task.verified, true);
        expect(task.durationSeconds, 30);
        expect(task.source, matches(r'^backup:[a-f0-9]{64}$'));
      }
    },
  );
  test('identity cross-node wrong task and mismatched scope are rejected', () {
    final row = backupRow();
    final task = BackupTaskParser.page([row], 'alpha').tasks.single;
    for (final key in ['upid', 'node', 'type', 'id', 'starttime']) {
      final data = backupStatus(row)..[key] = key == 'starttime' ? 0 : 'wrong';
      expect(
        () => BackupTaskParser.status(data, task),
        throwsA(isA<ConnectionFailure>()),
      );
    }
    expect(BackupTaskParser.page([row], 'beta').partial, true);
  });
  test(
    'missing dates invalid ordering duplicates and bad rows mark partial coverage',
    () {
      for (final row in [
        {...backupRow(), 'starttime': null},
        {...backupRow(), 'endtime': 0},
        {...backupRow(), 'upid': 'UPID:alpha:invalid'},
        {...backupRow(), 'id': '101'},
        {...backupRow(), 'type': 'qmstart'},
      ]) {
        expect(BackupTaskParser.page([row], 'alpha').partial, true);
      }
      expect(
        BackupTaskParser.page([backupRow(), backupRow()], 'alpha').partial,
        true,
      );
      expect(
        () => BackupTaskParser.page(List.filled(51, backupRow()), 'alpha'),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );
  test(
    'multi-VM job has no verified per-guest scope and missing end stays unknown',
    () {
      final task = BackupTaskParser.page([
        backupRow(id: ''),
      ], 'alpha').tasks.single;
      expect(task.guestId, null);
      expect(
        BackupTaskParser.page([
          backupRow(ended: false),
        ], 'alpha').tasks.single.result,
        ObservedBackupResult.unknown,
      );
      final active = BackupTaskParser.page([
        backupRow(ended: false, status: 'RUNNING'),
      ], 'alpha').tasks.single;
      final finished = BackupTaskParser.status(
        backupStatus(backupRow()),
        active,
      );
      expect(finished.result, ObservedBackupResult.succeeded);
      expect(finished.endedAt, null);
      expect(finished.durationSeconds, null);
    },
  );
}
