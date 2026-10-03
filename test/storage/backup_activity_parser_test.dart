import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/storage/data/backup_activity_parser.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'fixtures.dart';

void main() {
  BackupSnapshot parse(Object? data) => BackupActivityParser().parse(
    data,
    target: const StorageTarget('a', 'alpha', 'local'),
    sourceUrl: 'test',
    checkedAt: DateTime(2026),
  );
  test(
    'recent activity filters backup tasks, keeps scope and reported outcomes without copying raw errors',
    () {
      final snapshot = parse([
        ...activityFixture(),
        {'type': 'qmstart', 'upid': 'ignored'},
      ]);
      expect(snapshot.activities, hasLength(2));
      expect(snapshot.activities.first.guestId, 100);
      expect(snapshot.activities.first.outcome, BackupOutcome.reportedOk);
      expect(snapshot.activities.last.guestId, null);
      expect(snapshot.activities.last.outcome, BackupOutcome.reportedError);
      expect(snapshot.files, isEmpty);
      expect(snapshot.partial, false);
    },
  );
  test(
    'missing status and inconsistent timestamps stay unconfirmed; only explicit running is reported running',
    () {
      final row = activityFixture().first;
      expect(
        parse([
          {...row, 'endtime': null, 'status': null},
        ]).activities.single.outcome,
        BackupOutcome.unknown,
      );
      expect(
        parse([
          {...row, 'endtime': null, 'status': 'running'},
        ]).activities.single.outcome,
        BackupOutcome.running,
      );
      final invalid = parse([
        {...row, 'endtime': 0},
      ]);
      expect(invalid.activities.single.outcome, BackupOutcome.unknown);
      expect(invalid.activities.single.endedAt, null);
      expect(invalid.partial, true);
    },
  );
  test(
    'recent list uppercase running, warnings and unknown match upstream encodings',
    () {
      final row = activityFixture().first;
      expect(
        parse([
          {...row, 'status': 'RUNNING', 'endtime': null},
        ]).activities.single.outcome,
        BackupOutcome.running,
      );
      expect(
        parse([
          {...row, 'status': 'WARNINGS: 2'},
        ]).activities.single.outcome,
        BackupOutcome.reportedWarning,
      );
      expect(
        parse([
          {...row, 'status': 'unexpected status'},
        ]).activities.single.outcome,
        BackupOutcome.unknown,
      );
    },
  );
  test(
    'malformed and duplicate activity is partial and invalid whole replies fail',
    () {
      final snapshot = parse([
        ...activityFixture(),
        activityFixture().first,
        'bad',
        {'type': 'vzdump', 'node': '../bad', 'upid': 'UPID:unsafe'},
      ]);
      expect(snapshot.activities, hasLength(2));
      expect(snapshot.skippedRows, 3);
      expect(snapshot.partial, true);
      expect(() => parse({}), throwsA(isA<ConnectionFailure>()));
      expect(parse([]).activities, isEmpty);
    },
  );
}
