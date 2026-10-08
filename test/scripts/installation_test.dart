import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/data/installation_runner.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';

import 'fixtures.dart';
import 'installation_fixtures.dart';

void main() {
  test('only exact reviewed source/type/status enables a pilot', () {
    final entry = fixtureCatalog().entry('adguard')!;
    expect(InstallationAdapters.forEntry(entry)?.slug, 'adguard');
    final data = upstreamFixture();
    final row = (data['scripts'] as List).firstWhere(
      (r) => r['slug'] == 'adguard',
    );
    row['install_command'] =
        'bash -c "\$(curl -fsSL https://raw.githubusercontent.com/example/fork/main/ct/adguard.sh)"';
    expect(
      InstallationAdapters.forEntry(
        CatalogParser.fromPage(
          fixturePage(data: data),
          catalogTime,
        ).entry('adguard')!,
      ),
      isNull,
    );
    // The catalog parser independently rejects unknown execution provenance.
    expect(
      InstallationAdapters.forEntry(fixtureCatalog().entry('haos-vm')!)?.slug,
      'haos-vm',
    );
    expect(InstallationAdapters.bySlug('arbitrary'), isNull);
  });
  test(
    'typed options reject shell text, other templates, and unsafe networks',
    () {
      installSettings.validate();
      final json = installSettings.toJson();
      for (final change in [
        {'hostname': 'x; touch /tmp/unsafe'},
        {'node': 'alpha\ncommand'},
        {'storage': 'local,unprivileged=0'},
        {'template': 'local:vztmpl/debian-12-amd64.tar.zst'},
        {'vmid': 99},
        {'cores': 0},
        {'memoryMiB': 128},
        {'vlan': 4095},
        {'ipv4': 'dhcp,gw=1.2.3.4'},
        {'ipv4': 'dhcp', 'gateway': '1.2.3.4'},
        {'ipv4': '192.168.1.2/24', 'gateway': '192.168.2.1'},
        {'ipv4': '192.168.1.0/24', 'gateway': '192.168.1.1'},
        {'ipv4': '127.0.0.2/24', 'gateway': '127.0.0.1'},
      ]) {
        expect(
          () => InstallationSettings.fromJson({...json, ...change}),
          throwsA(isA<ConnectionFailure>()),
          reason: change.toString(),
        );
      }
      final staticIp = InstallationSettings.fromJson({
        ...json,
        'ipv4': '192.168.1.2/24',
        'gateway': '192.168.1.1',
        'vlan': 20,
      });
      expect(
        staticIp.net0,
        'name=eth0,bridge=vmbr0,ip=192.168.1.2/24,ip6=manual,gw=192.168.1.1,tag=20',
      );
      expect(
        InstallationSettings.fromJson(json).digest,
        installSettings.digest,
      );
    },
  );
  test(
    'journal is separate, secret-free, versioned and preserves uncertainty',
    () {
      for (final phase in InstallationPhase.values) {
        final raw = SecureInstallationStore.encode([
          installRecord(phase: phase),
        ]);
        final loaded = SecureInstallationStore.decode(raw).single;
        expect(
          loaded.phase,
          {
                InstallationPhase.running,
                InstallationPhase.reserved,
              }.contains(phase)
              ? InstallationPhase.uncertain
              : phase,
        );
        expect(raw, isNot(contains('password')));
        expect(raw, isNot(contains('ticket')));
        expect(raw, isNot(contains('runner.sh')));
      }
      final data =
          jsonDecode(SecureInstallationStore.encode([installRecord()]))
              as Map<String, dynamic>;
      for (final bad in [
        {...data, 'schemaVersion': 2},
        {
          ...data,
          'records': [...data['records'], ...data['records']],
        },
        {
          ...data,
          'records': [
            {...(data['records'] as List).first, 'fingerprint': 'wrong'},
          ],
        },
      ]) {
        expect(
          () => SecureInstallationStore.decode(jsonEncode(bad)),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    },
  );
  test(
    'completion requires exact run/settings/code/guest and application evidence',
    () {
      final record = installRecord();
      final valid = {
        'id': record.id,
        'settings': record.settings.digest,
        'code': record.runnerDigest,
        'vmid': 900,
        'phase': 'complete',
        'step': 'complete',
        'verified': true,
      };
      expect(
        InstallationController.parseStatus(valid, record).phase,
        InstallationPhase.complete,
      );
      for (final bad in [
        {...valid, 'verified': false},
        {...valid, 'id': 'other'},
        {...valid, 'code': 'other'},
        {...valid, 'settings': 'other'},
        {...valid, 'vmid': 100},
        {...valid, 'step': 'creating'},
        {'vmid': 900, 'exists': true},
        {...valid, 'phase': 'unknown'},
      ]) {
        expect(
          () => InstallationController.parseStatus(bad, record),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    },
  );
  test(
    'all generated shell programs parse without executing downloads',
    () async {
      for (final adapter in InstallationAdapters.all.where(
        (a) => a.target.name == 'createLxc',
      )) {
        final record = InstallationRecord(
          id: installRecord().id,
          connectionId: installRecord().connectionId,
          fingerprint: installRecord().fingerprint,
          routes: installRecord().routes,
          adapterSlug: adapter.slug,
          runnerDigest: InstallationRunner.codeDigest(adapter),
          settings: installSettings,
          submittedAt: DateTime.utc(2026, 10, 8),
          phase: InstallationPhase.reserved,
        );
        final launch = InstallationRunner.launch(record, adapter);
        final match = RegExp(
          "printf '%s' '([A-Za-z0-9+/=]+)' ",
        ).firstMatch(launch)!;
        final runner = utf8.decode(base64Decode(match.group(1)!));
        for (final script in [
          InstallationRunner.guestScript(adapter),
          InstallationRunner.preflight(installSettings),
          launch,
          runner,
          InstallationRunner.status(record),
        ]) {
          final process = await Process.start('/bin/bash', ['-n']);
          process.stdin.write(script);
          await process.stdin.close();
          final error = await process.stderr.transform(utf8.decoder).join();
          expect(await process.exitCode, 0, reason: error);
        }
        expect(launch, isNot(contains('/main/')));
        expect(runner, isNot(contains('pct destroy')));
      }
    },
  );
  test(
    'preflight reads storage API bytes and rejects low, disabled or wrong content storage',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'proxmie-preflight-',
      );
      try {
        final bin = await Directory('${directory.path}/bin').create();
        final mock = File('${bin.path}/fixture');
        await mock.writeAsString(r'''#!/usr/bin/env python3
import json,os,sys
from pathlib import Path
p=Path(os.environ['FIXTURE_ROOT']); cmd=Path(sys.argv[0]).name; args=sys.argv[1:]
if cmd=='id': print('0')
elif cmd=='uname': print('x86_64')
elif cmd=='pveversion': print('pve-manager/9.2.3/example')
elif cmd=='nproc': print('8')
elif cmd=='ip': print('[{"flags":["UP"]}]')
elif cmd=='pvesm':
 assert args[0]=='path', 'pvesm does not provide JSON status'
 print(str(p/'template'))
elif cmd=='pvesh':
 if args[:2]==['get','/cluster/nextid']: sys.exit(0)
 assert args==['get','/nodes/alpha/storage/local/status','--output-format','json']
 print(json.dumps({'active':1,'enabled':int(os.environ.get('ENABLED','1')),
  'content':os.environ.get('CONTENT','images,rootdir'),'avail':int(os.environ['AVAILABLE_BYTES'])}))
''');
        await Process.run('chmod', ['+x', mock.path]);
        for (final name in [
          'id',
          'uname',
          'pveversion',
          'nproc',
          'ip',
          'pvesm',
          'pvesh',
          'pct',
          'systemd-run',
          'flock',
          'sha256sum',
        ]) {
          await Link('${bin.path}/$name').create(mock.path);
        }
        await File(
          '${directory.path}/template',
        ).writeAsString('existing template');
        await File(
          '${directory.path}/meminfo',
        ).writeAsString('MemAvailable: 4194304 kB\n');
        final script = File('${directory.path}/preflight.sh');
        await script.writeAsString(
          InstallationRunner.preflight(
            installSettings,
          ).replaceAll('/proc/meminfo', '${directory.path}/meminfo'),
        );
        for (final scenario in [
          {'AVAILABLE_BYTES': '3221225472'},
          {'AVAILABLE_BYTES': '3221225471'},
          {'AVAILABLE_BYTES': '4194304'},
          {'AVAILABLE_BYTES': '4294967296', 'ENABLED': '0'},
          {'AVAILABLE_BYTES': '4294967296', 'CONTENT': 'images'},
        ].indexed) {
          final result = await Process.run(
            '/bin/bash',
            [script.path],
            environment: {
              'PATH': '${bin.path}:${Platform.environment['PATH']}',
              'FIXTURE_ROOT': directory.path,
              ...scenario.$2,
            },
          );
          if (scenario.$1 == 0) {
            expect(result.exitCode, 0, reason: '${result.stderr}');
            expect(jsonDecode(result.stdout as String)['preflight'], 'ok');
          } else {
            expect(result.exitCode, isNot(0), reason: scenario.$2.toString());
          }
        }
      } finally {
        await directory.delete(recursive: true);
      }
    },
  );
  test(
    'guest setup waits for network and reports fixed failure stages without advancing',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'proxmie-guest-setup-',
      );
      try {
        final bin = await Directory('${directory.path}/bin').create();
        final mock = File('${bin.path}/fixture');
        await mock.writeAsString(r'''#!/usr/bin/env python3
import os,sys
from pathlib import Path
p=Path(os.environ['FIXTURE_ROOT']);cmd=Path(sys.argv[0]).name;args=sys.argv[1:]
with (p/'commands').open('a') as f: f.write(cmd+' '+(args[0] if args else '')+'\n')
if cmd=='dpkg': print('amd64')
elif cmd=='seq': print('1\n2\n3')
elif cmd=='timeout': os.execvp(args[1],args[1:])
elif cmd=='ip':
 n=int((p/'ip-reads').read_text())+1 if (p/'ip-reads').exists() else 1
 (p/'ip-reads').write_text(str(n))
 if n>=3 and os.environ.get('NETWORK_FAIL')!='1': print('default via 192.0.2.1')
elif cmd=='apt-get':
 assert 'Acquire::ForceIPv4=true' in args, 'Downloads must use the reviewed IPv4 network'
 assert (p/'ip-reads').read_text()=='3', 'APT started before route was available'
 sys.exit(1 if os.environ.get('APT_'+args[0].upper()+'_FAIL')=='1' else 0)
elif cmd=='curl':
 assert '--ipv4' in args
 if os.environ.get('DOWNLOAD_FAIL')=='1': sys.exit(1)
 Path(args[args.index('-o')+1]).write_text('fixture archive')
elif cmd=='sha256sum': sys.exit(1 if os.environ.get('HASH_FAIL')=='1' else 0)
''');
        await Process.run('chmod', ['+x', mock.path]);
        for (final name in [
          'dpkg',
          'seq',
          'timeout',
          'ip',
          'getent',
          'sleep',
          'apt-get',
          'curl',
          'sha256sum',
        ]) {
          await Link('${bin.path}/$name').create(mock.path);
        }
        await File(
          '${directory.path}/os-release',
        ).writeAsString('ID=debian\nVERSION_ID=13\n');
        final guest = InstallationRunner.guestScript(
          InstallationAdapters.all.first,
        );
        final end = guest.indexOf('P_GUEST_STAGE=17');
        expect(end, greaterThan(0));
        final script = File('${directory.path}/setup.sh');
        await script.writeAsString(
          guest
              .substring(0, end)
              .replaceAll('/etc/os-release', '${directory.path}/os-release')
              .replaceAll(
                '/tmp/proxmie-application',
                '${directory.path}/artifact',
              ),
        );
        for (final scenario in <(Map<String, String>, int)>[
          ({}, 0),
          ({'NETWORK_FAIL': '1'}, 12),
          ({'APT_UPDATE_FAIL': '1'}, 13),
          ({'APT_INSTALL_FAIL': '1'}, 14),
          ({'DOWNLOAD_FAIL': '1'}, 15),
          ({'HASH_FAIL': '1'}, 16),
        ]) {
          for (final name in ['commands', 'ip-reads', 'artifact']) {
            final file = File('${directory.path}/$name');
            if (await file.exists()) await file.delete();
          }
          final result = await Process.run(
            '/bin/bash',
            [script.path],
            environment: {
              'PATH': '${bin.path}:${Platform.environment['PATH']}',
              'FIXTURE_ROOT': directory.path,
              ...scenario.$1,
            },
          );
          expect(result.exitCode, scenario.$2, reason: '${result.stderr}');
          final commands = await File(
            '${directory.path}/commands',
          ).readAsLines();
          if (scenario.$2 == 12) {
            expect(commands.any((c) => c.startsWith('apt-get')), false);
          }
          if ({12, 13, 14}.contains(scenario.$2)) {
            expect(commands.any((c) => c.startsWith('curl')), false);
          }
        }
      } finally {
        await directory.delete(recursive: true);
      }
    },
  );
  test(
    'sandboxed runner creates exact ID once and leaves failure resources intact',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'proxmie-runner-fixture-',
      );
      try {
        final bin = await Directory('${directory.path}/bin').create();
        final mock = File('${bin.path}/fixture');
        await mock.writeAsString(r'''#!/usr/bin/env python3
import json,os,sys
from pathlib import Path
p=Path(os.environ['FIXTURE_ROOT']); cmd=Path(sys.argv[0]).name; args=sys.argv[1:]
if cmd=='flock': sys.exit(0)
if cmd=='pvesh':
 if args[1].startswith('/nodes/'):
  print(json.dumps({'description':'other guest' if os.environ.get('OWNERSHIP_FAIL')=='1' else (p/'marker').read_text()+'\n','unprivileged':1,'onboot':0}))
 else: sys.exit(1 if os.environ.get('ID_USED')=='1' else 0)
if cmd=='pct':
 mask=os.umask(0);os.umask(mask)
 assert mask==0o022 or args[0] in ('status','config'), 'Private journal mask leaked into guest setup'
 with (p/'commands').open('a') as f: f.write(json.dumps(args)+'\n')
 if args[0]=='create':
  (p/'created').write_text(json.dumps(args)); (p/'marker').write_text(args[args.index('--description')+1])
 elif args[0]=='config': print('description: '+(p/'marker').read_text())
 elif args[0]=='exec':
  if args[3]=='ifquery': print('iface eth0 inet dhcp\niface eth0 inet6 '+('dhcp' if os.environ.get('IPV6_CONFIG_FAIL')=='1' else 'manual'))
  elif args[3]=='ps':
   if os.environ.get('NO_CLIENTS')=='1' or (p/'client-killed').exists(): sys.exit(1)
   if os.environ.get('LATE_CLIENT')=='1' and not (p/'client-read').exists(): (p/'client-read').touch();sys.exit(1)
   print('41 /sbin/dhclient -4 eth0\n42 /sbin/dhclient -6 eth0\n43 /sbin/dhclient -6 eth1')
  elif args[3]=='kill':
   assert args[4:]==['-TERM','42'], 'Only manual eth0 DHCPv6 may be stopped'
   (p/'client-killed').touch()
  elif args[3]=='systemctl': print('activating' if os.environ.get('LATE_CLIENT')=='1' and not (p/'client-killed').exists() else 'active')
  else:
   sys.stdin.read();sys.exit(1 if os.environ.get('EXEC_FAIL')=='1' else 0)
 elif args[0]=='shutdown': sys.exit(1 if os.environ.get('STOP_FAIL')=='1' else 0)
 elif args[0]=='status': print('status: stopped')
''');
        await Process.run('chmod', ['+x', mock.path]);
        for (final name in ['pct', 'pvesh', 'flock']) {
          await Link('${bin.path}/$name').create(mock.path);
        }
        final launch = InstallationRunner.launch(
          installRecord(),
          InstallationAdapters.all.first,
        );
        final match = RegExp(
          "printf '%s' '([A-Za-z0-9+/=]+)' ",
        ).firstMatch(launch)!;
        final source = utf8
            .decode(base64Decode(match.group(1)!))
            .replaceAll('/var/lib/proxmie-installs', directory.path);
        await Directory('${directory.path}/${installRecord().id}').create();
        final script = File('${directory.path}/runner.sh');
        await script.writeAsString(source);
        final state = File(
          '${directory.path}/${installRecord().id}/state.json',
        );
        for (final scenario in [
          <String, String>{},
          {'EXEC_FAIL': '1'},
          {'STOP_FAIL': '1'},
          {'ID_USED': '1'},
          {'OWNERSHIP_FAIL': '1'},
          {'IPV6_CONFIG_FAIL': '1'},
          {'NO_CLIENTS': '1'},
          {'LATE_CLIENT': '1'},
        ]) {
          for (final name in ['client-killed', 'client-read']) {
            final file = File('${directory.path}/$name');
            if (await file.exists()) await file.delete();
          }
          final commands = File('${directory.path}/commands');
          if (await commands.exists()) await commands.delete();
          final result = await Process.run(
            '/bin/bash',
            [script.path],
            environment: {
              'PATH': '${bin.path}:${Platform.environment['PATH']}',
              'FIXTURE_ROOT': directory.path,
              ...scenario,
            },
          );
          final data = jsonDecode(await state.readAsString()) as Map;
          final successful =
              scenario.isEmpty ||
              scenario.containsKey('NO_CLIENTS') ||
              scenario.containsKey('LATE_CLIENT');
          expect(
            data['phase'],
            successful ? 'complete' : 'failed',
            reason: '${result.stderr}',
          );
          expect(data['verified'], successful);
          final rows = await commands.exists()
              ? await commands.readAsLines()
              : <String>[];
          expect(
            rows.where((r) => r.contains('"create"')).length,
            scenario.containsKey('ID_USED') ? 0 : 1,
          );
          expect(rows.any((r) => r.contains('"destroy"')), false);
          if (scenario.isEmpty) {
            expect(rows.where((r) => r.contains('"kill"')).length, 1);
          }
          if (scenario.containsKey('IPV6_CONFIG_FAIL')) {
            expect(data['failureCode'], 12);
            expect(
              rows.any((r) => r.contains('"kill"') || r.contains('"bash"')),
              false,
            );
          }
          if (scenario.containsKey('NO_CLIENTS')) {
            expect(rows.any((r) => r.contains('"kill"')), false);
          }
          if (scenario.containsKey('OWNERSHIP_FAIL')) {
            expect(data['step'], 'creating');
            expect(rows.any((r) => r.contains('"start"')), false);
          }
          if (scenario.isEmpty) {
            final created =
                jsonDecode(
                      await File('${directory.path}/created').readAsString(),
                    )
                    as List;
            expect(created.take(3).toList(), [
              'create',
              '900',
              installSettings.template,
            ]);
            expect(created[created.indexOf('--unprivileged') + 1], '1');
            expect(created[created.indexOf('--onboot') + 1], '0');
            expect(created[created.indexOf('--start') + 1], '0');
          }
        }
      } finally {
        await directory.delete(recursive: true);
      }
    },
  );
}
