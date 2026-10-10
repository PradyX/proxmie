import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/scripts/data/expanded_installation_runner.dart';
import 'package:proxmie/features/scripts/data/installation_runner.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';

import 'installation_fixtures.dart';

const vmSettings = InstallationSettings.vm(
  node: 'alpha',
  vmid: 901,
  hostname: 'haos-test',
  storage: 'local',
  bridge: 'vmbr0',
);
InstallationRecord recordFor(
  InstallationAdapter adapter,
  InstallationSettings settings,
) => InstallationRecord(
  id: installRecord().id,
  connectionId: installRecord().connectionId,
  fingerprint: installRecord().fingerprint,
  routes: installRecord().routes,
  adapterSlug: adapter.slug,
  runnerDigest: InstallationRunner.codeDigest(adapter),
  settings: settings,
  submittedAt: DateTime.utc(2026, 10, 8),
  phase: InstallationPhase.reserved,
);

void main() {
  test(
    'typed VM/addon/host settings preserve schema-1 LXC records and reject unsafe targets',
    () {
      expect(installSettings.toJson(), isNot(contains('target')));
      for (final settings in [
        vmSettings,
        InstallationSettings.addon(
          node: 'alpha',
          vmid: 901,
          hostname: 'guest',
          targetDigest: 'a' * 64,
          backupConfirmed: true,
        ),
        InstallationSettings.host(
          node: 'alpha',
          governor: 'powersave',
          targetDigest: 'a' * 64,
        ),
      ]) {
        settings.validate();
        final adapter = InstallationAdapters.all.singleWhere(
          (a) => a.target == settings.target,
        );
        final record = recordFor(adapter, settings);
        final restored = SecureInstallationStore.decode(
          SecureInstallationStore.encode([record]),
        ).single;
        expect(restored.settings.digest, settings.digest);
        expect(restored.phase, InstallationPhase.uncertain);
      }
      for (final settings in [
        const InstallationSettings.vm(
          node: 'alpha',
          vmid: 901,
          hostname: 'test',
          storage: 'local',
          bridge: 'vmbr0',
          memoryMiB: 512,
        ),
        InstallationSettings.addon(
          node: 'alpha',
          vmid: 100,
          hostname: 'heimdall-dashboard',
          targetDigest: 'a' * 64,
          backupConfirmed: true,
        ),
        InstallationSettings.addon(
          node: 'alpha',
          vmid: 901,
          hostname: 'guest',
          targetDigest: 'a' * 64,
          backupConfirmed: false,
        ),
        InstallationSettings.host(
          node: 'alpha',
          governor: 'powersave; reboot',
          targetDigest: 'a' * 64,
        ),
        const InstallationSettings.host(
          node: 'alpha',
          governor: 'powersave',
          targetDigest: 'unknown',
        ),
      ]) {
        expect(settings.validate, throwsA(isA<ConnectionFailure>()));
      }
    },
  );

  test(
    'each selected adapter requires its exact source, type and supported host family',
    () {
      for (final adapter in InstallationAdapters.all.where(
        (a) => a.target != ScriptTarget.createLxc,
      )) {
        CommunityScript entry({
          ScriptTarget? target,
          String? path,
          List<String>? executes,
        }) => CommunityScript(
          id: adapter.slug,
          slug: adapter.slug,
          name: adapter.name,
          description: 'Fixture',
          target: target ?? adapter.target,
          status: UpstreamScriptStatus.listed,
          categories: const [],
          platforms: const ['pve'],
          executesOn: executes ?? const ['pve'],
          architectures: const ['amd64'],
          source: Uri.https(
            'github.com',
            '/community-scripts/ProxmoxVE/blob/main/${path ?? adapter.sourcePath}',
          ),
        );
        expect(InstallationAdapters.forEntry(entry()), adapter);
        expect(
          InstallationAdapters.forEntry(entry(target: ScriptTarget.createLxc)),
          isNull,
        );
        expect(
          InstallationAdapters.forEntry(entry(path: 'tools/pve/execute.sh')),
          isNull,
        );
        expect(
          InstallationAdapters.forEntry(entry(executes: const ['pbs'])),
          isNull,
        );
      }
    },
  );

  test(
    'expanded generated shell and embedded Python compile without running infrastructure commands',
    () async {
      final directory = await Directory.systemTemp.createTemp(
        'proxmie-expanded-syntax-',
      );
      try {
        for (final adapter in InstallationAdapters.all.where(
          (a) => a.target != ScriptTarget.createLxc,
        )) {
          final settings = switch (adapter.target) {
            ScriptTarget.createVm => vmSettings,
            ScriptTarget.guestAddon => InstallationSettings.addon(
              node: 'alpha',
              vmid: 901,
              hostname: 'guest',
              targetDigest: 'a' * 64,
              backupConfirmed: true,
            ),
            _ => InstallationSettings.host(
              node: 'alpha',
              governor: 'powersave',
              targetDigest: 'a' * 64,
            ),
          };
          final record = recordFor(adapter, settings);
          final launch = InstallationRunner.launch(record, adapter);
          expect(
            launch,
            contains(
              'RuntimeMaxSec=${adapter.target == ScriptTarget.createVm ? 4500 : 1800}',
            ),
          );
          final runner = utf8.decode(
            base64Decode(
              RegExp(
                "printf '%s' '([A-Za-z0-9+/=]+)' ",
              ).firstMatch(launch)!.group(1)!,
            ),
          );
          for (final script in [
            launch,
            runner,
            InstallationRunner.preflight(settings),
            InstallationRunner.status(record),
            if (adapter.target != ScriptTarget.createVm)
              ExpandedInstallationRunner.inspect(
                'alpha',
                adapter.target,
                vmid: 901,
              ),
          ]) {
            final file = File('${directory.path}/script.sh');
            await file.writeAsString(script);
            final parsed = await Process.run('/bin/bash', ['-n', file.path]);
            expect(parsed.exitCode, 0, reason: '${parsed.stderr}');
            for (final match in RegExp(
              r"<<'(PROXMIE_[A-Z_]+)'\n([\s\S]*?)\n\1",
            ).allMatches(script)) {
              final source = File('${directory.path}/program.py');
              await source.writeAsString(match.group(2)!);
              final result = await Process.run('python3', [
                '-c',
                'import pathlib;compile(pathlib.Path(__import__("sys").argv[1]).read_text(),"fixture","exec")',
                source.path,
              ]);
              expect(result.exitCode, 0, reason: '${result.stderr}');
            }
          }
          expect(
            runner,
            isNot(
              contains(
                'raw.githubusercontent.com/community-scripts/ProxmoxVE/main/',
              ),
            ),
          );
          expect(runner, isNot(contains('qm destroy')));
          expect(runner, isNot(contains('pct destroy')));
        }
      } finally {
        await directory.delete(recursive: true);
      }
    },
  );

  test(
    'actual VM runner creates one owned stopped appliance and preserves partial failures',
    () async {
      final dir = await Directory.systemTemp.createTemp('proxmie-vm-runner-');
      try {
        final bin = await Directory('${dir.path}/bin').create();
        final mock = File('${bin.path}/fixture');
        await mock.writeAsString(_vmMock);
        await Process.run('chmod', ['+x', mock.path]);
        for (final name in [
          'pvesh',
          'qm',
          'qemu-img',
          'curl',
          'sha256sum',
          'flock',
        ]) {
          await Link('${bin.path}/$name').create(mock.path);
        }
        final adapter = InstallationAdapters.bySlug('haos-vm')!;
        final record = recordFor(adapter, vmSettings);
        final launch = InstallationRunner.launch(record, adapter);
        final uid = (await Process.run('id', ['-u'])).stdout.toString().trim();
        final code = utf8
            .decode(
              base64Decode(
                RegExp(
                  "printf '%s' '([A-Za-z0-9+/=]+)' ",
                ).firstMatch(launch)!.group(1)!,
              ),
            )
            .replaceAll('/var/lib/proxmie-installs', dir.path)
            .replaceAll('s.st_uid==0', 's.st_uid==$uid');
        final runDir = await Directory('${dir.path}/${record.id}').create();
        final script = File('${dir.path}/run.sh');
        await script.writeAsString(code);
        for (final scenario in [
          {},
          {'HASH_FAIL': '1'},
          {'ID_USED': '1'},
          {'OWNERSHIP_FAIL': '1'},
          {'IMPORT_FAIL': '1'},
          {'IMPORT_AMBIGUOUS': '1'},
          {'RESIZE_FAIL': '1'},
          {'INVALID_MEMORY': '1'},
          {'CACHE_SYMLINK': '1'},
          {'CACHE_MODE': '1'},
        ]) {
          for (final name in [
            'config',
            'commands',
            '${record.id}/image.xz',
            '${record.id}/image.qcow2',
          ]) {
            final f = File('${dir.path}/$name');
            if (await f.exists()) await f.delete();
          }
          final cache = File(
            '${dir.path}/downloads/${adapter.artifactSha256}.xz',
          );
          if (scenario.containsKey('CACHE_SYMLINK')) {
            if (await cache.exists()) await cache.delete();
            await Link(cache.path).create('${dir.path}/config');
          }
          if (scenario.containsKey('CACHE_MODE')) {
            if (await Link(cache.path).exists()) {
              await Link(cache.path).delete();
            }
            await cache.writeAsString('unverified prefix');
            await Process.run('chmod', ['644', cache.path]);
          }
          final result = await Process.run(
            '/bin/bash',
            [script.path],
            environment: {
              'PATH': '${bin.path}:${Platform.environment['PATH']}',
              'FIXTURE_ROOT': dir.path,
              ...Map<String, String>.from(scenario),
            },
          );
          final state =
              jsonDecode(await File('${runDir.path}/state.json').readAsString())
                  as Map;
          final commands = await File('${dir.path}/commands').exists()
              ? await File('${dir.path}/commands').readAsLines()
              : <String>[];
          expect(
            state['phase'],
            scenario.isEmpty ? 'complete' : 'failed',
            reason: '${result.stderr}',
          );
          expect(state['verified'], scenario.isEmpty);
          expect(
            commands.where((c) => c.startsWith('qm create')).length,
            scenario.containsKey('HASH_FAIL') ||
                    scenario.containsKey('ID_USED') ||
                    scenario.containsKey('CACHE_SYMLINK') ||
                    scenario.containsKey('CACHE_MODE')
                ? 0
                : 1,
          );
          expect(
            commands.any(
              (c) => c.startsWith('qm start') || c.startsWith('qm destroy'),
            ),
            false,
          );
          if (scenario.isEmpty) expect(state['evidence'], 'appliance');
        }
      } finally {
        await dir.delete(recursive: true);
      }
    },
  );
  test(
    'actual existing-LXC runner verifies a pinned package and rejects public listeners',
    () async {
      final dir = await Directory.systemTemp.createTemp(
        'proxmie-addon-runner-',
      );
      try {
        final bin = await Directory('${dir.path}/bin').create();
        final mock = File('${bin.path}/fixture');
        await mock.writeAsString(_addonMock);
        await Process.run('chmod', ['+x', mock.path]);
        for (final name in [
          'pvesh',
          'pct',
          'apt-get',
          'dpkg',
          'dpkg-query',
          'curl',
          'sha256sum',
          'systemctl',
          'ss',
          'flock',
          'sleep',
        ]) {
          await Link('${bin.path}/$name').create(mock.path);
        }
        final config = {
          'hostname': 'addon-test',
          'unprivileged': 1,
          'ostype': 'debian',
          'onboot': 1,
          'memory': 512,
        };
        await File('${dir.path}/config').writeAsString(jsonEncode(config));
        final hash = await Process.run('python3', [
          '-c',
          'import hashlib,json,sys;print(hashlib.sha256(json.dumps(json.loads(sys.argv[1]),sort_keys=True,separators=(",",":")).encode()).hexdigest())',
          jsonEncode(config),
        ]);
        final settings = InstallationSettings.addon(
          node: 'alpha',
          vmid: 901,
          hostname: 'addon-test',
          targetDigest: hash.stdout.toString().trim(),
          backupConfirmed: true,
        );
        final adapter = InstallationAdapters.bySlug('glances')!;
        final record = recordFor(adapter, settings);
        final launch = InstallationRunner.launch(record, adapter);
        final code = utf8
            .decode(
              base64Decode(
                RegExp(
                  "printf '%s' '([A-Za-z0-9+/=]+)' ",
                ).firstMatch(launch)!.group(1)!,
              ),
            )
            .replaceAll('/var/lib/proxmie-installs', dir.path);
        final runDir = await Directory('${dir.path}/${record.id}').create();
        final script = File('${dir.path}/run.sh');
        await script.writeAsString(code);
        for (final scenario in [
          {},
          {'CONFIG_CHANGED': '1'},
          {'GUEST_INCOMPATIBLE': '1'},
          {'HASH_FAIL': '1'},
          {'PUBLIC_LISTENER': '1'},
          {'VERSION_FAIL': '1'},
          {'APP_VERSION_FAIL': '1'},
        ]) {
          for (final name in ['installed', 'commands']) {
            final f = File('${dir.path}/$name');
            if (await f.exists()) await f.delete();
          }
          final executable = Link('${bin.path}/glances');
          if (await executable.exists()) await executable.delete();
          final result = await Process.run(
            '/bin/bash',
            [script.path],
            environment: {
              'PATH': '${bin.path}:${Platform.environment['PATH']}',
              'FIXTURE_ROOT': dir.path,
              ...Map<String, String>.from(scenario),
            },
          );
          final state =
              jsonDecode(await File('${runDir.path}/state.json').readAsString())
                  as Map;
          final commands = await File('${dir.path}/commands').readAsLines();
          expect(
            state['phase'],
            scenario.isEmpty ? 'complete' : 'failed',
            reason: '${result.stderr}',
          );
          expect(
            commands.any(
              (c) =>
                  c.startsWith('pct create') ||
                  c.startsWith('pct start') ||
                  c.startsWith('pct shutdown') ||
                  c.startsWith('pct destroy'),
            ),
            false,
          );
          expect(
            await File('${dir.path}/config').readAsString(),
            jsonEncode(config),
          );
          if (scenario.containsKey('CONFIG_CHANGED') ||
              scenario.containsKey('GUEST_INCOMPATIBLE')) {
            expect(await File('${dir.path}/installed').exists(), false);
          }
          if (scenario.isEmpty) {
            expect(state['evidence'], 'glances-local-server');
          }
        }
      } finally {
        await dir.delete(recursive: true);
      }
    },
  );
  test(
    'actual host runner binds policy state, records prior values, and reports partial writes honestly',
    () async {
      final temporary = await Directory.systemTemp.createTemp(
        'proxmie-governor-runner-',
      );
      final dir = Directory(await temporary.resolveSymbolicLinks());
      try {
        final policies = await Directory('${dir.path}/policies').create();
        final bin = await Directory('${dir.path}/bin').create();
        final flock = File('${bin.path}/flock');
        await flock.writeAsString('#!/bin/sh\nexit 0\n');
        await Process.run('chmod', ['+x', flock.path]);
        final rows = [
          for (var i = 0; i < 2; i++)
            {
              'policy': 'policy$i',
              'current': 'performance',
              'available': ['performance', 'powersave'],
            },
        ];
        final encoded = jsonEncode(rows);
        final hashProcess = await Process.run('python3', [
          '-c',
          'import hashlib,json,sys;print(hashlib.sha256(json.dumps(json.loads(sys.argv[1]),sort_keys=True,separators=(",",":")).encode()).hexdigest())',
          encoded,
        ]);
        final settings = InstallationSettings.host(
          node: 'alpha',
          governor: 'powersave',
          targetDigest: hashProcess.stdout.toString().trim(),
        );
        final adapter = InstallationAdapters.bySlug('scaling-governor')!;
        final record = recordFor(adapter, settings);
        final launch = InstallationRunner.launch(record, adapter);
        final code = utf8
            .decode(
              base64Decode(
                RegExp(
                  "printf '%s' '([A-Za-z0-9+/=]+)' ",
                ).firstMatch(launch)!.group(1)!,
              ),
            )
            .replaceAll('/var/lib/proxmie-installs', dir.path)
            .replaceAll('/sys/devices/system/cpu/cpufreq', policies.path);
        final runDir = await Directory('${dir.path}/${record.id}').create();
        final script = File('${dir.path}/run.sh');
        await script.writeAsString(code);
        await File('${dir.path}/sitecustomize.py').writeAsString(r'''
import builtins,os
original=builtins.open
def guarded(path,mode='r',*args,**kwargs):
 if os.environ.get('PARTIAL_WRITE') and str(path).endswith('/policy1/scaling_governor') and mode=='w':raise OSError('fixture denied')
 if os.environ.get('INTERVENING_CHANGE') and str(path).endswith('/policy0/scaling_governor') and mode=='w':
  with original(str(path).replace('/policy0/','/policy1/'),'w') as f:f.write('powersave')
 return original(path,mode,*args,**kwargs)
builtins.open=guarded
''');
        for (final scenario in [
          {},
          {'PARTIAL_WRITE': '1'},
          {'INTERVENING_CHANGE': '1'},
          {'STATE_CHANGED': '1'},
          {'SYMLINK_POLICY': '1'},
        ]) {
          for (var i = 0; i < 2; i++) {
            final path = '${policies.path}/policy$i';
            if (await FileSystemEntity.isLink(path)) await Link(path).delete();
            if (!await Directory(path).exists()) await Directory(path).create();
            await File('$path/scaling_governor').writeAsString(
              scenario.containsKey('STATE_CHANGED') && i == 1
                  ? 'powersave'
                  : 'performance',
            );
            await File(
              '$path/scaling_available_governors',
            ).writeAsString('performance powersave');
          }
          if (scenario.containsKey('SYMLINK_POLICY')) {
            await Directory('${policies.path}/policy1').delete(recursive: true);
            await Link(
              '${policies.path}/policy1',
            ).create('${policies.path}/policy0');
          }
          final previous = File('${runDir.path}/previous.json');
          if (await previous.exists()) await previous.delete();
          final result = await Process.run(
            '/bin/bash',
            [script.path],
            environment: {
              'PATH': '${bin.path}:${Platform.environment['PATH']}',
              'PYTHONPATH': dir.path,
              ...Map<String, String>.from(scenario),
            },
          );
          final state =
              jsonDecode(await File('${runDir.path}/state.json').readAsString())
                  as Map;
          expect(
            state['phase'],
            scenario.isEmpty ? 'complete' : 'failed',
            reason: '${result.stderr}',
          );
          if (scenario.isEmpty ||
              scenario.containsKey('PARTIAL_WRITE') ||
              scenario.containsKey('INTERVENING_CHANGE')) {
            expect(jsonDecode(await previous.readAsString()), rows);
            expect(
              await File(
                '${policies.path}/policy0/scaling_governor',
              ).readAsString(),
              'powersave',
            );
            expect(
              await File(
                '${policies.path}/policy1/scaling_governor',
              ).readAsString(),
              scenario.containsKey('PARTIAL_WRITE')
                  ? 'performance'
                  : 'powersave',
            );
          } else {
            expect(await previous.exists(), false);
            expect(
              await File(
                '${policies.path}/policy0/scaling_governor',
              ).readAsString(),
              'performance',
            );
          }
        }
      } finally {
        await dir.delete(recursive: true);
      }
    },
  );
}

