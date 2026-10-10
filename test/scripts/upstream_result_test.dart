import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/scripts/data/upstream_result.dart';

void main() {
  final id = 'upstream-${'a' * 32}';
  final digest = 'b' * 64;
  late Directory temp;
  late String uid;
  setUp(() async {
    temp = await Directory.systemTemp.createTemp('proxmie-result-');
    uid = (await Process.run('id', ['-u'])).stdout.toString().trim();
  });
  tearDown(() async => temp.delete(recursive: true));
  String local(String code) => code
      .replaceAll('/var/lib/proxmie-upstream', '${temp.path}/receipts')
      .replaceAll('os.getuid()==0', 'os.getuid()==$uid')
      .replaceAll('s.st_uid==0', 's.st_uid==$uid');
  Future<Map> read() async {
    final result = await Process.run('bash', [
      '-c',
      local(UpstreamResult.read(id, digest)),
    ]);
    expect(result.exitCode, 0, reason: result.stderr.toString());
    return jsonDecode(result.stdout.toString()) as Map;
  }

  test(
    'interactive stdin and missed nonzero exit remain recoverable; exclusive claim blocks replay',
    () async {
      final command = local(
        UpstreamResult.wrap(
          r'read -r choice; test "$choice" = yes; exit 7',
          id,
          digest,
        ),
      );
      final process = await Process.start('bash', ['-c', command]);
      process.stdin.writeln('yes');
      await process.stdin.close();
      expect(await process.exitCode, 7);
      expect(UpstreamResult.parse(await read(), id, digest), 7);
      final replay = await Process.run('bash', ['-c', command]);
      expect(replay.exitCode, 125);
      expect(UpstreamResult.parse(await read(), id, digest), 7);
    },
  );

  test(
    'TERM produces interruption receipt without executing another command',
    () async {
      final process = await Process.start('bash', [
        '-c',
        local(UpstreamResult.wrap('while :; do sleep .1; done', id, digest)),
      ]);
      for (
        var n = 0;
        n < 100 && !File('${temp.path}/receipts/$id/result.json').existsSync();
        n++
      ) {
        await Future<void>.delayed(const Duration(milliseconds: 10));
      }
      expect(UpstreamResult.parse(await read(), id, digest), isNull);
      process.kill(ProcessSignal.sigterm);
      expect(await process.exitCode.timeout(const Duration(seconds: 5)), 143);
      expect(UpstreamResult.parse(await read(), id, digest), 143);
    },
  );

  test('changed identity and malformed codes cannot become results', () {
    for (final row in [
      {'id': id, 'digest': 'c' * 64, 'phase': 'exited', 'exitCode': 0},
      {'id': id, 'digest': digest, 'phase': 'exited', 'exitCode': true},
      {'id': id, 'digest': digest, 'phase': 'exited', 'exitCode': 256},
      {'id': id, 'digest': digest, 'phase': 'started', 'exitCode': 0},
    ]) {
      expect(() => UpstreamResult.parse(row, id, digest), throwsA(anything));
    }
  });

  test('symlink receipt is rejected by read-only lookup', () async {
    await Process.run('bash', [
      '-c',
      local(UpstreamResult.wrap('exit 0', id, digest)),
    ]);
    final file = File('${temp.path}/receipts/$id/result.json');
    final raw = await file.readAsString();
    await file.delete();
    final alternate = File('${temp.path}/other');
    await alternate.writeAsString(raw);
    await Link(file.path).create(alternate.path);
    final result = await Process.run('bash', [
      '-c',
      local(UpstreamResult.read(id, digest)),
    ]);
    expect(result.exitCode, isNot(0));
  });
}
