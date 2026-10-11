import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/scripts/data/upstream_result.dart';
import 'package:proxmie/features/scripts/data/upstream_tmux.dart';
import 'package:proxmie/features/scripts/data/upstream_terminal_execution.dart';
import 'package:proxmie/features/scripts/domain/upstream_script.dart';

import 'fixtures.dart';

void main() {
  final id = 'upstream-${'a' * 32}', digest = 'b' * 64;
  late Directory temp;
  late String uid;
  late String client;
  setUp(() async {
    temp = await Directory.systemTemp.createTemp('proxmie-tmux-');
    uid = (await Process.run('id', ['-u'])).stdout.toString().trim();
    // Replace the fixed client inside already-quoted production commands.
    // The fixture's generated path has no shell metacharacters.
    expect(RegExp(r'^[a-zA-Z0-9_./-]+$').hasMatch(temp.path), true);
    client = 'tmux -S ${temp.path}/socket -f /dev/null';
  });
  tearDown(() async {
    await Process.run('bash', ['-c', '$client kill-server']);
    await temp.delete(recursive: true);
  });
  String localPlain(String code) => code
      .replaceAll(UpstreamTmux.client, client)
      .replaceAll('/var/lib/proxmie-upstream', '${temp.path}/receipts')
      .replaceAll('os.getuid()==0', 'os.getuid()==$uid')
      .replaceAll('s.st_uid==0', 's.st_uid==$uid');
  String local(String code) => localPlain(code).replaceAllMapped(
    RegExp(r'[A-Za-z0-9+/=\n]{200,}'),
    (match) {
      try {
        final runner = utf8.decode(
          base64Decode(match[0]!.replaceAll('\n', '')),
        );
        if (!runner.contains('__proxmie_record')) return match[0]!;
        return base64Encode(
          utf8.encode(localPlain(runner)),
        ).replaceAllMapped(RegExp(r'.{512}'), (part) => '${part[0]}\n');
      } catch (_) {
        return match[0]!;
      }
    },
  );

  for (final state in ['present', 'absent', 'failure']) {
    test(
      'tmux preparation $state checks before installing and before readiness',
      () async {
        final installed = '${temp.path}/installed',
            calls = '${temp.path}/calls';
        if (state == 'present') await File(installed).writeAsString('yes');
        final result = await Process.run('bash', [
          '-c',
          '''
id() { printf 0; }
command() { if test "\$1 \$2" = '-v tmux'; then test -f '$installed'; else builtin command "\$@"; fi; }
timeout() { shift; "\$@"; }
apt-get() { printf '%s\\n' "\$*" >> '$calls'; ${state == 'failure' ? 'return 7;' : 'if test "\$1" = install; then touch \'$installed\'; fi;'} }
${UpstreamTmux.prepare("printf READY", "printf UNAVAILABLE")}
''',
        ]);
        expect(
          result.stdout.toString(),
          contains(state == 'failure' ? 'UNAVAILABLE' : 'READY'),
        );
        if (state == 'present') {
          expect(File(calls).existsSync(), false);
        } else {
          expect(
            await File(calls).readAsLines(),
            state == 'failure'
                ? ['update']
                : ['update', 'install -y --no-install-recommends tmux'],
          );
        }
      },
    );
  }

  test(
    'real tmux preserves interactive prompt through client death and reattachment, without replay',
    () async {
      final payload =
          "printf 'Choose resources: '; read -r answer; printf '\\nselected:%s\\n' \"\$answer\"; printf run >> '${temp.path}/count'; exit 7";
      final curl = File('${temp.path}/curl');
      await curl.writeAsString(
        '#!/bin/bash\nprintf %s ${UpstreamResult.quote(payload)}\n',
      );
      await Process.run('chmod', ['700', curl.path]);
      final execution = UpstreamTerminalExecution(
        submit: (_) => true,
        changed: () {},
        nonce: id.substring(9),
      );
      final command = local(
        execution.command(
          UpstreamScript.fromEntry(fixtureCatalog().entry('victorialogs')!)!,
          resultId: id,
          resultDigest: digest,
          persistentTerminal: true,
        ),
      ).trimRight();
      // Input goes through a real canonical terminal, whose per-line capacity
      // is finite. The multiline, quoted receipt writer must fit each line.
      expect(
        command.split('\n').every((line) => utf8.encode(line).length < 4096),
        true,
      );
      final attach = local(
        UpstreamTmux.attach(id, digest, 'printf STARTED', 'printf MISSING'),
      );
      final python = r'''
import os,sys,pty,select,time,signal
def attach(command,answer):
 pid,fd=pty.fork()
 if pid==0:
  os.environ['TERM']='xterm-256color';os.environ['PS1']='PROXMIE_SHELL>'
  os.execvp('bash',['bash','--noprofile','--norc'])
 output=b'';deadline=time.monotonic()+5
 while time.monotonic()<deadline:
  if select.select([fd],[],[],.05)[0]:output+=os.read(fd,65536)
  if b'PROXMIE_SHELL>' in output:break
 assert b'PROXMIE_SHELL>' in output,repr(output)
 data=command.encode()+b'\r';output=b'';deadline=time.monotonic()+10;next_write=0
 os.set_blocking(fd,False)
 while time.monotonic()<deadline:
  readable,writable,_=select.select([fd],[fd] if data and time.monotonic()>=next_write else [],[],.01)
  if writable:
   try:
    n=os.write(fd,data[:256]);data=data[n:];next_write=time.monotonic()+.02
   except BlockingIOError:pass
  if readable:
   try:output+=os.read(fd,65536)
   except OSError:break
  if not data and b'Choose resources:' in output:break
 assert b'Choose resources:' in output,repr(output)
 if answer:
  os.write(fd,b'2 CPUs\r');deadline=time.monotonic()+5
  while time.monotonic()<deadline:
   if select.select([fd],[],[],.05)[0]:
    try:output+=os.read(fd,65536)
    except OSError:break
   if b'selected:2 CPUs' in output:break
  assert b'selected:2 CPUs' in output,repr(output)
 os.kill(pid,signal.SIGKILL);os.close(fd);os.waitpid(pid,0)
attach(sys.argv[1],False)
attach(sys.argv[2],True)
print('reattached same prompt; answered once')
''';
      final result = await Process.run(
        'python3',
        ['-c', python, command, attach],
        environment: {'PATH': '${temp.path}:${Platform.environment['PATH']}'},
      );
      expect(result.exitCode, 0, reason: result.stderr.toString());
      expect(result.stdout.toString(), contains('answered once'));
      expect(await File('${temp.path}/count').readAsString(), 'run');
      final receipt = await Process.run('bash', [
        '-c',
        local(UpstreamResult.read(id, digest)),
      ]);
      expect(receipt.exitCode, 0, reason: receipt.stderr.toString());
      expect(
        UpstreamResult.parse(jsonDecode(receipt.stdout.toString()), id, digest),
        7,
      );
      final pane = await Process.run('bash', [
        '-c',
        '$client display-message -p -t ${UpstreamTmux.session(id)} "#{pane_dead}"',
      ]);
      expect(pane.stdout.toString().trim(), '1');
      final replay = await Process.run('bash', [
        '-c',
        local(UpstreamTmux.launch('exit 0', id, digest)),
      ]);
      expect(replay.exitCode, isNot(0));
      expect(await File('${temp.path}/count').readAsString(), 'run');
    },
  );

  test(
    'missing or mismatched session only reports unavailable, never creates one',
    () async {
      final attach = local(
        UpstreamTmux.attach(id, digest, 'printf STARTED', 'printf MISSING'),
      );
      expect(attach, isNot(contains('new-session')));
      final missing = await Process.run('bash', ['-c', attach]);
      expect(missing.stdout, 'MISSING');
      await Process.run('bash', [
        '-c',
        local(UpstreamTmux.launch('sleep 60', id, 'c' * 64)),
      ]);
      final mismatch = await Process.run('bash', ['-c', attach]);
      expect(mismatch.stdout, 'MISSING');
    },
  );
}
