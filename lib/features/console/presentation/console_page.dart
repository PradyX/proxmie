import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:xterm2/xterm.dart';
import '../application/console_controller.dart';
import '../domain/console_session.dart';
import 'rfb_surface.dart';

/// Console workflows stay inside Proxmie: no external viewer, no browser
/// handoff, no downloaded connection file. Typing here controls the guest, so
/// the screen says so and never presents itself as read-only monitoring.
class ConsolePage extends ConsumerStatefulWidget {
  const ConsolePage({
    super.key,
    required this.guestRouteId,
    required this.mode,
  });
  final String guestRouteId;
  final ConsoleMode mode;
  @override
  ConsumerState<ConsolePage> createState() => _ConsolePageState();
}

class _ConsolePageState extends ConsumerState<ConsolePage>
    with WidgetsBindingObserver {
  Terminal? _terminal;
  ConsoleTarget? _target;
  StreamSubscription<String>? _output;
  bool _pasteOpen = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    unawaited(_output?.cancel());
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Backgrounding always ends the session; input is never carried over.
    if (state != AppLifecycleState.resumed) _close();
  }

  ConsoleTarget _targetFor(LiveGuest guest) => ConsoleTarget(
    guest.connectionId,
    guest.node,
    guest.kind,
    guest.id,
    widget.mode,
  );

  void _bind(ConsoleTarget target) {
    if (_target == target) return;
    _close();
    _target = target;
    // A VM display is pixels, not text, so only a terminal subscribes to the
    // UTF-8 stream. A chunked decoder keeps a split multi-byte character
    // whole.
    if (target.mode == ConsoleMode.terminal) {
      _output = const Utf8Decoder(allowMalformed: true)
          .bind(ref.read(consoleSessionProvider(target).notifier).incoming)
          .listen((text) => _terminal?.write(text));
    }
  }

  void _close() {
    final target = _target;
    if (target == null) return;
    final terminal = _terminal;
    _terminal = null;
    terminal?.onOutput = null;
    terminal?.onResize = null;
    ref.read(consoleSessionProvider(target).notifier).close();
    setState(() {});
  }

  void _open(ConsoleTarget target) {
    _bind(target);
    if (target.mode == ConsoleMode.graphical) {
      // The RFB surface paints the framebuffer the controller exposes; there
      // is no terminal to create for a display session.
      ref.read(consoleSessionProvider(target).notifier).open();
      return;
    }
    final terminal = Terminal();
    terminal.onOutput = (data) =>
        ref.read(consoleSessionProvider(target).notifier).sendText(data);
    terminal.onResize = (columns, rows, _, _) =>
        ref.read(consoleSessionProvider(target).notifier).resize(columns, rows);
    setState(() => _terminal = terminal);
    ref.read(consoleSessionProvider(target).notifier).open();
  }

  void _send(ConsoleTarget target, String text) {
    ref.read(consoleSessionProvider(target).notifier).sendText(text);
  }

  Future<void> _paste(ConsoleTarget target) async {
    if (_pasteOpen) return;
    _pasteOpen = true;
    final text = await showDialog<String>(
      context: context,
      builder: (context) => const _PasteDialog(),
    );
    _pasteOpen = false;
    if (text != null && text.isNotEmpty) _send(target, text);
  }

  @override
  Widget build(BuildContext context) => LiveInventoryFrame(
    title: widget.mode == ConsoleMode.graphical
        ? 'The VM’s own screen.'
        : 'A shell inside your LXC.',
    subtitle: widget.mode.blurb,
    back: '/guests/${widget.guestRouteId}',
    builder: (data, fresh) {
      final matches = data.guests
          .where((g) => g.routeId == widget.guestRouteId)
          .toList();
      if (matches.isEmpty) {
        return const MessagePanel(
          title: 'VM or LXC not visible.',
          message:
              'This VM or LXC is absent from the selected server’s inventory, so its console cannot be opened.',
        );
      }
      final guest = matches.single;
      return _console(context, guest, fresh);
    },
  );

  Widget _console(BuildContext context, LiveGuest guest, bool fresh) {
    final target = _targetFor(guest);
    final state = ref.watch(consoleSessionProvider(target));
    final terminal = _terminal;
    final height = (MediaQuery.sizeOf(context).height - 340).clamp(
      260.0,
      820.0,
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        MessagePanel(
          title: 'Typing here controls the guest.',
          message:
              'This is interactive control of ${guest.name}, not read-only monitoring. Commands you type run with the guest’s own privileges. Proxmie keeps no transcript, sends nothing automatically and never reuses this session after it closes.',
          icon: Icons.terminal_outlined,
        ),
        const SizedBox(height: 16),
        CompanionPanel(
          title: 'Console',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Wrap(
                spacing: 10,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  StatusTag(
                    label: switch (state.phase) {
                      ConsolePhase.idle => 'Not connected',
                      ConsolePhase.checking => 'Checking this VM or LXC',
                      ConsolePhase.connecting => 'Connecting',
                      ConsolePhase.connected => 'Connected',
                      ConsolePhase.ended => 'Session ended',
                      ConsolePhase.failed => 'Could not start',
                      ConsolePhase.unavailable => 'Console unavailable',
                    },
                    icon: state.phase == ConsolePhase.connected
                        ? Icons.link
                        : Icons.link_off,
                    warning: {
                      ConsolePhase.failed,
                      ConsolePhase.ended,
                      ConsolePhase.unavailable,
                    }.contains(state.phase),
                  ),
                  StatusTag(
                    label: '${target.kind.shortLabel} ${target.id} · ${target.node}',
                    icon: Icons.widgets_outlined,
                  ),
                  if (!fresh)
                    const StatusTag(
                      label: 'Inventory not current',
                      icon: Icons.history,
                      warning: true,
                    ),
                ],
              ),
              const SizedBox(height: 12),
              if (state.blockedReason != null) ...[
                Text(state.blockedReason!),
                if (!fresh || guest.status == GuestStatus.stopped)
                  Align(
                    alignment: Alignment.centerLeft,
                    child: TextButton.icon(
                      onPressed: () =>
                          context.go('/guests/${guest.routeId}'),
                      icon: const Icon(Icons.arrow_back),
                      label: const Text('Back to its details'),
                    ),
                  ),
              ],
              if (state.failure != null) ...[
                const SizedBox(height: 8),
                Text(state.failure!.message),
              ],
              if (state.message != null) ...[
                const SizedBox(height: 8),
                Text(state.message!),
              ],
              const SizedBox(height: 14),
              Wrap(
                spacing: 10,
                runSpacing: 10,
                children: [
                  FilledButton.icon(
                    key: const Key('console-open'),
                    onPressed: state.canOpen ? () => _open(target) : null,
                    icon: const Icon(Icons.play_arrow),
                    label: Text(
                      state.phase == ConsolePhase.idle
                          ? 'Open console'
                          : 'Open a new session',
                    ),
                  ),
                  OutlinedButton.icon(
                    key: const Key('console-close'),
                    onPressed: state.active ? _close : null,
                    icon: const Icon(Icons.close),
                    label: const Text('Close session'),
                  ),
                  OutlinedButton.icon(
                    onPressed: state.phase == ConsolePhase.connected
                        ? () => _paste(target)
                        : null,
                    icon: const Icon(Icons.content_paste),
                    label: const Text('Paste…'),
                  ),
                ],
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        if (state.active && widget.mode == ConsoleMode.graphical) ...[
          RfbKeyBar(target: target, enabled: state.phase == ConsolePhase.connected),
          const SizedBox(height: 8),
          Container(
            height: height,
            decoration: BoxDecoration(
              color: const Color(0xFF120E10),
              borderRadius: BorderRadius.circular(12),
            ),
            clipBehavior: Clip.antiAlias,
            child: RfbSurface(
              target: target,
              enabled: state.phase == ConsolePhase.connected,
            ),
          ),
        ] else if (terminal != null && state.active) ...[
          _KeyBar(target: target, enabled: state.phase == ConsolePhase.connected),
          const SizedBox(height: 8),
          Container(
            height: height,
            decoration: BoxDecoration(
              color: const Color(0xFF120E10),
              borderRadius: BorderRadius.circular(12),
            ),
            clipBehavior: Clip.antiAlias,
            child: TerminalView(terminal, autofocus: true, padding: EdgeInsets.zero),
          ),
        ] else
          const MessagePanel(
            title: 'Nothing is connected yet.',
            message:
                'Open the console to start a new, short-lived session. Proxmie asks the server for a fresh ticket every time — including after a reconnect.',
            icon: Icons.terminal_outlined,
          ),
      ],
    );
  }
}

