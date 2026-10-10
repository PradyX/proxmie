import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:xterm2/xterm.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../../companion/domain/companion_models.dart';
import '../../connections/application/live_connection_controller.dart';
import '../../connections/domain/live_connection.dart';
import '../../console/application/console_controller.dart';
import '../../console/domain/console_session.dart';
import '../../console/presentation/console_controls.dart';
import '../../inventory/application/live_inventory_controller.dart';
import '../../inventory/domain/live_inventory.dart';
import '../application/catalog_controller.dart';
import '../application/upstream_runs.dart';
import '../data/upstream_terminal_execution.dart';
import '../domain/upstream_script.dart';
import '../domain/installation.dart';
import 'script_install_page.dart';

class ScriptInstallFlow extends ConsumerWidget {
  const ScriptInstallFlow({super.key, required this.slug});
  final String slug;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final entry = ref.watch(scriptCatalogProvider).catalog?.entry(slug);
    return entry != null && InstallationAdapters.forEntry(entry) != null
        ? ScriptInstallPage(slug: slug)
        : UpstreamInstallPage(slug: slug);
  }
}

class UpstreamInstallPage extends ConsumerStatefulWidget {
  const UpstreamInstallPage({super.key, required this.slug});
  final String slug;
  @override
  ConsumerState<UpstreamInstallPage> createState() =>
      _UpstreamInstallPageState();
}

