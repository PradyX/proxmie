import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/scripts/data/upstream_terminal_execution.dart';
import 'package:proxmie/features/scripts/domain/upstream_script.dart';

import 'fixtures.dart';

void main() {
  final script = UpstreamScript.fromEntry(
    fixtureCatalog().entry('victorialogs')!,
  )!;
  late List<String> sent;
  late UpstreamTerminalExecution execution;

  String marker(String kind) {
    final input = sent.firstWhere((s) => s.contains('PROXMIE_${kind}_'));
    return 'PROXMIE_${kind}_${RegExp('[a-f0-9]{32}').firstMatch(input)!.group(0)}';
  }

  Future<void> prepare() async {
    final ready = execution.prepare();
    execution.acceptOutput('\r\n${marker('READY')}\r\n');
    await ready;
  }

  setUp(() {
    sent = [];
    execution = UpstreamTerminalExecution(
      submit: (text) {
        sent.add(text);
        return true;
      },
      changed: () {},
    );
  });
  tearDown(() => execution.interrupt());

  test(
    'fragmented readiness ignores echo, unrelated and oversized lines',
    () async {
      final ready = execution.prepare();
      expect(sent.single, endsWith('\r'));
      expect(sent.single, isNot(contains(marker('READY'))));
      execution.acceptOutput('${sent.single}\nPROXMIE_READY_unrelated\n');
      execution.acceptOutput('${'x' * 300}${marker('READY')}\n');
      expect(execution.phase, UpstreamTerminalPhase.checking);
      final response = '\r\n${marker('READY')}\r\n';
      for (final unit in response.codeUnits) {
        execution.acceptOutput(String.fromCharCode(unit));
      }
      await ready;
      expect(execution.phase, UpstreamTerminalPhase.ready);
      expect(execution.start(script), true);
      expect(execution.start(script), false);
      expect(sent, hasLength(2));
      expect(sent.last.length, lessThan(4096));
    },
  );

  test(
    'start and exit acknowledgments are transient and strictly bounded',
    () async {
      await prepare();
      execution.start(script);
      execution.acceptOutput('${sent.last}\n');
      expect(execution.phase, UpstreamTerminalPhase.submitted);
      execution.acceptOutput('\n${marker('STARTED')}\n');
      expect(execution.phase, UpstreamTerminalPhase.running);
      for (final value in ['256', '-1', '0;id', '1 extra']) {
        execution.acceptOutput('${marker('EXIT')}:$value\n');
        expect(execution.exitCode, isNull);
      }
      execution.acceptOutput('${marker('EXIT')}:22\r');
      expect(execution.exitCode, isNull);
      execution.acceptOutput('\n');
      expect(execution.phase, UpstreamTerminalPhase.exited);
      expect(execution.exitCode, 22);
      execution.interrupt();
      execution.acceptOutput('${marker('EXIT')}:0\n');
      expect(execution.exitCode, 22);
    },
  );

  testWidgets('missing start acknowledgment becomes unknown without replay', (
    tester,
  ) async {
    await prepare();
    execution.start(script);
    await tester.pump(const Duration(seconds: 16));
    expect(execution.phase, UpstreamTerminalPhase.unconfirmed);
    expect(sent, hasLength(2));
    execution.acceptOutput('\n${marker('STARTED')}\n');
    expect(execution.phase, UpstreamTerminalPhase.running);
    execution.interrupt();
    expect(execution.start(script), false);
    expect(sent, hasLength(2));
  });

  test(
    'missing receipt prerequisites stop before any installer submission',
    () async {
      final ready = execution.prepare(requireReceipt: true);
      final expectation = expectLater(
        ready,
        throwsA(
          isA<StateError>().having(
            (e) => e.message,
            'message',
            contains('root shell with Python 3'),
          ),
        ),
      );
      execution.acceptOutput('\n${marker('UNAVAILABLE')}\n');
      await expectation;
      expect(execution.phase, UpstreamTerminalPhase.interrupted);
      expect(execution.start(script), false);
      expect(sent, hasLength(1));
      expect(sent.single, isNot(contains('curl')));
    },
  );

  test(
    'synchronous send failure cancels preparation without a hanging future',
    () async {
      execution = UpstreamTerminalExecution(
        submit: (_) => throw StateError('fixture socket closed'),
        changed: () {},
      );
      await expectLater(execution.prepare(), throwsStateError);
      expect(execution.phase, UpstreamTerminalPhase.interrupted);
      expect(execution.start(script), false);
    },
  );

  for (final failure in ['download', 'script']) {
    test(
      'actual Bash wrapper preserves $failure failure and skips partial downloads',
      () async {
        await prepare();
        execution.start(script);
        const payload = "printf 'SCRIPT_RAN\\n'; exit 7";
        final fakeDownload = failure == 'download'
            ? "printf '%s' ${_quote(payload)}; return 22"
            : "printf '%s' ${_quote(payload)}";
        final process = await Process.run('bash', [
          '-c',
          'curl() { $fakeDownload; }; export -f curl; ${sent.last.trimRight()}',
        ]);
        expect(process.exitCode, 0); // The wrapper reports the script's status.
        final output = process.stdout as String;
        execution.acceptOutput(output);
        expect(execution.exitCode, failure == 'download' ? 22 : 7);
        expect(output.contains('SCRIPT_RAN'), failure == 'script');
      },
    );
  }

  for (final cancel in [false, true]) {
    testWidgets(
      'persistent launch is paced once; cancellation=$cancel never replays input',
      (tester) async {
        await prepare();
        final id = 'upstream-${'a' * 32}', digest = 'b' * 64;
        expect(
          execution.start(
            script,
            resultId: id,
            resultDigest: digest,
            persistentTerminal: true,
          ),
          true,
        );
        final expected = execution.command(
          script,
          resultId: id,
          resultDigest: digest,
          persistentTerminal: true,
        );
        expect(sent.last.length, lessThanOrEqualTo(256));
        await tester.pump(const Duration(milliseconds: 20));
        if (cancel) execution.interrupt();
        final before = sent.length;
        await tester.pump(const Duration(seconds: 1));
        if (cancel) {
          expect(sent.length, before);
          expect(sent.skip(1).join(), isNot(expected));
          expect(
            execution.start(
              script,
              resultId: id,
              resultDigest: digest,
              persistentTerminal: true,
            ),
            false,
          );
        } else {
          expect(sent.skip(1).join(), expected);
          expect(sent.skip(1).every((chunk) => chunk.length <= 256), true);
          expect(sent.last, endsWith('\r'));
        }
        execution.interrupt();
      },
    );
  }

  test(
    'actual Bash wrapper keeps stdin available for interactive choices',
    () async {
      await prepare();
      execution.start(script);
      const payload =
          'printf "Choose resources: "; read -r choice; '
          'printf "\\nselected:%s\\n" "\$choice"; exit 0';
      final process = await Process.start('bash', [
        '-c',
        'curl() { printf \'%s\' ${_quote(payload)}; }; export -f curl; ${sent.last.trimRight()}',
      ]);
      final output = utf8.decoder.bind(process.stdout).join();
      final errors = utf8.decoder.bind(process.stderr).join();
      process.stdin.writeln('2 CPUs');
      await process.stdin.close();
      expect(await process.exitCode, 0);
      final transcript = await output;
      expect(await errors, isEmpty);
      expect(transcript, contains('Choose resources:'));
      expect(transcript, contains('selected:2 CPUs'));
      execution.acceptOutput(transcript);
      expect(execution.phase, UpstreamTerminalPhase.exited);
      expect(execution.exitCode, 0);
    },
  );
}

String _quote(String value) => "'${value.replaceAll("'", "'\\''")}'";
