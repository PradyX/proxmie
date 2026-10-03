import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/live_inventory.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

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
    netIn: active ? _integer(row['netin']) : null,
    netOut: active ? _integer(row['netout']) : null,
    diskRead: active ? _integer(row['diskread']) : null,
    diskWrite: active ? _integer(row['diskwrite']) : null,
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
    final storages = <StorageMount>[];
    final seen = <String>{};
    for (final value in data) {
      if (value is! Map || _text(value['type']) == null) {
        skipped++;
        continue;
      }
      final type = value['type'];
      if (type != 'node' &&
          type != 'qemu' &&
          type != 'lxc' &&
          type != 'storage') {
        continue;
      }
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
      } else if (type == 'storage') {
        final storage = _text(value['storage']);
        if (storage == null ||
            !StorageTarget.validSegment(storage) ||
            value['id'] != 'storage/$node/$storage' ||
            !seen.add('storage/$node/$storage')) {
          skipped++;
          continue;
        }
        final status = switch (value['status']) {
          'available' => StorageStatus.available,
          'unavailable' => StorageStatus.unavailable,
          _ => StorageStatus.unknown,
        };
        final used = status == StorageStatus.available
            ? _integer(value['disk'])
            : null;
        final total = _integer(value['maxdisk'], positive: true);
        final inconsistent = used != null && total != null && used > total;
        if (inconsistent) _invalid++;
        final shared = switch (value['shared']) {
          true || 1 => true,
          false || 0 => false,
          _ => null,
        };
        if (value['shared'] != null && shared == null) _invalid++;
        storages.add(
          StorageMount(
            target: StorageTarget(connectionId, node, storage),
            status: status,
            backend: _text(value['plugintype']),
            content: Set.unmodifiable(
              _text(value['content'])
                      ?.split(',')
                      .map((v) => v.trim())
                      .where((v) => v.isNotEmpty) ??
                  <String>[],
            ),
            shared: shared,
            used: inconsistent ? null : used,
            total: total,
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
            pool: _text(value['pool']),
            tags: List.unmodifiable(
              _text(value['tags'])
                      ?.split(';')
                      .map((tag) => tag.trim())
                      .where((tag) => tag.isNotEmpty)
                      .toSet() ??
                  <String>{},
            ),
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
    storages.sort((a, b) {
      final node = a.target.node.compareTo(b.target.node);
      return node != 0 ? node : a.target.storage.compareTo(b.target.storage);
    });
    return LiveInventory(
      connectionId: connectionId,
      sourceUrl: sourceUrl,
      checkedAt: checkedAt,
      nodes: List.unmodifiable(nodes),
      guests: List.unmodifiable(guests),
      storages: List.unmodifiable(storages),
      skippedRows: skipped,
      invalidMetrics: _invalid,
    );
  }
}