class _UpstreamInstallPageState extends ConsumerState<UpstreamInstallPage>
    with WidgetsBindingObserver {
  String? _node, _failure;
  int? _guest;
  bool _insideGuest = false, _busy = false, _issued = false;
  bool _disposing = false;
  int _generation = 0;
  String? _runId;
  UpstreamTerminalExecution? _execution;
  Terminal? _terminal;
  ConsoleController? _console;
  ConsoleTarget? _bound;
  StreamSubscription<String>? _output;
  final _focus = FocusNode(debugLabel: 'upstream-script-terminal');
  final _modifiers = ConsoleModifiers();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    _disposing = true;
    _generation++;
    _execution?.interrupt();
    WidgetsBinding.instance.removeObserver(this);
    final console = _console;
    Future.microtask(() => console?.close());
    unawaited(_output?.cancel());
    _terminal?.onOutput = null;
    _terminal?.onResize = null;
    _focus.dispose();
    _modifiers.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed && mounted) _close();
  }

  void _close() {
    _generation++;
    _execution?.interrupt();
    _console?.close();
    _terminal?.onOutput = null;
    _terminal?.onResize = null;
    unawaited(_output?.cancel());
    _output = null;
    if (mounted) {
      setState(() {
        _terminal = null;
        _issued = false;
      });
    }
  }

  String _targetLabel(ConsoleTarget target) => target.isNode
      ? 'Node ${target.node}'
      : 'LXC ${target.id} on ${target.node}';
  Future<void> _copy(UpstreamScript script) async {
    await Clipboard.setData(ClipboardData(text: script.command));
    if (mounted) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('Script command copied')));
    }
  }

  Future<bool> _confirm(String title, String message, String action) async =>
      await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: Text(title),
          content: SingleChildScrollView(child: Text(message)),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('Cancel'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, true),
              child: Text(action),
            ),
          ],
        ),
      ) ??
      false;

  Future<void> _open(
    UpstreamScript script,
    ConsoleTarget target, {
    required bool install,
  }) async {
    if (_busy || (install && _issued)) return;
    final verification = ref.read(liveConnectionProvider).verification;
    if (verification == null) return;
    final generation = ++_generation;
    bool current() =>
        mounted &&
        generation == _generation &&
        identical(ref.read(liveConnectionProvider).verification, verification);
    setState(() {
      _busy = true;
      _failure = null;
    });
    try {
      if (install &&
          !await _confirm(
            'Install ${script.entry.name}',
            '${_targetLabel(target)}\n\n${script.effects}\n\nThe script and its dependencies are downloaded from upstream when you run it.\n\n${script.command}',
            'Install',
          )) {
        return;
      }
      if (!current()) return;
      final latestEntry = ref
          .read(scriptCatalogProvider)
          .catalog
          ?.entry(widget.slug);
      if (latestEntry == null ||
          UpstreamScript.fromEntry(latestEntry)?.command != script.command) {
        throw StateError(
          'The script changed. Open its details and review it again.',
        );
      }
      if (install &&
          !target.isNode &&
          (_bound != target ||
              _terminal == null ||
              ref.read(consoleSessionProvider(target)).phase !=
                  ConsolePhase.connected)) {
        throw StateError(
          'Open the LXC terminal and sign in again before pressing Install.',
        );
      }
      final controller = ref.read(consoleSessionProvider(target).notifier);
      _console = controller;
      if (_bound != target ||
          _terminal == null ||
          ref.read(consoleSessionProvider(target)).phase !=
              ConsolePhase.connected) {
        _bound = target;
        _runId = null;
        _execution?.interrupt();
        _execution = null;
        final terminal = Terminal(maxLines: 1000);
        terminal.onOutput = (text) =>
            controller.sendText(_modifiers.apply(text));
        terminal.onResize = (columns, rows, _, _) =>
            controller.resize(columns, rows);
        unawaited(_output?.cancel());
        _output = const Utf8Decoder(allowMalformed: true)
            .bind(controller.incoming)
            .listen((text) {
              if (!identical(_terminal, terminal) || _bound != target) return;
              terminal.write(text);
              _execution?.acceptOutput(text);
            });
        setState(() => _terminal = terminal);
        await controller.open();
      }
      if (!current() ||
          ref.read(consoleSessionProvider(target)).phase !=
              ConsolePhase.connected) {
        return;
      }
      controller.resize(_terminal!.viewWidth, _terminal!.viewHeight);
      if (install) {
        _execution?.interrupt();
        final journal = ref.read(upstreamRunsProvider.notifier);
        UpstreamRun? attempt;
        late final UpstreamTerminalExecution execution;
        execution = UpstreamTerminalExecution(
          submit: controller.submitText,
          changed: () {
            final evidence = switch (execution.phase) {
              UpstreamTerminalPhase.submitted =>
                UpstreamRunEvidence.submissionAttempted,
              UpstreamTerminalPhase.running => UpstreamRunEvidence.started,
              UpstreamTerminalPhase.exited => UpstreamRunEvidence.exited,
              _ => null,
            };
            if (attempt != null && evidence != null) {
              unawaited(
                journal
                    .observe(
                      attempt.id,
                      verification,
                      evidence,
                      exitCode: execution.exitCode,
                    )
                    .catchError((Object _) {
                      if (mounted && !_disposing) {
                        setState(
                          () => _failure =
                              'The latest script status could not be saved. Keep this terminal open and check the result; the earlier attempt remains recorded.',
                        );
                      }
                    }),
              );
            }
            if (mounted && !_disposing) setState(() {});
          },
        );
        _execution = execution;
        await execution.prepare(requireReceipt: true);
        if (!current() || _bound != target) return;
        final run = await journal.reserve(target, script, verification);
        attempt = run;
        if (!current()) return;
        setState(() => _runId = run.id);
        await journal.verifySubmission(run, verification);
        if (!current() ||
            ref.read(consoleSessionProvider(target)).phase !=
                ConsolePhase.connected ||
            _bound != target) {
          return;
        }
        _issued = true;
        if (!execution.start(
          script,
          resultId: run.id,
          resultDigest: run.resultDigest,
        )) {
          throw StateError(
            'The terminal closed before submission. Check the target before trying again.',
          );
        }
      } else {
        _issued = false;
      }
      if (mounted) _focus.requestFocus();
    } catch (error) {
      if (mounted) {
        setState(
          () => _failure = error is StateError
              ? error.message
              : error is ConnectionFailure
              ? error.message
              : 'The script could not be started. Check the connection and any earlier attempt; nothing is resent.',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  (String, String, bool) _attemptStatus(UpstreamRun run) {
    final description = '${run.slug} · ${_targetLabel(run.target)}.';
    final phase = run.id == _runId ? _execution?.phase : null;
    if (phase == null && run.evidence == UpstreamRunEvidence.exited) {
      return (
        run.exitCode == 0
            ? 'Script finished — check the result'
            : 'Installer reported an error',
        '$description The original shell reported exit code ${run.exitCode}. This result was saved, but it does not verify the installed app. The original terminal output is unavailable; inspect the target and any partially created resources before marking this attempt reviewed.',
        true,
      );
    }
    return switch (phase) {
      UpstreamTerminalPhase.ready when _busy => (
        'Preparing installer',
        '$description Checking the target before sending the installer command.',
        false,
      ),
      UpstreamTerminalPhase.submitted => (
        'Starting installer',
        '$description Waiting for the shell to confirm that the installer started.',
        false,
      ),
      UpstreamTerminalPhase.running => (
        'Installer is running',
        '$description Answer the setup prompts in the terminal below. Keep this page open until the script finishes.',
        false,
      ),
      UpstreamTerminalPhase.exited =>
        _execution!.exitCode == 0
            ? (
                'Script finished — check the result',
                '$description The script exited without an error. Check its final output and the created or changed resources before marking this attempt reviewed.',
                true,
              )
            : (
                'Installer reported an error',
                '$description The script exited with code ${_execution!.exitCode}. Check the terminal output and any partially created resources before trying again.',
                true,
              ),
      UpstreamTerminalPhase.unconfirmed => (
        'Installer start not confirmed',
        '$description The command was sent, but the shell has not confirmed that it started. Check this terminal and the target before running another script.',
        true,
      ),
      UpstreamTerminalPhase.interrupted when _terminal != null && _issued => (
        'Installer connection lost',
        '$description The original terminal disconnected. Its last output is still shown below, but Proxmie cannot confirm the final result. Check the target and node’s tasks before starting another script.',
        true,
      ),
      _ => (
        'Previous install outcome unknown',
        '$description ${run.evidence == UpstreamRunEvidence.started ? 'The original shell confirmed that the script started, but its final result was not observed. ' : ''}${run.resultVersion == 1 ? 'Choose Check saved result to read the command receipt from the target. ' : ''}Proxmie cannot confirm whether this attempt finished. The original terminal session and its output are no longer available. Check VMs & LXCs and the node’s tasks before running it again. Opening a new terminal shows a fresh shell; it cannot restore the old output or resume the installer.',
        true,
      ),
    };
  }

  Future<void> _checkResult(UpstreamRun run) async {
    setState(() {
      _busy = true;
      _failure = null;
    });
    try {
      await ref.read(upstreamRunsProvider.notifier).reconcile(run);
      if (mounted &&
          ref
              .read(upstreamRunsProvider)
              .records
              .any(
                (r) =>
                    r.id == run.id && r.evidence == UpstreamRunEvidence.exited,
              )) {
        setState(() => _runId = null);
      }
    } catch (error) {
      if (mounted) {
        setState(
          () => _failure = error is ConnectionFailure
              ? error.message
              : 'The saved result could not be read. Inspect the target; nothing was resent.',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _acknowledge(UpstreamRun run) async {
    if (!await _confirm(
      'Review script attempt',
      '${run.slug} · ${_targetLabel(run.target)}\n\nConfirm that you checked the target and any Proxmox tasks. This marks the attempt reviewed; it does not declare installation successful, stop a job or remove resources.',
      'Mark reviewed',
    )) {
      return;
    }
    if (!mounted) return;
    _close();
    try {
      await ref.read(upstreamRunsProvider.notifier).acknowledge(run.id);
    } catch (_) {
      if (mounted) {
        setState(
          () => _failure =
              'The review could not be saved. The attempt remains recorded.',
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final catalog = ref.watch(scriptCatalogProvider);
    final entry = catalog.catalog?.entry(widget.slug);
    final script = entry == null ? null : UpstreamScript.fromEntry(entry);
    final live = ref.watch(liveConnectionProvider);
    final inventory = ref.watch(liveInventoryProvider);
    final runs = ref.watch(upstreamRunsProvider);
    final data =
        inventory.fresh && inventory.snapshot?.connectionId == live.saved?.id
        ? inventory.snapshot
        : null;
    final nodes =
        data?.nodes
            .where((n) => n.status == NodeStatus.online)
            .map((n) => n.name)
            .toList() ??
        <String>[];
    final node = nodes.contains(_node)
        ? _node
        : nodes.length == 1
        ? nodes.single
        : null;
    final guests =
        data?.guests
            .where(
              (g) =>
                  g.kind == GuestKind.container &&
                  g.status == GuestStatus.running &&
                  !g.template,
            )
            .toList() ??
        <LiveGuest>[];
    final matches = guests.where((g) => g.id == _guest).toList();
    final guest = matches.length == 1 ? matches.single : null;
    final owner = live.saved?.id;
    final selectedTarget = owner == null
        ? null
        : _insideGuest
        ? guest == null
              ? null
              : ConsoleTarget(
                  owner,
                  guest.node,
                  guest.kind,
                  guest.id,
                  ConsoleMode.terminal,
                )
        : node == null
        ? null
        : ConsoleTarget.node(owner, node);
    // Once open, the terminal keeps its exact target and output even if the
    // inventory becomes stale. Connection ownership still gates all input.
    final target = _terminal != null && _bound?.connectionId == owner
        ? _bound
        : selectedTarget;
    final console = target == null
        ? null
        : ref.watch(consoleSessionProvider(target));
    if (_bound != null) {
      ref.listen(consoleSessionProvider(_bound!), (_, state) {
        if (!state.active) _execution?.interrupt();
      });
    }
    final pending = owner == null
        ? <UpstreamRun>[]
        : runs.records
              .where(
                (r) =>
                    !r.reviewed &&
                    r.target.connectionId == owner &&
                    (target == null || r.target.node == target.node),
              )
              .toList();
    final active = console?.active == true || _busy;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/scripts/${widget.slug}'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('App details'),
          ),
        ),
        const SizedBox(height: 16),
        Text(
          'Install ${entry?.name ?? widget.slug}',
          style: Theme.of(context).textTheme.headlineMedium,
        ),
        const SizedBox(height: 12),
        if (script == null)
          const MessagePanel(
            title: 'Script source unavailable',
            message:
                'Open the upstream page for this entry to find its installation instructions.',
          )
        else ...[
          Text(script.effects),
          const SizedBox(height: 8),
          const Text(
            'This app uses an interactive installer. Select the target here, then choose its settings in the terminal prompts after pressing Install.',
          ),
          const SizedBox(height: 16),
          if (!live.connected)
            MessagePanel(
              title: 'Choose a server',
              message:
                  'Connect to the server where you want to run this script.',
            ),
          if (!live.connected)
            OutlinedButton(
              onPressed: () => context.go('/connections'),
              child: const Text('Choose connection'),
            ),
          if (script.allowsGuest)
            DropdownButtonFormField<bool>(
              initialValue: _insideGuest,
              isExpanded: true,
              decoration: const InputDecoration(labelText: 'Run on'),
              items: const [
                DropdownMenuItem(value: false, child: Text('Proxmox node')),
                DropdownMenuItem(value: true, child: Text('Existing LXC')),
              ],
              onChanged: active
                  ? null
                  : (value) {
                      _close();
                      setState(() {
                        _insideGuest = value ?? false;
                        _guest = null;
                      });
                    },
            ),
          const SizedBox(height: 12),
          if (!_insideGuest)
            DropdownButtonFormField<String>(
              key: ValueKey('upstream-node:$node:${nodes.join(',')}'),
              initialValue: node,
              isExpanded: true,
              decoration: const InputDecoration(labelText: 'Node'),
              items: [
                for (final value in nodes)
                  DropdownMenuItem(value: value, child: Text(value)),
              ],
              onChanged: active
                  ? null
                  : (value) {
                      _close();
                      setState(() => _node = value);
                    },
            ),
          if (_insideGuest)
            DropdownButtonFormField<int>(
              key: ValueKey(
                'upstream-guest:$_guest:${guests.map((g) => g.id).join(',')}',
              ),
              initialValue: guest?.id,
              isExpanded: true,
              decoration: const InputDecoration(labelText: 'Running LXC'),
              items: [
                for (final value in guests)
                  DropdownMenuItem(
                    value: value.id,
                    child: Text(
                      '${value.id} · ${value.name} (${value.node})',
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
              ],
              onChanged: active
                  ? null
                  : (value) {
                      _close();
                      setState(() => _guest = value);
                    },
            ),
          if (console?.blockedReason != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(console!.blockedReason!),
            ),
          if (console?.failure != null || console?.message != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(console?.failure?.message ?? console!.message!),
            ),
          if (runs.failure != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(runs.failure!.message),
            ),
          if (_failure != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(_failure!),
            ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 8,
            children: [
              if (_insideGuest && target != null && console?.canOpen == true)
                OutlinedButton(
                  onPressed: _busy
                      ? null
                      : () => _open(script, target, install: false),
                  child: const Text('Open LXC terminal'),
                ),
              FilledButton.icon(
                onPressed:
                    target != null &&
                        (console?.phase == ConsolePhase.connected ||
                            (!_insideGuest && console?.canOpen == true)) &&
                        runs.ready &&
                        !runs.busy &&
                        pending.isEmpty &&
                        !_busy &&
                        !_issued
                    ? () => _open(script, target, install: true)
                    : null,
                icon: const Icon(Icons.download_outlined),
                label: Text(_busy ? 'Starting…' : 'Install'),
              ),
              OutlinedButton.icon(
                onPressed: () => _copy(script),
                icon: const Icon(Icons.copy),
                label: const Text('Copy script'),
              ),
              if (active)
                OutlinedButton(
                  onPressed: _close,
                  child: const Text('Close terminal'),
                ),
            ],
          ),
          if (_insideGuest)
            const Padding(
              padding: EdgeInsets.only(top: 12),
              child: Text(
                'Open the LXC terminal and sign in as root if prompted, then press Install. Root and Python 3 are required to save the command result.',
              ),
            ),
          for (final run in pending) ...[
            const SizedBox(height: 16),
            MessagePanel(
              title: _attemptStatus(run).$1,
              message: _attemptStatus(run).$2,
            ),
            if (_attemptStatus(run).$3) const SizedBox(height: 12),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: [
                if (_attemptStatus(run).$3 &&
                    ref.watch(consoleSessionProvider(run.target)).canOpen &&
                    !_busy)
                  OutlinedButton(
                    onPressed: () {
                      _close();
                      setState(() {
                        _insideGuest = !run.target.isNode;
                        _node = run.target.node;
                        _guest = run.target.isNode ? null : run.target.id;
                      });
                      _open(script, run.target, install: false);
                    },
                    child: const Text('Open new terminal'),
                  ),
                if (_attemptStatus(run).$3) ...[
                  if (run.resultVersion == 1 &&
                      run.evidence != UpstreamRunEvidence.exited)
                    OutlinedButton(
                      onPressed: _busy || !live.connected
                          ? null
                          : () => _checkResult(run),
                      child: const Text('Check saved result'),
                    ),
                  OutlinedButton(
                    onPressed: () => context.go('/guests'),
                    child: const Text('View VMs & LXCs'),
                  ),
                  OutlinedButton(
                    onPressed: _busy ? null : () => _acknowledge(run),
                    child: const Text('I checked the result'),
                  ),
                ],
              ],
            ),
          ],
          if (_terminal != null && target == _bound) ...[
            const SizedBox(height: 20),
            SizedBox(
              height: 360,
              child: TerminalView(_terminal!, focusNode: _focus),
            ),
            TerminalKeyBar(
              target: target!,
              enabled: console?.phase == ConsolePhase.connected,
              modifiers: _modifiers,
              onToggleKeyboard: () {
                if (_focus.hasFocus) {
                  _focus.unfocus();
                } else {
                  _focus.requestFocus();
                }
              },
            ),
            const SizedBox(height: 12),
            Text(
              _busy
                  ? 'Checking that the shell is ready before starting the installer…'
                  : _issued
                  ? 'Answer the setup prompts here. Closing or leaving the terminal may interrupt the script; Proxmie never retries it automatically.'
                  : pending.isNotEmpty
                  ? 'This is a fresh shell session. Previous installer output is unavailable here. Opening this terminal does not run or resume a script.'
                  : 'Sign in to the shell if prompted, then press Install to start the setup prompts.',
            ),
          ],
        ],
      ],
    );
  }
}
