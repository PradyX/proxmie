import 'dart:async';
import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../connections/helpers.dart';

List<Map<String, Object?>> resourceFixture() => [
  {
    'id': 'node/alpha',
    'type': 'node',
    'node': 'alpha',
    'status': 'online',
    'cpu': .25,
    'maxcpu': 8,
    'mem': 4 * 1073741824,
    'maxmem': 16 * 1073741824,
    'disk': 10 * 1073741824,
    'maxdisk': 100 * 1073741824,
    'uptime': 90061,
  },
  {
    'id': 'node/beta',
    'type': 'node',
    'node': 'beta',
    'status': 'offline',
    'cpu': .9,
    'mem': 12345,
  },
  {
    'id': 'qemu/100',
    'type': 'qemu',
    'vmid': 100,
    'node': 'alpha',
    'name': 'Atlas',
    'status': 'running',
    'cpu': .1,
    'maxcpu': 2,
    'mem': 3 * 1073741824,
    'maxmem': 4 * 1073741824,
    'maxdisk': 32 * 1073741824,
    'uptime': 3601,
    'netin': 12 * 1048576,
    'netout': 8 * 1048576,
    'diskread': 32 * 1048576,
    'diskwrite': 4 * 1048576,
    'pool': 'Services',
    'tags': ' web ;production;web;',
  },
  {
    'id': 'lxc/101',
    'type': 'lxc',
    'vmid': 101,
    'node': 'alpha',
    'name': 'Garden',
    'status': 'stopped',
    'cpu': .9,
    'mem': 12345,
    'maxmem': 1073741824,
    'maxcpu': 1,
    'maxdisk': 8 * 1073741824,
    'netin': 999,
    'netout': 999,
    'diskread': 999,
    'diskwrite': 999,
  },
  {
    'id': 'qemu/102',
    'type': 'qemu',
    'vmid': 102,
    'node': 'alpha',
    'name': 'Base image',
    'status': 'stopped',
    'template': 1,
    'maxcpu': 0,
    'maxmem': 0,
    'maxdisk': 0,
  },
  {
    'id': 'lxc/103',
    'type': 'lxc',
    'vmid': 103,
    'node': 'beta',
    'name': 'Uncertain',
    'status': 'unknown',
    'lock': 'backup',
  },
  {
    'id': 'storage/alpha/local',
    'type': 'storage',
    'node': 'alpha',
    'storage': 'local',
    'status': 'available',
    'content': 'backup,iso,vztmpl',
    'plugintype': 'dir',
    'shared': 0,
    'disk': 32 * 1073741824,
    'maxdisk': 100 * 1073741824,
  },
];

class InventoryFixtureTransport extends FixtureTransport {
  Object? data = resourceFixture();
  ConnectionProblem? resourceFailure;
  Completer<Object?>? pendingResources;
  final resourceReads = <String>[];
  final cancellations = <CancelToken>[];
  int concurrent = 0, maxConcurrent = 0;
  @override
  Future<Object?> resources(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    resourceReads.add(address.url);
    cancellations.add(cancellation);
    concurrent++;
    if (concurrent > maxConcurrent) maxConcurrent = concurrent;
    try {
      if (resourceFailure != null) {
        throw ConnectionFailure(
          resourceFailure!,
          'Synthetic resource failure.',
        );
      }
      return pendingResources == null ? data : await pendingResources!.future;
    } finally {
      concurrent--;
    }
  }
}
