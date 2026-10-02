import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/live_inventory.dart';

/// Parses /cluster/resources; unrelated types are intentionally ignored.
class ResourceParser {
  int _invalid = 0;
  String? _text(Object? value) =>
      value is String &&
          value.isNotEmpty &&
          value.length <= 256 &&
          !RegExp(r'[\x00-\x1f\x7f]').hasMatch(value)
      ? value
      : null;
  int? _integer(Object? value, {bool positive = false}) {
    if (value == null) return null;
    final number = value is num ? value : num.tryParse(value.toString());
    if (positive && number == 0) return null;
    if (number == null ||
        !number.isFinite ||
        number < (positive ? 1 : 0) ||
        number > 9007199254740991 ||
        number != number.roundToDouble()) {
      _invalid++;
      return null;
    }
    return number.toInt();
  }

  double? _cpu(Object? value) {
    if (value == null) return null;
    final number = value is num ? value : num.tryParse(value.toString());
    if (number == null || !number.isFinite || number < 0 || number > 1) {
      _invalid++;
      return null;
    }
    return number.toDouble();
  }

  ResourceMetrics _metrics(Map row, {required bool active}) => ResourceMetrics(
    cpu: active ? _cpu(row['cpu']) : null,
    cpus: _integer(row['maxcpu'], positive: true),
    memory: active ? _integer(row['mem']) : null,
    maxMemory: _integer(row['maxmem'], positive: true),
    disk: active ? _integer(row['disk']) : null,
    maxDisk: _integer(row['maxdisk'], positive: true),
    uptime: active ? _integer(row['uptime']) : null,
  );

  LiveInventory parse(
    Object? data, {
    required String connectionId,
    required String sourceUrl,
    required DateTime checkedAt,
  }) {
    if (data is! List) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The server did not return a valid resource inventory. Check the server and reverse proxy.',
      );
    }
    _invalid = 0;
    var skipped = 0;
    final nodes = <LiveNode>[];
    final guests = <LiveGuest>[];
    final seen = <String>{};
    for (final value in data) {
      if (value is! Map || _text(value['type']) == null) {
        skipped++;
        continue;
      }
      final type = value['type'];
      if (type != 'node' && type != 'qemu' && type != 'lxc') continue;
      final node = _text(value['node']);
      if (node == null ||
          !RegExp(r'^[A-Za-z0-9][A-Za-z0-9_.-]*$').hasMatch(node)) {
        skipped++;
        continue;
      }
      if (type == 'node') {
        if (value['id'] != 'node/$node' || !seen.add('node/$node')) {
          skipped++;
          continue;
        }
        final status = switch (value['status']) {
          'online' => NodeStatus.online,
          'offline' => NodeStatus.offline,
          _ => NodeStatus.unknown,
        };
        nodes.add(
          LiveNode(
            name: node,
            status: status,
            metrics: _metrics(value, active: status == NodeStatus.online),
          ),
        );
      } else {
        final id = _integer(value['vmid'], positive: true);
        if (id == null ||
            value['id'] != '$type/$id' ||
            !seen.add('$type/$id')) {
          skipped++;
          continue;
        }
        final status = switch (value['status']) {
          'running' => GuestStatus.running,
          'stopped' => GuestStatus.stopped,
          _ => GuestStatus.unknown,
        };
        final template = value['template'] == 1 || value['template'] == true;
        guests.add(
          LiveGuest(
            connectionId: connectionId,
            id: id,
            kind: type == 'qemu' ? GuestKind.vm : GuestKind.container,
            node: node,
            name:
                _text(value['name']) ??
                '${type == 'qemu' ? 'VM' : 'Container'} $id',
            status: status,
            template: template,
            lock: _text(value['lock']),
            metrics: _metrics(
              value,
              active: !template && status == GuestStatus.running,
            ),
          ),
        );
      }
    }
    nodes.sort((a, b) => a.name.compareTo(b.name));
    guests.sort((a, b) => a.id.compareTo(b.id));
    return LiveInventory(
      connectionId: connectionId,
      sourceUrl: sourceUrl,
      checkedAt: checkedAt,
      nodes: List.unmodifiable(nodes),
      guests: List.unmodifiable(guests),
      skippedRows: skipped,
      invalidMetrics: _invalid,
    );
  }
}
