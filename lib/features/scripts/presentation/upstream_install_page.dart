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
      if (!mounted ||
          !identical(
            ref.read(liveConnectionProvider).verification,
            verification,
          )) {
        return;
      }
      final current = ref
          .read(scriptCatalogProvider)
          .catalog
          ?.entry(widget.slug);
      if (current == null ||
          UpstreamScript.fromEntry(current)?.command != script.command) {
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
      _console = ref.read(consoleSessionProvider(target).notifier);
      if (_bound != target ||
          _terminal == null ||
          ref.read(consoleSessionProvider(target)).phase !=
              ConsolePhase.connected) {
        _bound = target;
        final terminal = Terminal(maxLines: 1000);
        terminal.onOutput = (text) =>
            _console?.sendText(_modifiers.apply(text));
        terminal.onResize = (columns, rows, _, _) =>
            _console?.resize(columns, rows);
        unawaited(_output?.cancel());
        _output = const Utf8Decoder(
          allowMalformed: true,
        ).bind(_console!.incoming).listen((text) => terminal.write(text));
        setState(() => _terminal = terminal);
        await _console!.open();
      }
      if (!mounted ||
          ref.read(consoleSessionProvider(target)).phase !=
              ConsolePhase.connected ||
          !identical(
            ref.read(liveConnectionProvider).verification,
            verification,
          )) {
        return;
      }
      if (install) {
        final journal = ref.read(upstreamRunsProvider.notifier);
        final run = await journal.reserve(target, script, verification);
        await journal.verifySubmission(run, verification);
        if (!mounted ||
            !identical(
              ref.read(liveConnectionProvider).verification,
              verification,
            ) ||
            _bound != target) {
          return;
        }
        _issued = true;
        if (!_console!.submitText('${script.command}\n')) {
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
    final target = owner == null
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
    final console = target == null
        ? null
        : ref.watch(consoleSessionProvider(target));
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
                'Open the LXC terminal and sign in to the guest if prompted, then press Install.',
              ),
            ),
          for (final run in pending) ...[
            const SizedBox(height: 16),
            MessagePanel(
              title: 'Script attempt needs review',
              message:
                  '${run.slug} · ${_targetLabel(run.target)}. Check the target and Proxmox tasks before running another script. Reopening a terminal does not resume or resend the installer.',
            ),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: [
                if (target != null && console?.canOpen == true && !_busy)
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
                    child: const Text('Open terminal to check'),
                  ),
                OutlinedButton(
                  onPressed: _busy ? null : () => _acknowledge(run),
                  child: const Text('I checked the result'),
                ),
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
            const Text(
              'Answer the upstream prompts here. Closing or leaving the terminal may interrupt the script; Proxmie never retries it automatically.',
            ),
          ],
        ],
      ],
    );
  }
}
