import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/scripts/application/upstream_runs.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/data/upstream_result.dart';
import 'package:proxmie/features/scripts/data/upstream_terminal_execution.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';
import 'package:proxmie/features/scripts/domain/upstream_script.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';

// Opt-in native console/restart acceptance with harmless, shell-local fixtures.
// No upstream download, installation, guest action or configuration write.
// Only the private bounded command receipts are written on the target. The isolated secure journal never changes real script attempts.
const _key = 'proxmie.scripts.upstream-native-check.v2';
const _prefix = 'PROXMIE_UPSTREAM_NATIVE';

class _IsolatedStore implements CompanionPrefStore {
  final _real = SecureCompanionPrefStore();
  String _mapped(String key) => key == UpstreamRunsController.key ? _key : key;
  @override
  Future<String?> load(String key) => _real.load(_mapped(key));
  @override
  Future<void> save(String key, String value) =>
      _real.save(_mapped(key), value);
}

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final label = ValueNotifier('Read-only upstream console check');
  runApp(
    MaterialApp(
      home: Scaffold(
        body: Center(
          child: ValueListenableBuilder(
            valueListenable: label,
            builder: (_, value, _) => Text(value),
          ),
        ),
      ),
    ),
  );
  final container = ProviderContainer(
    overrides: [companionPrefProvider.overrideWithValue(_IsolatedStore())],
  );
  final lease = Object();
  ProviderSubscription<ConsoleState>? subscription;
  StreamSubscription<String>? output;
  ConsoleController? console;
  UpstreamTerminalExecution? execution;
  var stage = 'restore';
  var selectedLine = false;
  var inputEcho = false;
  var shellEcho = false;
  bool? icrnl;
  var promptObserved = false;
  try {
    final cache = await getTemporaryDirectory();
    final selector = File('${cache.path}/proxmie-upstream-check-mode');
    final mode = await selector.exists()
        ? (await selector.readAsString()).trim()
        : 'restore';
    if (await selector.exists()) await selector.delete();
    if (!{
      'success',
      'failure',
      'interrupt',
      'restore',
      'reconcile',
      'cleanup',
    }.contains(mode)) {
      throw const FormatException();
    }
    debugPrint('$_prefix MODE $mode');
    await container.read(liveConnectionProvider.notifier).restore();
    final live = container.read(liveConnectionProvider);
    final verification = live.verification;
    if (!live.connected || verification == null) {
      throw const FormatException();
    }
    container.read(companionProvider);
    final journal = container.read(upstreamRunsProvider.notifier);
    await journal.load();
    final records = container.read(upstreamRunsProvider).records;
    if (!container.read(upstreamRunsProvider).ready) {
      throw const FormatException();
    }
    if (mode == 'cleanup') {
      for (final run in records.where((r) => r.resultVersion == 1)) {
        final auth = await container
            .read(liveConnectionProvider.notifier)
            .authenticationForRequest(verification);
        final shell = await container.read(installationShellOpenerProvider)(
          verification,
          auth,
          run.target.node,
        );
        try {
          await shell.run(UpstreamResult.read(run.id, run.resultDigest));
          await shell.run(
            "python3 -c ${_quote("import os,shutil,stat; p='/var/lib/proxmie-upstream/${run.id}'; s=os.lstat(p); assert stat.S_ISDIR(s.st_mode) and s.st_uid==0; shutil.rmtree(p); print('removed')")}",
          );
        } finally {
          await shell.close();
        }
      }
      await PlatformSecureStorage.connectionRecords.delete(key: _key);
      if (await PlatformSecureStorage.connectionRecords.read(key: _key) !=
          null) {
        throw const FormatException();
      }
      debugPrint('$_prefix PASS isolated check journal removed');
      label.value = 'Isolated check data removed';
      return;
    }
    if (mode == 'reconcile') {
      if (records.length != 1) throw const FormatException();
      await journal.reconcile(records.single);
      final saved = container.read(upstreamRunsProvider).records.single;
      debugPrint(
        '$_prefix PASS target receipt evidence=${saved.evidence.name} exit=${saved.exitCode} reviewed=${saved.reviewed}; submissions=0',
      );
      return;
    }
    if (mode == 'restore') {
      if (records.length != 1 ||
          records.single.reviewed ||
          records.single.target.connectionId != live.saved!.id ||
          records.single.fingerprint != verification.certificate.fingerprint) {
        throw const FormatException();
      }
      final run = records.single;
      debugPrint(
        '$_prefix PASS restored=${run.evidence.name} exit=${run.exitCode} reviewed=false consoles=0 submissions=0',
      );
      label.value = 'Saved ${run.evidence.name}; no replay';
      return;
    }
    if (records.isNotEmpty) throw const FormatException();
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    await _until(() => container.read(liveInventoryProvider).fresh);
    final snapshot = container.read(liveInventoryProvider).snapshot!;
    debugPrint(
      '$_prefix INVENTORY guests=${snapshot.guests.length} disposableAbsent=${snapshot.guests.every((guest) => guest.id != 116)}',
    );
    if (snapshot.guests.any((guest) => guest.id == 116)) {
      throw const FormatException();
    }
    final nodes = snapshot.nodes
        .where((node) => node.status == NodeStatus.online)
        .toList();
    if (nodes.length != 1) throw const FormatException();
    final target = ConsoleTarget.node(live.saved!.id, nodes.single.name);
    stage = 'open-console';
    subscription = container.listen(consoleSessionProvider(target), (_, _) {});
    await Future<void>.delayed(const Duration(milliseconds: 50));
    final activeConsole = container.read(
      consoleSessionProvider(target).notifier,
    );
    console = activeConsole;
    final setup = Completer<void>();
    final chosen = Completer<void>();
    final inputReady = Completer<void>();
    final setupNonce = DateTime.now().microsecondsSinceEpoch.toRadixString(16);
    var buffer = '';
    output = const Utf8Decoder(allowMalformed: true)
        .bind(activeConsole.incoming)
        .listen((text) {
          execution?.acceptOutput(text);
          for (final unit in text.codeUnits) {
            if (unit == 10) {
              if (buffer == 'PROXMIE_FIXTURE_ICRNL_on') icrnl = true;
              if (buffer == 'PROXMIE_FIXTURE_ICRNL_off') icrnl = false;
              if (buffer == 'PROXMIE_FIXTURE_INPUT_READY' &&
                  !inputReady.isCompleted) {
                promptObserved = true;
                inputReady.complete();
              }
              selectedLine =
                  selectedLine ||
                  buffer.startsWith('PROXMIE_FIXTURE_SELECTED_');
              inputEcho = inputEcho || buffer == 'yes';
              shellEcho = shellEcho || buffer.endsWith('# yes');
              if (buffer == 'PROXMIE_FIXTURE_READY_$setupNonce' &&
                  !setup.isCompleted) {
                setup.complete();
              }
              if (buffer == 'PROXMIE_FIXTURE_SELECTED_yes' &&
                  !chosen.isCompleted) {
                chosen.complete();
              }
              buffer = '';
            } else if (unit != 13) {
              buffer = buffer.length < 4096
                  ? '$buffer${String.fromCharCode(unit)}'
                  : '';
            }
          }
        });
    await activeConsole.open();
    if (container.read(consoleSessionProvider(target)).phase !=
        ConsolePhase.connected) {
      throw const FormatException();
    }
    activeConsole.resize(100, 24);
    if (!activeConsole.submitText('bash --noprofile --norc\r')) {
      throw const FormatException();
    }
    stage = 'fixture-setup';
    // Replace only the download command with a uniquely named fixture helper.
    // Missing function forwarding fails closed rather than contacting upstream.
    // The production wrapper, nonce framing and stdin handling are unchanged.
    final payload = mode == 'interrupt'
        ? 'printf "Waiting for fixture input: "; read -r fixture_choice; exit 0'
        : 'printf "\\nPROXMIE_FIXTURE_INPUT_READY\\n"; read -r fixture_choice; '
              'printf "\\nPROXMIE_FIXTURE_SELECTED_%s\\n" "\$fixture_choice"; '
              'exit ${mode == 'failure' ? 7 : 0}';
    final definition =
        "case \"\$(stty -a)\" in *-icrnl*) printf '\\nPROXMIE_FIXTURE_ICRNL_off\\n';; "
        "*) printf '\\nPROXMIE_FIXTURE_ICRNL_on\\n';; esac; "
        "__proxmie_fixture_download() { printf '%s' ${_quote(payload)}; }; export -f __proxmie_fixture_download; "
        "printf '\\nPROXMIE_FIXTURE_READY_%s\\n' '$setupNonce'\r";
    if (!activeConsole.submitText(definition)) throw const FormatException();
    await setup.future.timeout(const Duration(seconds: 15));
    UpstreamRun? attempt;
    final saves = <Future<void>>[];
    execution = UpstreamTerminalExecution(
      submit: (text) => activeConsole.submitText(
        text.replaceAll('curl -fsSL --', '__proxmie_fixture_download -fsSL --'),
      ),
      changed: () {
        final evidence = switch (execution?.phase) {
          UpstreamTerminalPhase.submitted =>
            UpstreamRunEvidence.submissionAttempted,
          UpstreamTerminalPhase.running => UpstreamRunEvidence.started,
          UpstreamTerminalPhase.exited => UpstreamRunEvidence.exited,
          _ => null,
        };
        if (attempt != null && evidence != null) {
          saves.add(
            journal.observe(
              attempt.id,
              verification,
              evidence,
              exitCode: execution?.exitCode,
            ),
          );
        }
      },
    );
    stage = 'shell-readiness';
    await execution.prepare(requireReceipt: true);
    final script = UpstreamScript.fromEntry(
      CommunityScript(
        id: 'native-fixture',
        slug: 'native-fixture',
        name: 'Read-only fixture',
        description: '',
        target: ScriptTarget.createLxc,
        status: UpstreamScriptStatus.listed,
        categories: const [],
        platforms: const ['pve'],
        executesOn: const [],
        architectures: const [],
        source: Uri.parse(
          'https://github.com/community-scripts/ProxmoxVE/blob/main/ct/ntfy.sh',
        ),
      ),
    )!;
    stage = 'reserve';
    attempt = await journal.reserve(target, script, verification);
    await journal.verifySubmission(attempt, verification);
    stage = 'start';
    if (!execution.start(
      script,
      resultId: attempt.id,
      resultDigest: attempt.resultDigest,
    )) {
      throw const FormatException();
    }
    await _until(() => execution!.phase == UpstreamTerminalPhase.running);
    if (mode == 'interrupt') {
      activeConsole.close();
      execution.interrupt();
    } else {
      stage = 'await-fixture-prompt';
      // Wait for the actual script prompt, not just the wrapper's start marker.
      await inputReady.future.timeout(const Duration(seconds: 15));
      stage = 'interactive-input';
      if (!activeConsole.submitText('yes\r')) throw const FormatException();
      await chosen.future.timeout(const Duration(seconds: 15));
      await _until(() => execution!.phase == UpstreamTerminalPhase.exited);
      if (execution.exitCode != (mode == 'failure' ? 7 : 0)) {
        throw const FormatException();
      }
    }
    stage = 'save-result';
    await Future.wait(saves);
    final saved = container.read(upstreamRunsProvider).records.single;
    if (saved.reviewed ||
        saved.evidence !=
            (mode == 'interrupt'
                ? UpstreamRunEvidence.started
                : UpstreamRunEvidence.exited)) {
      throw const FormatException();
    }
    debugPrint(
      '$_prefix PASS pinned console readiness, interactive stdin, saved=${saved.evidence.name} exit=${saved.exitCode}; no installer or guest action',
    );
    label.value =
        'Console fixture ${saved.evidence.name}; exit ${saved.exitCode}';
  } catch (error) {
    debugPrint(
      '$_prefix FAIL stage=$stage ${error is ConnectionFailure ? error.problem.name : 'contract'} phase=${execution?.phase.name} exit=${execution?.exitCode} selected=$selectedLine prompt=$promptObserved inputEcho=$inputEcho shellEcho=$shellEcho icrnl=$icrnl',
    );
    label.value = 'Native check failed; no replay';
  } finally {
    execution?.interrupt();
    console?.close();
    await output?.cancel();
    subscription?.close();
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, false);
    container.dispose();
  }
}

Future<void> _until(bool Function() ready) async {
  for (var n = 0; n < 90 && !ready(); n++) {
    await Future<void>.delayed(const Duration(milliseconds: 200));
  }
  if (!ready()) throw const FormatException();
}

String _quote(String value) => "'${value.replaceAll("'", "'\\''")}'";
