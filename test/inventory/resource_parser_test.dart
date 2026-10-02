import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'fixtures.dart';

void main() {
  LiveInventory parse(Object? data, {String connection = 'a'}) =>
      ResourceParser().parse(
        data,
        connectionId: connection,
        sourceUrl: 'https://synthetic.example:8006',
        checkedAt: DateTime(2026),
      );
  test(
    'parses bytes, fractions, uptime, templates, locks and optional fields without inventing metrics',
    () {
      final data = parse(resourceFixture());
      expect(data.nodes, hasLength(2));
      expect(data.guests, hasLength(4));
      expect(data.nodes.first.metrics.cpu, .25);
      expect(data.nodes.first.metrics.memory, 4 * 1073741824);
      expect(data.nodes.first.metrics.uptime, 90061);
      expect(data.nodes.last.status, NodeStatus.offline);
      expect(data.nodes.last.metrics.cpu, isNull);
      expect(data.guests[1].metrics.memory, isNull);
      expect(data.guests[1].metrics.maxMemory, 1073741824);
      expect(data.running, 1);
      expect(data.stopped, 1);
      expect(data.unknown, 1);
      expect(data.guests.last.lock, 'backup');
      expect(data.guests[2].metrics.maxMemory, isNull);
      expect(data.partial, isFalse);
    },
  );
  test(
    'unrecognized status stays unknown and missing values stay null; genuine zero is retained',
    () {
      final fixture = resourceFixture();
      fixture.first.remove('mem');
      fixture.first['cpu'] = 0;
      fixture[2]['status'] = 'future-state';
      final data = parse(fixture);
      expect(data.nodes.first.metrics.cpu, 0);
      expect(data.nodes.first.metrics.memory, isNull);
      expect(data.onlineTotals.memory, isNull);
      expect(data.guests.first.status, GuestStatus.unknown);
      expect(data.stopped, 1);
    },
  );
  test(
    'bad records and metrics are partial, duplicate IDs cannot replace an existing resource',
    () {
      final fixture = resourceFixture();
      fixture.first['cpu'] = double.nan;
      fixture.first['maxmem'] = -1;
      final data = parse([
        ...fixture,
        {'type': 'qemu', 'id': 'qemu/999', 'vmid': 100, 'node': 'alpha'},
        fixture[2],
        'invalid',
        {'type': 'node', 'node': 'unsafe/name', 'id': 'node/unsafe/name'},
      ]);
      expect(data.skippedRows, 4);
      expect(data.invalidMetrics, 2);
      expect(data.guests, hasLength(4));
      expect(data.nodes.first.metrics.cpu, isNull);
      expect(data.partial, isTrue);
    },
  );
  test(
    'invalid envelope fails instead of becoming an empty healthy inventory',
    () {
      for (final invalid in [null, {}, 'error', 0]) {
        expect(() => parse(invalid), throwsA(isA<ConnectionFailure>()));
      }
      expect(parse([]).nodes, isEmpty);
    },
  );
  test(
    'identity includes connection and guest type; overview CPU is capacity weighted',
    () {
      final fixture = resourceFixture();
      fixture[1].addAll({
        'status': 'online',
        'cpu': .75,
        'maxcpu': 24,
        'mem': 1073741824,
        'maxmem': 4 * 1073741824,
      });
      final data = parse([
        ...fixture,
        {'type': 'lxc', 'id': 'lxc/100', 'vmid': 100, 'node': 'alpha'},
      ]);
      expect(data.onlineTotals.cpu, .625);
      expect(data.onlineTotals.memory, 5 * 1073741824);
      expect(data.guests.map((g) => g.key).toSet(), hasLength(5));
      expect(
        data.guests.first.key,
        isNot(parse(fixture, connection: 'b').guests.first.key),
      );
    },
  );
}