/// The reviewed paste entry. The dialog owns its controller so the text field
/// outlives the pop animation instead of using a disposed controller.
class _PasteDialog extends StatefulWidget {
  const _PasteDialog();

  @override
  State<_PasteDialog> createState() => _PasteDialogState();
}

class _PasteDialogState extends State<_PasteDialog> {
  final _text = TextEditingController();

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    scrollable: true,
    title: const Text('Paste into this console?'),
    content: Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          'Typing controls the guest. Proxmie sends exactly what you review here, once. Multiline text can run several commands. Nothing is logged or kept.',
        ),
        const SizedBox(height: 14),
        TextField(
          key: const Key('console-paste-text'),
          controller: _text,
          maxLines: 5,
          minLines: 2,
          autofocus: true,
          decoration: const InputDecoration(labelText: 'Text to send'),
        ),
      ],
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('Cancel'),
      ),
      FilledButton(
        key: const Key('console-paste-confirm'),
        onPressed: () => Navigator.pop(context, _text.text),
        child: const Text('Send once'),
      ),
    ],
  );
}

class _KeyBar extends StatelessWidget {
  const _KeyBar({required this.target, required this.enabled});
  final ConsoleTarget target;
  final bool enabled;
  @override
  Widget build(BuildContext context) => Consumer(
    builder: (context, ref, _) {
      void send(String text) {
        if (enabled) {
          ref.read(consoleSessionProvider(target).notifier).sendText(text);
        }
      }

      const keys = <(String, String)>[
        ('Esc', '\x1b'),
        ('Tab', '\t'),
        ('Ctrl+C', '\x03'),
        ('Ctrl+D', '\x04'),
        ('Ctrl+Z', '\x1a'),
        ('↑', '\x1b[A'),
        ('↓', '\x1b[B'),
        ('→', '\x1b[C'),
        ('←', '\x1b[D'),
        ('|', '|'),
        ('-', '-'),
        ('/', '/'),
      ];
      return SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: Row(
          children: [
            for (final (label, value) in keys)
              Padding(
                padding: const EdgeInsets.only(right: 6),
                child: OutlinedButton(
                  key: Key('console-key-$label'),
                  onPressed: enabled ? () => send(value) : null,
                  child: Text(label),
                ),
              ),
          ],
        ),
      );
    },
  );
}
