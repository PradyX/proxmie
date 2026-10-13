import 'dart:convert';
import 'dart:io';
import 'package:crypto/crypto.dart';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/data/proxmox_transport_io.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/domain/second_factor.dart';
import 'helpers.dart';
import '../operations/fixtures.dart' show fixtureTask, fixtureOperation;
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/brief/data/service_probe.dart';
import 'package:proxmie/features/guest_reuse/domain/guest_clone.dart';

void main() {
  late Directory temporary;
  late SecurityContext context;
  late String pin;
  late HttpServer server;
  late ServerAddress address;
  var requests = 0;
  var status = 200;
  var authorizationMatches = true;
  late Map<String, Object?> loginPayload;
  final requestAuth = <Map<String, String?>>[];
  final requestUris = <Uri>[];
  final requestMethods = <String>[];
  final requestBodies = <String>[];
  Object? Function(Uri, String)? customData;
  setUpAll(() async {
    temporary = await Directory.systemTemp.createTemp('proxmie-test-tls-');
    final result = await Process.run('openssl', [
      'req',
      '-x509',
      '-newkey',
      'rsa:2048',
      '-sha256',
      '-nodes',
      '-keyout',
      '${temporary.path}/key.pem',
      '-out',
      '${temporary.path}/cert.pem',
      '-days',
      '1',
      '-subj',
      '/CN=synthetic-proxmie-test',
    ]);
    expect(result.exitCode, 0);
    context = SecurityContext()
      ..useCertificateChain('${temporary.path}/cert.pem')
      ..usePrivateKey('${temporary.path}/key.pem');
    final pem = await File('${temporary.path}/cert.pem').readAsString();
    pin = sha256
        .convert(
          base64Decode(pem.replaceAll(RegExp(r'-----[^-]+-----|\s'), '')),
        )
        .toString();
  });
  tearDownAll(() => temporary.delete(recursive: true));
  setUp(() async {
    requests = 0;
    customData = null;
    requestAuth.clear();
    loginPayload = {
      'username': fixturePassword().id,
      'ticket':
          'PVE:${fixturePassword().id}:${(DateTime.now().millisecondsSinceEpoch ~/ 1000).toRadixString(16)}::c3ludGhldGlj',
      'CSRFPreventionToken': '12345678:c3ludGhldGlj',
    };
    status = 200;
    authorizationMatches = true;
    requestUris.clear();
    requestMethods.clear();
    requestBodies.clear();
    server = await HttpServer.bindSecure(
      InternetAddress.loopbackIPv4,
      0,
      context,
    );
    address = ServerAddress.parse('https://127.0.0.1:${server.port}');
    server.listen((request) async {
      requests++;
      requestAuth.add({
        'authorization': request.headers.value('Authorization'),
        'cookie': request.headers.value('Cookie'),
        'csrf': request.headers.value('CSRFPreventionToken'),
      });
      requestUris.add(request.uri);
      requestMethods.add(request.method);
      requestBodies.add(await utf8.decoder.bind(request).join());
      authorizationMatches &=
          request.headers.value('Authorization') ==
          fixtureToken().authorization;
      request.response.statusCode = status;
      request.response.headers.contentType = ContentType.json;
      if (status == 302) {
        request.response.headers.set('Location', 'https://redirect.example/');
      }
      request.response.write(
        jsonEncode({
          'data': customData != null
              ? customData!(request.uri, request.method)
              : request.uri.path.endsWith('/access/ticket')
              ? loginPayload
              : request.method == 'POST'
              ? fixtureTask(
                  GuestTarget(
                    fixtureConnection().id,
                    'alpha',
                    request.uri.path.contains('/qemu/')
                        ? GuestKind.vm
                        : GuestKind.container,
                    int.parse(
                      request.uri.path.split('/').reversed.elementAt(2),
                    ),
                  ),
                  request.uri.path.endsWith('shutdown')
                      ? GuestAction.shutdown
                      : GuestAction.start,
                )
              : request.uri.path.endsWith('/status/current')
              ? {'vmid': 100, 'status': 'running', 'name': 'Atlas'}
              : request.uri.path.contains('/tasks/UPID:')
              ? {
                  'upid': fixtureOperation().taskId,
                  'node': 'alpha',
                  'id': '100',
                  'type': 'qmshutdown',
                  'status': 'stopped',
                  'exitstatus': 'OK',
                }
              : request.uri.path.endsWith('/content')
              ? <Object>[
                  {
                    'volid': 'local:backup/synthetic.vma.zst',
                    'format': 'vma.zst',
                  },
                ]
              : request.uri.path.endsWith('cluster/tasks')
              ? <Object>[
                  {
                    'type': 'vzdump',
                    'node': 'fixture',
                    'upid': 'UPID:synthetic',
                  },
                ]
              : request.uri.path.endsWith('cluster/resources')
              ? <Object>[
                  {'type': 'node', 'node': 'fixture', 'id': 'node/fixture'},
                ]
              : request.uri.path.endsWith('version')
              ? fixtureResponse()['version']
              : fixtureResponse()['permissions'],
        }),
      );
      await request.response.close();
    });
  });
  tearDown(() => server.close(force: true));
  test(
    'native cloning checks snapshot/storage/permissions and sends one bounded POST and PUT',
    () async {
      final sourceConfig = <String, Object?>{
        'digest': 'a' * 40,
        'hostname': 'original',
        'rootfs': 'local:subvol-100-disk-0,size=2G',
        'cores': 1,
        'memory': 512,
        'net0': 'name=eth0,bridge=vmbr0,ip=dhcp',
      };
      customData = (uri, method) {
        final path = uri.path;
        if (method == 'POST') {
          return 'UPID:alpha:00000001:00000002:00000003:vzclone:100:fixture@pve:';
        }
        if (method == 'PUT') return null;
        if (path.endsWith('/config')) return {...sourceConfig};
        if (path.endsWith('/pending')) return <Object>[];
        if (path.endsWith('/status/current')) {
          return {'vmid': 100, 'status': 'running'};
        }
        if (path.endsWith('/feature')) return {'hasFeature': 1};
        if (path.endsWith('/nextid')) return '900';
        if (path.endsWith('/nodes')) {
          return [
            {'node': 'alpha', 'status': 'online'},
          ];
        }
        if (path.endsWith('/access/permissions')) {
          final scope = uri.queryParameters['path']!;
          return {
            scope: {
              'VM.Clone': 0,
              'VM.Allocate': 0,
              'VM.Audit': 0,
              'VM.Config.Options': 0,
              'Datastore.AllocateSpace': 0,
              'SDN.Use': 0,
            },
          };
        }
        if (path.endsWith('/storage/local')) {
          return {'content': 'rootdir', 'shared': 0};
        }
        if (path.endsWith('/storage/local/status')) {
          return {
            'active': 1,
            'enabled': 1,
            'content': 'rootdir',
            'avail': 20 * 1073741824,
          };
        }
        throw StateError('Unexpected fixture path');
      };
      final transport = NativeProxmoxTransport(),
          cert = await NativeProxmoxTransport().inspect(
            address,
            CancelToken(),
            expectedFingerprint: pin,
          );
      final request = CloneRequest(
        source: GuestTarget(
          fixtureConnection().id,
          'alpha',
          GuestKind.container,
          100,
        ),
        newId: 900,
        name: 'new-copy',
        node: 'alpha',
        full: true,
        storage: 'local',
        snapshot: 'before-update',
      );
      final raw = await transport.inspectClone(
        address,
        fixtureToken(),
        cert,
        CancelToken(),
        request,
      );
      expect(
        CloneInspection.parse(request, raw).sizes['rootfs'],
        2 * 1073741824,
      );
      expect(requestMethods.every((m) => m == 'GET'), true);
      expect(
        requestUris.any(
          (u) => u.queryParameters['snapshot'] == 'before-update',
        ),
        true,
      );
      expect(
        requestUris.any(
          (u) =>
              u.queryParameters['feature'] == 'copy' &&
              u.queryParameters['snapname'] == 'before-update',
        ),
        true,
      );
      expect(requestUris.any((u) => u.queryParameters['vmid'] == '900'), true);
      await transport.cloneGuest(
        address,
        fixtureToken(),
        cert,
        CancelToken(),
        request,
        'Reviewed copy',
      );
      expect(requestMethods.where((m) => m == 'POST'), hasLength(1));
      expect(requestUris.last.path, '/api2/json/nodes/alpha/lxc/100/clone');
      expect(Uri.splitQueryString(requestBodies.last), {
        'newid': '900',
        'hostname': 'new-copy',
        'full': '1',
        'description': 'Reviewed copy',
        'storage': 'local',
        'snapname': 'before-update',
      });
      await transport.configureClone(
        address,
        fixtureToken(),
        cert,
        CancelToken(),
        request.destination,
        {'digest': 'a' * 40, 'onboot': 0},
      );
      expect(requestUris.last.path, '/api2/json/nodes/alpha/lxc/900/config');
      expect(requestMethods.last, 'PUT');
      final count = requests;
      await expectLater(
        transport.configureClone(
          address,
          fixtureToken(),
          cert,
          CancelToken(),
          request.destination,
          {'digest': 'a' * 40, 'onboot': 0, 'skiplock': 1},
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, count);
      expect(authorizationMatches, true);
    },
  );
  test(
    'guest address discovery uses exact pinned read-only LXC and agent paths',
    () async {
      final transport = NativeProxmoxTransport();
      final cert = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      for (final kind in GuestKind.values) {
        final guest = LiveGuest(
          connectionId: fixtureConnection().id,
          id: 100,
          kind: kind,
          node: 'alpha',
          name: 'Fixture',
          status: GuestStatus.running,
          template: false,
          metrics: const ResourceMetrics(),
        );
        await transport.guestInterfaces(
          address,
          fixtureToken(),
          cert,
          CancelToken(),
          guest,
        );
      }
      expect(requestMethods.every((m) => m == 'GET'), true);
      expect(requestBodies.every((b) => b.isEmpty), true);
      expect(requestUris.map((u) => u.path).toSet(), {
        '/api2/json/nodes/alpha/lxc/100/interfaces',
        '/api2/json/nodes/alpha/qemu/100/agent/network-get-interfaces',
      });
      expect(authorizationMatches, true);
    },
  );
  test(
    'discovery does not bypass service TLS trust or forward Proxmox headers',
    () async {
      final result = await createServiceProbe().probe(
        '127.0.0.1',
        server.port,
        CancelToken(),
      );
      expect(result!.verified, false);
      expect(result.scheme, 'https');
      expect(requests, 0);
    },
  );
  test(
    'modern 2FA sends only signed challenge and code then receives full cookie session',
    () async {
      final complete = Map<String, Object?>.from(loginPayload);
      loginPayload = fixtureChallengePayload();
      final signed = loginPayload['ticket'];
      final transport = NativeProxmoxTransport();
      final connection = await ProxmoxClient(transport).connect(
        address,
        fixturePassword(),
        CancelToken(),
        expectedFingerprint: pin,
        onSecondFactor: (challenge, certificate) async {
          expect(requests, 1);
          expect(
            requestAuth.single.values.every((value) => value == null),
            true,
          );
          loginPayload = complete;
          return transport.completeSecondFactor(
            address,
            challenge,
            SecondFactor.totp,
            '123456',
            certificate,
            CancelToken(),
          );
        },
      );
      expect(requests, 4);
      final second = Uri.splitQueryString(requestBodies[1]);
      expect(second, {
        'username': fixturePassword().id,
        'tfa-challenge': signed,
        'password': 'totp:123456',
      });
      expect(requestAuth[1].values.every((value) => value == null), true);
      expect(requestAuth[2]['cookie'], startsWith('PVEAuthCookie=PVE'));
      expect(connection.authentication, isA<TicketAuthentication>());
      final renewed = await transport.renew(
        address,
        connection.authentication as TicketAuthentication,
        connection.verification.certificate,
        CancelToken(),
      );
      expect(requests, 5);
      expect(Uri.splitQueryString(requestBodies.last), {
        'username': fixturePassword().id,
        'password': complete['ticket'],
      });
      expect(requestBodies.last, isNot(contains('tfa-challenge')));
      expect(renewed.id, fixturePassword().id);
    },
  );
  test(
    'unavailable or malformed factors and changed leaf block submission',
    () async {
      final transport = NativeProxmoxTransport();
      final cert = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      for (final pair in [
        (
          fixtureChallenge(factors: {'totp': true}),
          SecondFactor.recovery,
          'abcd-1234-abcd-1234',
          cert,
        ),
        (fixtureChallenge(), SecondFactor.totp, '12', cert),
        (fixtureChallenge(), SecondFactor.totp, '123456', fixtureCertificate),
      ]) {
        await expectLater(
          transport.completeSecondFactor(
            address,
            pair.$1,
            pair.$2,
            pair.$3,
            pair.$4,
            CancelToken(),
          ),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      expect(requests, 0);
      status = 401;
      await expectLater(
        transport.completeSecondFactor(
          address,
          fixtureChallenge(),
          SecondFactor.recovery,
          'abcd-1234-abcd-1234',
          cert,
          CancelToken(),
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, 1); // No replay of a one-time factor.
    },
  );
  test(
    'password signs in once over pinned TLS; reads and power POST use ticket and CSRF',
    () async {
      final transport = NativeProxmoxTransport();
      final connected = await ProxmoxClient(transport).connect(
        address,
        PasswordCredential(
          fixturePassword().id,
          '  synthetic password with + & =  ',
        ),
        CancelToken(),
        expectedFingerprint: pin,
      );
      expect(connected.verification.version, '9.1.2');
      expect(requestMethods, ['POST', 'GET', 'GET']);
      expect(requestUris.first.path, '/api2/json/access/ticket');
      expect(Uri.splitQueryString(requestBodies.first), {
        'username': fixturePassword().id,
        'password': '  synthetic password with + & =  ',
      });
      expect(requestAuth.first.values, everyElement(isNull));
      expect(requestAuth[1]['authorization'], isNull);
      expect(requestAuth[1]['csrf'], isNull);
      expect(requestAuth[1]['cookie'], startsWith('PVEAuthCookie='));
      await transport.guestAction(
        address,
        connected.authentication,
        connected.verification.certificate,
        CancelToken(),
        GuestTarget(fixtureConnection().id, 'alpha', GuestKind.container, 100),
        GuestAction.shutdown,
      );
      expect(requests, 4);
      expect(requestAuth.last['cookie'], requestAuth[1]['cookie']);
      expect(requestAuth.last['csrf'], loginPayload['CSRFPreventionToken']);
      expect(requestAuth.last['authorization'], isNull);
      status = 401;
      await expectLater(
        transport.guestAction(
          address,
          connected.authentication,
          connected.verification.certificate,
          CancelToken(),
          GuestTarget(
            fixtureConnection().id,
            'alpha',
            GuestKind.container,
            100,
          ),
          GuestAction.start,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, 5); // No retry, renewal or replay after a rejected POST.
    },
  );
  test(
    'untrusted or changed leaf blocks password before any HTTP body is sent',
    () async {
      await expectLater(
        ProxmoxClient(
          NativeProxmoxTransport(),
        ).connect(address, fixturePassword(), CancelToken()),
        throwsA(isA<ConnectionFailure>()),
      );
      await expectLater(
        NativeProxmoxTransport().login(
          address,
          fixturePassword(),
          fixtureCertificate,
          CancelToken(),
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, 0);
    },
  );
  test(
    'rejected password, redirect, malformed ticket and TFA never read resources',
    () async {
      final client = ProxmoxClient(NativeProxmoxTransport());
      for (final httpStatus in [401, 302]) {
        status = httpStatus;
        await expectLater(
          client.connect(
            address,
            fixturePassword(),
            CancelToken(),
            expectedFingerprint: pin,
          ),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      status = 200;
      loginPayload['NeedTFA'] = 1;
      await expectLater(
        client.connect(
          address,
          fixturePassword(),
          CancelToken(),
          expectedFingerprint: pin,
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.response,
          ),
        ),
      );
      loginPayload.remove('NeedTFA');
      loginPayload['username'] = 'other@pve';
      await expectLater(
        client.connect(
          address,
          fixturePassword(),
          CancelToken(),
          expectedFingerprint: pin,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, 4);
      expect(
        requestUris.every((uri) => uri.path.endsWith('/access/ticket')),
        true,
      );
      final before = requests;
      await expectLater(
        client.connect(
          address,
          fixturePassword(),
          CancelToken()..cancel(),
          expectedFingerprint: pin,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, before);
    },
  );
  test(
    'power preflight uses exact guest permission path and current status; shutdown is a single form POST with force disabled',
    () async {
      final transport = NativeProxmoxTransport();
      final cert = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      final target = GuestTarget(
        fixtureConnection().id,
        'alpha',
        GuestKind.vm,
        100,
      );
      await transport.guestPreflight(
        address,
        fixtureToken(),
        cert,
        CancelToken(),
        target,
      );
      expect(requestUris.first.queryParameters, {'path': '/vms/100'});
      expect(
        requestUris[1].path,
        '/api2/json/nodes/alpha/qemu/100/status/current',
      );
      expect(
        await transport.guestAction(
          address,
          fixtureToken(),
          cert,
          CancelToken(),
          target,
          GuestAction.shutdown,
        ),
        fixtureTask(target, GuestAction.shutdown),
      );
      expect(requestMethods, ['GET', 'GET', 'POST']);
      expect(Uri.splitQueryString(requestBodies.last), {
        'forceStop': '0',
        'timeout': '60',
      });
      expect(authorizationMatches, true);
      await transport.taskStatus(
        address,
        fixtureToken(),
        cert,
        CancelToken(),
        fixtureOperation(),
      );
      expect(requestMethods.last, 'GET');
      expect(
        Uri.decodeComponent(requestUris.last.path),
        contains('/tasks/${fixtureOperation().taskId}/status'),
      );
    },
  );
  test(
    'container start has no force/skiplock fields and POST credentials never follow redirects',
    () async {
      final transport = NativeProxmoxTransport();
      final cert = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      final target = GuestTarget(
        fixtureConnection().id,
        'alpha',
        GuestKind.container,
        101,
      );
      await transport.guestAction(
        address,
        fixtureToken(),
        cert,
        CancelToken(),
        target,
        GuestAction.start,
      );
      expect(
        requestUris.single.path,
        '/api2/json/nodes/alpha/lxc/101/status/start',
      );
      expect(requestBodies.single, isEmpty);
      status = 302;
      await expectLater(
        transport.guestAction(
          address,
          fixtureToken(),
          cert,
          CancelToken(),
          target,
          GuestAction.start,
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.address,
          ),
        ),
      );
      expect(requests, 2);
    },
  );
  test(
    'a changed certificate blocks a POST before credentials leave the client',
    () async {
      final target = GuestTarget(
        fixtureConnection().id,
        'alpha',
        GuestKind.vm,
        100,
      );
      await expectLater(
        NativeProxmoxTransport().guestAction(
          address,
          fixtureToken(),
          fixtureCertificate,
          CancelToken(),
          target,
          GuestAction.shutdown,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, 0);
    },
  );
  test(
    'untrusted certificate fails before any credential-bearing HTTP request',
    () async {
      await expectLater(
        ProxmoxClient(
          NativeProxmoxTransport(),
        ).verify(address, fixtureToken(), CancelToken()),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.certificate,
          ),
        ),
      );
      expect(requests, 0);
    },
  );
  test(
    'explicit exact certificate trust permits only the verified authenticated reads',
    () async {
      final result = await ProxmoxClient(NativeProxmoxTransport()).verify(
        address,
        fixtureToken(),
        CancelToken(),
        expectedFingerprint: pin,
      );
      expect(result.version, '9.1.2');
      expect(result.permissions['/vms/100'], contains('VM.Audit'));
      expect(requests, 2);
      expect(authorizationMatches, isTrue);
    },
  );
  test(
    'wrong pin and certificate change between inspection/read never send credentials',
    () async {
      final transport = NativeProxmoxTransport();
      await expectLater(
        transport.inspect(
          address,
          CancelToken(),
          expectedFingerprint: fixturePin,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      await expectLater(
        transport.read(
          address,
          fixtureToken(),
          fixtureCertificate,
          CancelToken(),
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.certificateChanged,
          ),
        ),
      );
      expect(requests, 0);
    },
  );
  test(
    'authentication, permission and redirects have safe actionable errors',
    () async {
      final client = ProxmoxClient(NativeProxmoxTransport());
      for (final entry in {
        401: ConnectionProblem.authentication,
        403: ConnectionProblem.permission,
        302: ConnectionProblem.address,
      }.entries) {
        status = entry.key;
        await expectLater(
          client.verify(
            address,
            fixtureToken(),
            CancelToken(),
            expectedFingerprint: pin,
          ),
          throwsA(
            isA<ConnectionFailure>().having(
              (e) => e.problem,
              'problem',
              entry.value,
            ),
          ),
        );
      }
      expect(requests, 3);
    },
  );
  test(
    'inventory reads retain certificate pinning, authentication, cancellation and redirect boundaries',
    () async {
      final transport = NativeProxmoxTransport();
      final certificate = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      final data = await transport.resources(
        address,
        fixtureToken(),
        certificate,
        CancelToken(),
      );
      expect(data, isA<List>());
      expect(requests, 1);
      expect(authorizationMatches, isTrue);
      for (final entry in {
        401: ConnectionProblem.authentication,
        403: ConnectionProblem.permission,
        302: ConnectionProblem.address,
      }.entries) {
        status = entry.key;
        await expectLater(
          transport.resources(
            address,
            fixtureToken(),
            certificate,
            CancelToken(),
          ),
          throwsA(
            isA<ConnectionFailure>().having(
              (e) => e.problem,
              'problem',
              entry.value,
            ),
          ),
        );
      }
      final before = requests;
      await expectLater(
        transport.resources(
          address,
          fixtureToken(),
          fixtureCertificate,
          CancelToken(),
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.certificateChanged,
          ),
        ),
      );
      final cancelled = CancelToken()..cancel();
      await expectLater(
        transport.resources(address, fixtureToken(), certificate, cancelled),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.cancelled,
          ),
        ),
      );
      expect(requests, before);
    },
  );
  test(
    'external backup task reads are bounded GETs with exact encoded identity',
    () async {
      final transport = NativeProxmoxTransport();
      final certificate = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      final since = DateTime.utc(2026, 10, 1),
          until = DateTime.utc(2026, 10, 3);
      await transport.nodeBackupTasks(
        address,
        fixtureToken(),
        certificate,
        CancelToken(),
        node: 'alpha',
        source: 'archive',
        start: 50,
        limit: 50,
        since: since,
        until: until,
      );
      expect(requestUris.single.path, '/api2/json/nodes/alpha/tasks');
      expect(requestUris.single.queryParameters, {
        'typefilter': 'vzdump',
        'source': 'archive',
        'start': '50',
        'limit': '50',
        'since': '${since.millisecondsSinceEpoch ~/ 1000}',
        'until': '${until.millisecondsSinceEpoch ~/ 1000}',
      });
      final task =
          'UPID:alpha:00000001:00000001:6AC00000:vzdump:100:fixture@pve:';
      await transport.backupTaskStatus(
        address,
        fixtureToken(),
        certificate,
        CancelToken(),
        node: 'alpha',
        taskId: task,
      );
      expect(
        Uri.decodeComponent(requestUris.last.path),
        '/api2/json/nodes/alpha/tasks/$task/status',
      );
      expect(requestMethods, ['GET', 'GET']);
      expect(authorizationMatches, true);
      await transport.backupNodePermissions(
        address,
        fixtureToken(),
        certificate,
        CancelToken(),
        node: 'alpha',
      );
      expect(requestUris.last.path, '/api2/json/access/permissions');
      expect(requestUris.last.queryParameters, {'path': '/nodes/alpha'});
      expect(requestMethods.last, 'GET');
      final before = requests;
      await expectLater(
        transport.nodeBackupTasks(
          address,
          fixtureToken(),
          certificate,
          CancelToken(),
          node: '../other',
          source: 'all',
          start: 0,
          limit: 100,
          since: since,
          until: until,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      await expectLater(
        transport.backupTaskStatus(
          address,
          fixtureToken(),
          certificate,
          CancelToken(),
          node: 'beta',
          taskId: task,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(requests, before);
    },
  );

  test('HTTP credentials are rejected without touching the network', () async {
    final httpAddress = ServerAddress.parse('http://127.0.0.1:${server.port}');
    await expectLater(
      ProxmoxClient(
        NativeProxmoxTransport(),
      ).verify(httpAddress, fixtureToken(), CancelToken()),
      throwsA(
        isA<ConnectionFailure>().having(
          (e) => e.problem,
          'problem',
          ConnectionProblem.address,
        ),
      ),
    );
    await expectLater(
      NativeProxmoxTransport().read(
        httpAddress,
        fixtureToken(),
        fixtureCertificate,
        CancelToken(),
      ),
      throwsA(
        isA<ConnectionFailure>().having(
          (e) => e.problem,
          'problem',
          ConnectionProblem.address,
        ),
      ),
    );
    expect(requests, 0);
  });
  test(
    'backup-only GET validates route segments and retains pin/auth/cancellation/redirect boundaries',
    () async {
      final transport = NativeProxmoxTransport();
      final certificate = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      Future<Object?> read({
        CertificateDetails? cert,
        CancelToken? cancellation,
        String storage = 'local',
      }) => transport.backups(
        address,
        fixtureToken(),
        cert ?? certificate,
        cancellation ?? CancelToken(),
        node: 'fixture',
        storage: storage,
      );
      expect(await read(), isA<List>());
      expect(
        requestUris.single.path,
        '/api2/json/nodes/fixture/storage/local/content',
      );
      expect(requestUris.single.queryParameters, {'content': 'backup'});
      expect(requestMethods.single, 'GET');
      expect(authorizationMatches, true);
      for (final entry in {
        401: ConnectionProblem.authentication,
        403: ConnectionProblem.permission,
        302: ConnectionProblem.address,
      }.entries) {
        status = entry.key;
        await expectLater(
          read(),
          throwsA(
            isA<ConnectionFailure>().having(
              (e) => e.problem,
              'problem',
              entry.value,
            ),
          ),
        );
      }
      final before = requests;
      await expectLater(
        read(cert: fixtureCertificate),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.certificateChanged,
          ),
        ),
      );
      await expectLater(
        read(cancellation: CancelToken()..cancel()),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.cancelled,
          ),
        ),
      );
      await expectLater(
        read(storage: '../local?content=images'),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.address,
          ),
        ),
      );
      expect(requests, before);
    },
  );
  test(
    'recent task visibility uses a pinned authenticated GET on the verified origin',
    () async {
      final transport = NativeProxmoxTransport();
      final certificate = await transport.inspect(
        address,
        CancelToken(),
        expectedFingerprint: pin,
      );
      expect(
        await transport.backupTasks(
          address,
          fixtureToken(),
          certificate,
          CancelToken(),
        ),
        isA<List>(),
      );
      expect(requestUris.single.path, '/api2/json/cluster/tasks');
      expect(requestMethods.single, 'GET');
      expect(authorizationMatches, true);
    },
  );
}
