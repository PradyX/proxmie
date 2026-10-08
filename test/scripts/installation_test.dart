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
      InstallationAdapters.forEntry(fixtureCatalog().entry('haos-vm')!),
      isNull,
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
      for (final adapter in InstallationAdapters.all) {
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
if cmd=='pvesh': sys.exit(1 if os.environ.get('ID_USED')=='1' else 0)
if cmd=='pct':
 with (p/'commands').open('a') as f: f.write(json.dumps(args)+'\n')
 if args[0]=='create':
  (p/'created').write_text(json.dumps(args)); (p/'marker').write_text(args[args.index('--description')+1])
 elif args[0]=='config': print('description: '+(p/'marker').read_text())
 elif args[0]=='exec':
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
        ]) {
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
          expect(
            data['phase'],
            scenario.isEmpty ? 'complete' : 'failed',
            reason: '${result.stderr}',
          );
          expect(data['verified'], scenario.isEmpty);
          final rows = await commands.exists()
              ? await commands.readAsLines()
              : <String>[];
          expect(
            rows.where((r) => r.contains('"create"')).length,
            scenario.containsKey('ID_USED') ? 0 : 1,
          );
          expect(rows.any((r) => r.contains('"destroy"')), false);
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