const _vmMock = r'''#!/usr/bin/env python3
import json,lzma,os,sys
from pathlib import Path
p=Path(os.environ['FIXTURE_ROOT']);cmd=Path(sys.argv[0]).name;args=sys.argv[1:]
with (p/'commands').open('a') as f:f.write(cmd+' '+' '.join(args)+'\n')
if cmd=='flock':sys.exit(0)
if cmd=='sha256sum':sys.exit(1 if os.environ.get('HASH_FAIL') else 0)
if cmd=='curl':Path(args[args.index('-o')+1]).write_bytes(lzma.compress(b'fixture qcow2'));sys.exit(0)
if cmd=='qemu-img':print(json.dumps({'format':'qcow2','virtual-size':8*1073741824}));sys.exit(0)
if cmd=='pvesh':
 if args[1]=='/cluster/nextid':sys.exit(1 if os.environ.get('ID_USED') else 0)
 c=json.loads((p/'config').read_text())
 if os.environ.get('OWNERSHIP_FAIL'):c['description']='someone else'
 print(json.dumps(c));sys.exit(0)
if cmd=='qm':
 if args[0]=='status':print('status: stopped');sys.exit(0)
 if args[0]=='create':
  c={k.removeprefix('--'):args[i+1] for i,k in enumerate(args) if k.startswith('--')}
  for k in ('cores','onboot'):c[k]=int(c[k])
  # VE 9.2.3 returns memory as a decimal string.
  if os.environ.get('INVALID_MEMORY'):c['memory']='4096.5'
 else:c=json.loads((p/'config').read_text())
 if args[0]=='importdisk':
  if os.environ.get('IMPORT_FAIL'):sys.exit(1)
  c['unused0']='local:901/vm-901-disk-0.raw'
  if os.environ.get('IMPORT_AMBIGUOUS'):c['unused1']='local:901/vm-901-disk-1.raw'
 if args[0]=='set':
  c.update({k.removeprefix('--'):args[i+1] for i,k in enumerate(args) if k.startswith('--')})
  c.pop('unused0',None);c['scsi0']+=',size=8G'
 if args[0]=='resize':
  if os.environ.get('RESIZE_FAIL'):sys.exit(1)
  c['scsi0']=c['scsi0'].replace('size=8G','size='+args[-1])
 (p/'config').write_text(json.dumps(c));sys.exit(0)
sys.exit(1)
''';

