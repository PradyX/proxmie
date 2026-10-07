import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/storage/data/disk_parser.dart';
import 'package:proxmie/features/storage/domain/disk.dart';

void main() {
  group('node disk lists', () {
    test('reads the fields the node reported and sorts by device', () {
      final disks = DiskParser.disks([
        {'devpath': '/dev/nvme0n1', 'model': 'NVMe One', 'size': 1000},
        {
          'devpath': '/dev/sda',
          'vendor': 'Synthetic',
          'model': 'SSD',
          'serial': 'SYNTH0001',
          'size': 512110190,
          'type': 'ssd',
          'used': 'LVM',
          'health': 'PASSED',
        },
      ]);
      expect(disks.map((d) => d.device), ['/dev/nvme0n1', '/dev/sda']);
      final sda = disks.last;
      expect(sda.model, 'SSD');
      expect(sda.serial, 'SYNTH0001');
      expect(sda.size, 512110190);
      expect(sda.used, 'LVM');
      expect(sda.health, 'PASSED');
      expect(sda.label, '/dev/sda · SSD · used by LVM');
      expect(disks.first.label, '/dev/nvme0n1 · NVMe One');
    });

    test('skips unusable rows instead of inventing disks', () {
      final disks = DiskParser.disks([
        'not a disk',
        {'model': 'No device path'},
        {'devpath': 'sda'},
        {'devpath': '/dev/sdb', 'model': 'Second', 'size': -1},
        {'devpath': '/dev/sdb', 'model': 'Duplicate'},
        {'devpath': '/dev/sdc', 'model': 'line\nbreak'},
      ]);
      // Row 4 is a real device with an unusable size, row 6 a real device with
      // an unusable label: the device path is the identity, so it survives and
      // only the field that could not be read is dropped.
      expect(disks.map((d) => d.device), ['/dev/sdb', '/dev/sdc']);
      expect(disks.first.model, 'Second');
      expect(disks.first.size, isNull);
      expect(disks.last.model, isNull);
    });

    test('rejects anything that is not a bounded list', () {
      expect(
        () => DiskParser.disks({'data': []}),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(() => DiskParser.disks(null), throwsA(isA<ConnectionFailure>()));
      expect(
        () => DiskParser.disks(List.filled(513, {'devpath': '/dev/sda'})),
        throwsA(isA<ConnectionFailure>()),
      );
    });
  });

  group('SMART reports', () {
    final checkedAt = DateTime.utc(2026, 10, 7, 12);
    test('reads health, type and attribute rows', () {
      final report = DiskParser.smart(
        {
          'health': 'PASSED',
          'type': 'ata',
          'attributes': [
            {
              'id': 5,
              'name': 'Reallocated_Sector_Ct',
              'value': 100,
              'worst': 100,
              'threshold': 10,
              'raw': '0',
              'flags': 'POSR--',
            },
            'ignored row',
          ],
        },
        device: '/dev/sda',
        checkedAt: checkedAt,
      );
      expect(report.health, SmartHealth.passed);
      expect(report.healthText, 'PASSED');
      expect(report.type, 'ata');
      expect(report.checkedAt, checkedAt);
      expect(report.attributes, hasLength(1));
      final attribute = report.attributes.single;
      expect(attribute.id, 5);
      expect(attribute.name, 'Reallocated_Sector_Ct');
      expect(attribute.value, 100);
      expect(attribute.worst, 100);
      expect(attribute.threshold, 10);
      expect(attribute.raw, '0');
      expect(attribute.flags, 'POSR--');
    });

    test('a failing drive is reported as failing, not as passed', () {
      final report = DiskParser.smart(
        {'health': 'FAILED', 'type': 'ata', 'attributes': []},
        device: '/dev/sdb',
        checkedAt: checkedAt,
      );
      expect(report.health, SmartHealth.failing);
      expect(report.healthText, 'FAILED');
      final unusual = DiskParser.smart(
        {'health': 'somewhere between', 'attributes': []},
        device: '/dev/sdc',
        checkedAt: checkedAt,
      );
      expect(unusual.health, SmartHealth.unknown);
      expect(unusual.healthText, isNull);
    });

    test('rows without health or attributes are not a report', () {
      expect(
        () => DiskParser.smart(
          {'type': 'ata'},
          device: '/dev/sda',
          checkedAt: checkedAt,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        () => DiskParser.smart(
          {'health': 'PASSED'},
          device: '/dev/sda',
          checkedAt: checkedAt,
        ),
        returnsNormally,
      );
    });

    test('refuses a device path that is not one', () {
      for (final device in ['sda', '/dev/', '/dev/sda; rm -rf /', '']) {
        expect(
          () => DiskParser.smart(
            {'health': 'PASSED'},
            device: device,
            checkedAt: checkedAt,
          ),
          throwsA(isA<ConnectionFailure>()),
          reason: device,
        );
      }
    });
  });
}
