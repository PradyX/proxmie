import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/storage/data/backup_parser.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../inventory/fixtures.dart';
import 'fixtures.dart';

void main() {
  final target = const StorageTarget('a', 'alpha', 'local');
  BackupSnapshot parse(Object? rows) => BackupParser().parse(
    rows,
    target: target,
    sourceUrl: 'https://synthetic.example:8006',
    checkedAt: DateTime(2026),
  );
  test(
    'storage mounts retain scope, byte units, content and sharing without aggregating shared capacity',
    () {
      final mount = resourceFixture().last;
      final parsed = ResourceParser().parse(
        [
          {...mount, 'shared': 1},
          {...mount, 'node': 'beta', 'id': 'storage/beta/local', 'shared': 1},
        ],
        connectionId: 'a',
        sourceUrl: 'test',
        checkedAt: DateTime(2026),
      );
      expect(parsed.storages, hasLength(2));
      expect(parsed.storages.first.target, target);
      expect(parsed.storages.last.target, isNot(target));
      expect(target, isNot(const StorageTarget('b', 'alpha', 'local')));
      expect(parsed.storages.first.shared, true);
      expect(parsed.storages.first.supportsBackups, true);
      expect(parsed.storages.first.used, 32 * 1073741824);
      expect(parsed.storages.first.free, 68 * 1073741824);
      expect(parsed.storages.first.fraction, .32);
      expect(parsed.partial, false);
    },
  );
  test(
    'unknown/unavailable storage never supplies current use and corrupt capacity is partial',
    () {
      final mount = resourceFixture().last;
      for (final status in ['unknown', 'unavailable', 'future-status']) {
        final parsed = ResourceParser().parse(
          [
            {...mount, 'status': status},
          ],
          connectionId: 'a',
          sourceUrl: 'test',
          checkedAt: DateTime(2026),
        );
        expect(parsed.storages.single.used, null);
        expect(parsed.storages.single.free, null);
      }
      final parsed = ResourceParser().parse(
        [
          {...mount, 'disk': 101 * 1073741824},
          mount,
          {...mount, 'storage': '../bad'},
        ],
        connectionId: 'a',
        sourceUrl: 'test',
        checkedAt: DateTime(2026),
      );
      expect(parsed.storages.single.used, null);
      expect(parsed.skippedRows, 2);
      expect(parsed.invalidMetrics, 1);
    },
  );
  test(
    'backup metadata uses epoch seconds, exact/approximate sizes and nullable protection',
    () {
      final parsed = parse(backupFixture());
      expect(parsed.files, hasLength(2));
      expect(parsed.files.first.guestId, 100);
      expect(
        parsed.files.first.createdAt,
        DateTime.fromMillisecondsSinceEpoch(1790899200000, isUtc: true),
      );
      expect(parsed.files.first.size, 4 * 1073741824);
      expect(parsed.files.first.protected, true);
      expect(parsed.files.last.size, null);
      expect(parsed.files.last.approximateSize, 600 * 1048576);
      expect(parsed.files.last.protected, false);
      expect(parsed.partial, false);
    },
  );
  test(
    'missing fields stay unknown, genuine zero size and epoch timestamp are retained',
    () {
      final parsed = parse([
        {'volid': 'local:backup/unknown'},
        {'volid': 'local:backup/zero', 'size': 0, 'ctime': 0},
      ]);
      expect(parsed.files.first.size, 0);
      expect(parsed.files.first.createdAt, DateTime.utc(1970));
      expect(parsed.files.last.createdAt, null);
      expect(parsed.files.last.protected, null);
      expect(parsed.files.last.guestId, null);
      expect(parsed.partial, false);
    },
  );
  test(
    'malformed records, duplicate/wrong-storage volumes and invalid metadata are explicit partial data',
    () {
      final parsed = parse([
        ...backupFixture(),
        backupFixture().first,
        {'volid': 'other:backup/file'},
        {'volid': 'local:'},
        {'volid': 'local:iso/file', 'content': 'iso'},
        'bad',
        {
          'volid': 'local:backup/bad-metadata',
          'ctime': double.infinity,
          'size': -1,
          'vmid': 0,
          'protected': 'yes',
        },
      ]);
      expect(parsed.files, hasLength(3));
      expect(parsed.skippedRows, 5);
      expect(parsed.invalidFields, 4);
      expect(parsed.files.last.createdAt, null);
      expect(parsed.partial, true);
    },
  );
  test(
    'invalid envelopes fail and route segments cannot inject paths or query parameters',
    () {
      for (final rows in [null, {}, 'bad']) {
        expect(() => parse(rows), throwsA(isA<ConnectionFailure>()));
      }
      expect(parse([]).files, isEmpty);
      for (final value in [
        '../bad',
        'local?content=images',
        'a/b',
        '',
        '.',
        '%2f',
      ]) {
        expect(StorageTarget.validSegment(value), false);
      }
    },
  );
}