const _addonMock = r'''#!/usr/bin/env python3
import json,os,subprocess,sys
from pathlib import Path
p=Path(os.environ['FIXTURE_ROOT']);cmd=Path(sys.argv[0]).name;args=sys.argv[1:]
with (p/'commands').open('a') as f:f.write(cmd+' '+' '.join(args)+'\n')
if cmd in ('flock','sleep','systemctl'):sys.exit(0)
if cmd=='sha256sum':sys.exit(1 if os.environ.get('HASH_FAIL') else 0)
if cmd=='curl':Path(args[args.index('-o')+1]).write_bytes(b'fixture Debian package');sys.exit(0)
if cmd=='dpkg':print('amd64');sys.exit(0)
if cmd=='dpkg-query':
 if not (p/'installed').exists():sys.exit(1)
 print('installed' if 'Status' in ' '.join(args) else ('wrong' if os.environ.get('VERSION_FAIL') else '4.3.1+dfsg-1'));sys.exit(0)
if cmd=='glances':print('Glances version:\t'+('4.3.10' if os.environ.get('APP_VERSION_FAIL') else '4.3.1')+'\nGlances API version:\t4\nPsUtil version:\t7.0.0');sys.exit(0)
if cmd=='ss':print('LISTEN 0 128 '+('0.0.0.0' if os.environ.get('PUBLIC_LISTENER') else '127.0.0.1')+':61209 0.0.0.0:*');sys.exit(0)
if cmd=='apt-get':
 if any(a.endswith('application.deb') for a in args):
  (p/'installed').touch();(Path(sys.argv[0]).parent/'glances').symlink_to(Path(sys.argv[0]).parent/'fixture')
 sys.exit(0)
if cmd=='pvesh':
 c=json.loads((p/'config').read_text())
 if os.environ.get('CONFIG_CHANGED'):c['hostname']='different guest'
 print(json.dumps(c));sys.exit(0)
if cmd=='pct':
 assert args[1]=='901'
 if args[0]=='status':print('status: running');sys.exit(0)
 if args[0]=='exec' and args[3:5]==['bash','-c']:sys.exit(1 if os.environ.get('GUEST_INCOMPATIBLE') else 0)
 if args[0]=='exec' and args[3:5]==['bash','-se']:
  script=sys.stdin.read()
  script=script.replace('test "$(. /etc/os-release; echo "$ID:$VERSION_ID")" = debian:13','true')
  process=subprocess.run(['/bin/bash','-se'],input=script,text=True);sys.exit(process.returncode)
sys.exit(1)
''';
