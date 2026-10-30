import 'dart:convert';
import 'dart:typed_data';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/data/console_framing.dart';
import 'package:proxmie/features/console/data/console_proxy_parser.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/data/provisioning_parser.dart';
import 'package:proxmie/features/provisioning/data/provisioning_store.dart';
import 'package:proxmie/features/provisioning/domain/provisioning.dart';

const node = 'alpha';
String upid({
  String type = 'vzcreate',
  String id = '100',
  String at = 'alpha',
  int pid = 0x0000A1B2,
}) =>
    'UPID:$at:${pid.toRadixString(16).padLeft(8, '0')}:0000C3D4:65F00000:$type:$id:fixture@pve:';

MediaVolume template({String volid = 'local:vztmpl/debian-12.tar.zst'}) =>
    MediaVolume(
      volid: volid,
      node: node,
      storage: volid.split(':').first,
      content: 'vztmpl',
    );

void main() {
  group('console framing', () {
    test('only an OK first frame starts a session and keeps its payload', () {
      final ready = ConsoleFraming.handshake(
        Uint8List.fromList([0x4f, 0x4b, 0x68, 0x69]),
      );
      expect(ready.connected, true);
      expect(ready.rest, [0x68, 0x69]);
      for (final frame in [
        <int>[],
        [0x4f],
        [0x45, 0x52, 0x52],
      ]) {
        final rejected = ConsoleFraming.handshake(Uint8List.fromList(frame));
        expect(rejected.connected, false);
        expect(rejected.rest, isEmpty);
      }
    });
    test('input length is the UTF-8 byte length, not the string length', () {
      final ascii = ConsoleFraming.input('ls\n');
      expect(ascii, utf8.encode('0:3:ls\n'));
      final unicode = ConsoleFraming.input('é');
      expect(unicode, utf8.encode('0:2:é'));
    });
    test('resize and keepalive match the documented wire format', () {
      expect(ConsoleFraming.resize(120, 40), utf8.encode('1:120:40:'));
      expect(ConsoleFraming.keepAlive, utf8.encode('2'));
      expect(
        ConsoleFraming.login('root@pam', 'PVEVNC:t'),
        utf8.encode('root@pam:PVEVNC:t\n'),
      );
      for (final size in [(0, 24), (80, 0), (1001, 24)]) {
        expect(
          () => ConsoleFraming.resize(size.$1, size.$2),
          throwsArgumentError,
        );
      }
    });
  });

  group('console proxy parsing', () {
    test('a terminal proxy needs its identity and bounded ticket', () {
      final ticket = ConsoleProxyParser.parse({
        'ticket': 'PVEVNC:abc',
        'port': 5900,
        'user': 'root@pam',
        'cert': 'ignored',
      }, graphical: false);
      expect(ticket.port, 5900);
      expect(ticket.user, 'root@pam');
      expect(ticket.password, null);
      for (final bad in [
        {'ticket': 'PVEVNC:abc', 'port': 0, 'user': 'root@pam'},
        {'ticket': 'PVEVNC:abc', 'port': 70000, 'user': 'root@pam'},
        {'ticket': 'PVEVNC:abc', 'port': 5900},
        {'ticket': '', 'port': 5900, 'user': 'root@pam'},
        'not-a-map',
      ]) {
        expect(
          () => ConsoleProxyParser.parse(bad, graphical: false),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    });
    test(
      'a graphical proxy without its RFB password is honestly unavailable',
      () {
        Object? noPassword() => ConsoleProxyParser.parse({
          'ticket': 'PVEVNC:abc',
          'port': 5900,
          'user': 'root@pam',
        }, graphical: true);
        expect(
          noPassword,
          throwsA(
            isA<ConnectionFailure>().having(
              (f) => f.problem,
              'problem',
              ConnectionProblem.unsupported,
            ),
          ),
        );
        expect(
          ConsoleProxyParser.parse({
            'ticket': 'PVEVNC:abc',
            'port': 5900,
            'password': 'secret',
          }, graphical: true).password,
          'secret',
        );
      },
    );
    test('the socket URL keeps the ticket in the query and never a route', () {
      final uri = ConsoleProxyParser.socketUri(
        server: Uri.parse('https://pve.example:8006'),
        kind: GuestKind.vm,
        node: node,
        guestId: 100,
        ticket: const ConsoleProxyTicket(ticket: 'PVEVNC:abc/+=', port: 5901),
      );
      expect(uri.scheme, 'wss');
      expect(uri.port, 8006);
      expect(uri.path, '/api2/json/nodes/$node/qemu/100/vncwebsocket');
      expect(uri.queryParameters['port'], '5901');
      expect(uri.queryParameters['vncticket'], 'PVEVNC:abc/+=');
    });
  });

  group('provisioning discovery', () {
    test('nextid must be a plausible cluster id', () {
      expect(ProvisioningParser.nextId('100'), 100);
      expect(ProvisioningParser.nextId(101), 101);
      for (final bad in ['', '99', null, -1, 1e9, 'twelve']) {
        expect(
          () => ProvisioningParser.nextId(bad),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    });
    test('only active bridges and vnets are offered, never a default', () {
      final links = ProvisioningParser.networks([
        {'iface': 'vmbr0', 'type': 'bridge', 'active': 1},
        {'iface': 'vmbr1', 'type': 'bridge', 'active': 0},
        {'iface': 'vnet7', 'type': 'vnet', 'active': true},
        {'iface': 'eth0', 'type': 'eth', 'active': 1},
        {'iface': 'bad iface', 'type': 'bridge', 'active': 1},
        {'iface': 'vmbr0', 'type': 'bridge', 'active': 1},
        {'iface': 'vmbr2', 'type': 'bond', 'active': 1},
      ], node: node);
      // Inactive links stay visible as flagged facts, but are never offered.
      expect(links.map((l) => l.iface), ['vmbr0', 'vmbr1', 'vnet7']);
      expect(links.singleWhere((l) => l.iface == 'vmbr1').active, false);
      expect(
        NodeDiscovery(
          node: node,
          templates: const [],
          isos: const [],
          links: links,
          checkedAt: DateTime.utc(2026),
        ).bridges,
        ['vmbr0', 'vnet7'],
      );
      expect(
        () => ProvisioningParser.networks('nope', node: node),
        throwsA(isA<ConnectionFailure>()),
      );
    });
    test('media is scoped to its own mount, deduplicated and sorted', () {
      final volumes = ProvisioningParser.media(
        [
          {'volid': 'local:vztmpl/debian-12.tar.zst', 'content': 'vztmpl'},
          {'volid': 'local:vztmpl/ubuntu-24.04.tar.zst', 'content': 'vztmpl'},
          {'volid': 'local:vztmpl/debian-12.tar.zst', 'content': 'vztmpl'},
          {'volid': 'other:vztmpl/ignored.tar.zst', 'content': 'vztmpl'},
          {'volid': 'local:iso/ignored.iso', 'content': 'iso'},
          {'volid': 'local:'},
          {'volid': 42},
          'row',
        ],
        node: node,
        storage: 'local',
        content: 'vztmpl',
      );
      expect(volumes.map((v) => v.label), [
        'debian-12.tar.zst',
        'ubuntu-24.04.tar.zst',
      ]);
      expect(volumes.every((v) => v.storage == 'local'), true);
    });
  });

  group('creation tasks', () {
    test('only the exact create task for this node and id is accepted', () {
      final lxc = ProvisioningParser.createTaskId(
        upid(),
        node: node,
        kind: ProvisionKind.lxc,
        vmid: 100,
      );
      expect(lxc, upid());
      expect(
        ProvisioningParser.createTaskId(
          upid(type: 'qmcreate'),
          node: node,
          kind: ProvisionKind.vm,
          vmid: 100,
        ),
        isNotEmpty,
      );
      for (final bad in [
        upid(type: 'qmcreate'),
        upid(id: '101'),
        upid(at: 'beta'),
        upid(type: 'vzdump'),
        'UPID:alpha:invalid',
        null,
      ]) {
        expect(
          () => ProvisioningParser.createTaskId(
            bad,
            node: node,
            kind: ProvisionKind.lxc,
            vmid: 100,
          ),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    });
    test('a create task is terminal only on matching stopped evidence', () {
      final record = ProvisionRecord(
        id: 'prov-${List.filled(32, 'a').join()}',
        connectionId: 'server-${List.filled(32, 'b').join()}',
        node: node,
        kind: ProvisionKind.lxc,
        vmid: 100,
        name: 'atlas',
        serverName: 'Test server',
        phase: OperationPhase.accepted,
        submittedAt: DateTime.utc(2026),
        fingerprint: List.filled(64, 'c').join(),
        routes: const ['https://pve.example:8006'],
        taskId: upid(),
      );
      Map<String, Object?> status(String state, String? exit) => {
        'upid': upid(),
        'node': node,
        'id': '100',
        'type': 'vzcreate',
        'status': state,
        if (exit != null) 'exitstatus': exit,
      };
      expect(
        ProvisioningParser.taskStatus(status('running', null), record),
        OperationPhase.running,
      );
      expect(
        ProvisioningParser.taskStatus(status('stopped', 'OK'), record),
        OperationPhase.succeeded,
      );
      expect(
        ProvisioningParser.taskStatus(
          status('stopped', 'confidential server text'),
          record,
        ),
        OperationPhase.failed,
      );
      for (final bad in [
        status('running', 'OK'),
        status('stopped', null),
        {
          'upid': upid(),
          'node': 'beta',
          'id': '100',
          'type': 'vzcreate',
          'status': 'stopped',
          'exitstatus': 'OK',
        },
        {
          'upid': upid(),
          'node': node,
          'id': '100',
          'type': 'qmcreate',
          'status': 'stopped',
          'exitstatus': 'OK',
        },
      ]) {
        expect(
          () => ProvisioningParser.taskStatus(bad, record),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    });
  });

  group('reviewed payloads', () {
    test('LXC creation is unprivileged and never starts on its own', () {
      final payload = ProvisioningParser.lxcPayload(
        vmid: 100,
        hostname: 'atlas',
        template: template().volid,
        storage: 'local-lvm',
        rootfsGiB: 8,
        cores: 2,
        memoryMiB: 1024,
        swapMiB: 512,
        bridge: 'vmbr0',
        ipv4: 'ip=dhcp',
        nameserver: '1.1.1.1',
        rootPassword: 'synthetic-only',
      );
      expect(payload['unprivileged'], 1);
      expect(payload['start'], 0);
      expect(payload['onboot'], 0);
      expect(payload['net0'], 'name=eth0,bridge=vmbr0,ip=dhcp');
      expect(payload['rootfs'], 'local-lvm:8');
      expect(payload.containsKey('ssh-public-keys'), false);
      expect(
        ProvisioningParser.lxcPayload(
          vmid: 100,
          hostname: 'atlas',
          template: template().volid,
          storage: 'local-lvm',
          rootfsGiB: 8,
          cores: 1,
          memoryMiB: 512,
          swapMiB: 0,
          bridge: 'vmbr0',
          ipv4: 'ip=10.0.0.5/24',
          gateway: '10.0.0.1',
        )['net0'],
        'name=eth0,bridge=vmbr0,ip=10.0.0.5/24,gw=10.0.0.1',
      );
    });
    test('rejected drafts never reach a payload', () {
      for (final call in <void Function()>[
        () => ProvisioningParser.lxcPayload(
          vmid: 99,
          hostname: 'atlas',
          template: template().volid,
          storage: 'local-lvm',
          rootfsGiB: 8,
          cores: 1,
          memoryMiB: 512,
          swapMiB: 0,
          bridge: 'vmbr0',
          ipv4: 'ip=dhcp',
        ),
        () => ProvisioningParser.lxcPayload(
          vmid: 100,
          hostname: '',
          template: template().volid,
          storage: 'local-lvm',
          rootfsGiB: 8,
          cores: 1,
          memoryMiB: 512,
          swapMiB: 0,
          bridge: 'vmbr0',
          ipv4: 'ip=dhcp',
        ),
        () => ProvisioningParser.lxcPayload(
          vmid: 100,
          hostname: 'atlas',
          template: 'no-storage-prefix',
          storage: 'local-lvm',
          rootfsGiB: 8,
          cores: 1,
          memoryMiB: 512,
          swapMiB: 0,
          bridge: 'vmbr0',
          ipv4: 'ip=dhcp',
        ),
        () => ProvisioningParser.vmPayload(
          vmid: 100,
          name: 'atlas',
          iso: 'local:iso/linux.iso',
          storage: 'local-lvm',
          diskGiB: 16,
          cores: 2,
          memoryMiB: 2048,
          bridge: 'vmbr0',
          osType: 'windows11',
        ),
        () => ProvisioningParser.vmPayload(
          vmid: 100,
          name: 'atlas',
          iso: '',
          storage: 'local-lvm',
          diskGiB: 16,
          cores: 2,
          memoryMiB: 2048,
          bridge: 'vmbr0',
          osType: 'l26',
        ),
      ]) {
        expect(call, throwsA(isA<ConnectionFailure>()));
      }
    });
    test('a VM boots the reviewed disk then the chosen ISO, stopped', () {
      final payload = ProvisioningParser.vmPayload(
        vmid: 100,
        name: 'atlas',
        iso: 'local:iso/linux.iso',
        storage: 'local-lvm',
        diskGiB: 16,
        cores: 2,
        memoryMiB: 2048,
        bridge: 'vmbr0',
        osType: 'l26',
      );
      expect(payload['boot'], 'order=scsi0;ide2');
      expect(payload['ide2'], 'local:iso/linux.iso,media=cdrom');
      expect(payload['scsi0'], 'local-lvm:16,format=raw');
      expect(payload['start'], 0);
      expect(payload['onboot'], 0);
      expect(payload['bios'], 'seabios');
    });
  });

  group('provisioning journal', () {
    ProvisionRecord entry({
      OperationPhase phase = OperationPhase.accepted,
      String tag = 'a',
    }) => ProvisionRecord(
      id: 'prov-${List.filled(32, tag).join()}',
      connectionId: 'server-${List.filled(32, 'b').join()}',
      node: node,
      kind: ProvisionKind.lxc,
      vmid: 100,
      name: 'atlas',
      serverName: 'Test server',
      phase: phase,
      submittedAt: DateTime.utc(2026),
      fingerprint: List.filled(64, 'c').join(),
      routes: const ['https://pve.example:8006'],
      taskId: upid(),
    );
    test('round-trips and turns an interrupted reservation uncertain', () {
      final raw = SecureProvisioningStore.encode([
        entry(phase: OperationPhase.submitting),
        entry(phase: OperationPhase.succeeded, tag: 'd'),
      ]);
      final decoded = SecureProvisioningStore.decode(raw);
      expect(decoded.first.phase, OperationPhase.uncertain);
      expect(decoded.last.phase, OperationPhase.succeeded);
    });
    test('corrupt, future, duplicate and oversized records are rejected', () {
      final good =
          jsonDecode(SecureProvisioningStore.encode([entry()]))
              as Map<String, dynamic>;
      Map<String, dynamic> withRecords(List<Object?> records) => {
        'schemaVersion': 1,
        'records': records,
      };
      final rows = (good['records'] as List).cast<Map<String, Object?>>();
      final tampered = Map<String, Object?>.from(rows.first)
        ..['id'] = 'prov-short';
      for (final raw in [
        'not json',
        jsonEncode({'schemaVersion': 2, 'records': <Object>[]}),
        jsonEncode(withRecords([tampered])),
        jsonEncode(withRecords([rows.first, rows.first])),
        jsonEncode(withRecords(List<Object?>.filled(51, rows.first))),
        jsonEncode(withRecords([rows.first..['routes'] = <String>[]])),
      ]) {
        expect(
          () => SecureProvisioningStore.decode(raw),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    });
  });
}
