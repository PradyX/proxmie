import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:xterm2/xterm.dart';
import '../application/console_controller.dart';
import '../domain/console_session.dart';
import 'console_controls.dart';
import 'rfb_surface.dart';
import 'terminal_zoom.dart';

/// Console workflows stay inside Proxmie: no external viewer, no browser
/// handoff, no downloaded connection file. Typing here controls the guest —
/// interactive control, not read-only monitoring — and the reviewed paste
/// dialog says so where text actually leaves the app.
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
  bool _fullscreen = false;
  // The console answers "show me the guest": once a session is live it is
  // scrolled into view rather than left below the fold on a phone screen.
  bool _revealed = false;
  bool _keyboardUp = false;
  final _consoleAnchor = GlobalKey();
  // Termux-style sticky modifiers, shared by the inline and full-screen rows.
  final _modifiers = ConsoleModifiers();
  final _terminalFocus = FocusNode(debugLabel: 'proxmie-console');
  // A VM display is pixels, so its keyboard needs an attachment point of its
  // own; the page owns it so the same keyboard follows the display full screen.
  final _rfbFocus = FocusNode(debugLabel: 'proxmie-vm-keyboard');

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    unawaited(_output?.cancel());
    _modifiers.dispose();
    _terminalFocus.dispose();
    _rfbFocus.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Backgrounding always ends the session; input is never carried over.
    if (state != AppLifecycleState.resumed) _close();
  }

  @override
  void didChangeMetrics() {
    // The soft keyboard is a metrics change, and a Scaffold hands its body a
    // MediaQuery with that inset already removed, so this is the one signal
    // that says the keyboard arrived. Rebuilding resizes the guest's screen to
    // what is left and brings it back into view.
    if (mounted) setState(() {});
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
    _revealed = false;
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
    // The sticky Ctrl/Alt arm is applied at the one place a keystroke leaves
    // the emulator, so the modifiers work for the soft keyboard too.
    terminal.onOutput = (data) => ref
        .read(consoleSessionProvider(target).notifier)
        .sendText(_modifiers.apply(data));
    terminal.onResize = (columns, rows, _, _) =>
        ref.read(consoleSessionProvider(target).notifier).resize(columns, rows);
    setState(() => _terminal = terminal);
    ref.read(consoleSessionProvider(target).notifier).open();
  }

  /// The Termux-style keyboard toggle: hiding the soft keyboard shows more of
  /// the guest's own screen without ending anything. A VM display and a
  /// terminal answer to different nodes, so the caller names the one in use.
  void _toggleKeyboard(FocusNode node) {
    if (node.hasFocus) {
      node.unfocus();
    } else {
      node.requestFocus();
    }
    setState(() {});
  }

  FocusNode _keyboardFocusFor(ConsoleMode mode) =>
      mode == ConsoleMode.graphical ? _rfbFocus : _terminalFocus;

  /// Opens the console at the size of the screen. The session is untouched:
  /// one terminal, one ticket, one controller, and no second connect.
  Future<void> _openFullscreen(ConsoleTarget target) async {
    if (_fullscreen) return;
    setState(() => _fullscreen = true);
    await SystemChrome.setEnabledSystemUIMode(SystemUiMode.immersiveSticky);
    if (!mounted) return;
    try {
      await Navigator.of(context, rootNavigator: true).push<void>(
        MaterialPageRoute<void>(
          fullscreenDialog: true,
          builder: (routeContext) => ConsoleFullscreen(
            target: target,
            mode: widget.mode,
            terminal: _terminal,
            modifiers: _modifiers,
            focusNode: _terminalFocus,
            rfbFocusNode: _rfbFocus,
            onPaste: () => _paste(target),
            onToggleKeyboard: () =>
                _toggleKeyboard(_keyboardFocusFor(widget.mode)),
            onExit: () => Navigator.of(routeContext).pop(),
          ),
        ),
      );
    } finally {
      await SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
      if (mounted) setState(() => _fullscreen = false);
    }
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

  /// Scrolls the console itself into view the first time a session goes live.
  /// The session, its ticket and its state are untouched: this only moves the
  /// page so the guest's screen is on screen.
  void _revealConsole() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final anchor = _consoleAnchor.currentContext;
      if (!mounted || anchor == null) return;
      if (Scrollable.maybeOf(anchor) == null) return;
      unawaited(Scrollable.ensureVisible(anchor, alignment: 0.0));
    });
  }

  Widget _console(BuildContext context, LiveGuest guest, bool fresh) {
    final target = _targetFor(guest);
    final state = ref.watch(consoleSessionProvider(target));
    final terminal = _terminal;
    // A soft keyboard can cover half a phone. The guest's screen is sized to
    // what the keyboard leaves behind and brought back into view when it
    // opens, so typing a VM's console is never typing blind. The view's own
    // insets are read rather than the body's, because a Scaffold hands its
    // body a MediaQuery with the keyboard inset already removed.
    final view = MediaQueryData.fromView(View.of(context));
    final keyboardUp = view.viewInsets.bottom > 0;
    if (keyboardUp != _keyboardUp) {
      _keyboardUp = keyboardUp;
      // Re-reveal on the next live build: the console moved when the keyboard
      // arrived, and it has to be on screen again to be typed into.
      _revealed = false;
    }
    if (state.phase == ConsolePhase.connected && !_revealed) {
      _revealed = true;
      _revealConsole();
    }
    final available = view.size.height - view.viewInsets.bottom;
    final height = (available - 340).clamp(200.0, 820.0);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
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
                    label:
                        '${target.kind.shortLabel} ${target.id} · ${target.node}',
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
                      onPressed: () => context.go('/guests/${guest.routeId}'),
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
                    key: const Key('console-fullscreen'),
                    onPressed: state.active
                        ? () => _openFullscreen(target)
                        : null,
                    icon: const Icon(Icons.fullscreen),
                    label: const Text('Full screen'),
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
        if (!_fullscreen &&
            state.active &&
            widget.mode == ConsoleMode.graphical) ...[
          RfbKeyBar(
            target: target,
            enabled: state.phase == ConsolePhase.connected,
            onToggleKeyboard: () => _toggleKeyboard(_rfbFocus),
            onToggleFullscreen: () => _openFullscreen(target),
          ),
          if (state.phase == ConsolePhase.connected) ...[
            const SizedBox(height: 8),
            Text(
              'Tap ⌨ Keyboard to type on the guest’s own screen, or Type… to send one reviewed line.',
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ],
          const SizedBox(height: 8),
          Container(
            key: _consoleAnchor,
            height: height,
            decoration: BoxDecoration(
              color: const Color(0xFF120E10),
              borderRadius: BorderRadius.circular(12),
            ),
            clipBehavior: Clip.antiAlias,
            child: Stack(
              children: [
                RfbSurface(
                  target: target,
                  enabled: state.phase == ConsolePhase.connected,
                ),
                Positioned(
                  left: 0,
                  top: 0,
                  child: RfbKeyboardInput(
                    target: target,
                    enabled: state.phase == ConsolePhase.connected,
                    focusNode: _rfbFocus,
                  ),
                ),
              ],
            ),
          ),
        ] else if (!_fullscreen && terminal != null && state.active) ...[
          TerminalKeyBar(
            target: target,
            enabled: state.phase == ConsolePhase.connected,
            modifiers: _modifiers,
            onPaste: () => _paste(target),
            onToggleKeyboard: () => _toggleKeyboard(_terminalFocus),
            onToggleFullscreen: () => _openFullscreen(target),
          ),
          const SizedBox(height: 8),
          Container(
            key: _consoleAnchor,
            height: height,
            decoration: BoxDecoration(
              color: const Color(0xFF120E10),
              borderRadius: BorderRadius.circular(12),
            ),
            clipBehavior: Clip.antiAlias,
            child: ZoomableTerminal(
              terminal: terminal,
              focusNode: _terminalFocus,
            ),
          ),
        ] else if (_fullscreen)
          const MessagePanel(
            title: 'Full screen.',
            message:
                'This console is open at the size of the screen. Exit it to return here — the session, its ticket and its no-transcript policy are unchanged.',
            icon: Icons.fullscreen,
          )
        else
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
