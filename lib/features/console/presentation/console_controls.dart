import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:xterm2/xterm.dart';

import '../application/console_controller.dart';
import '../domain/console_session.dart';
import 'console_key_tile.dart';
import 'rfb_surface.dart';
import 'terminal_zoom.dart';

/// Sticky Ctrl/Alt for a soft keyboard.
///
/// A phone keyboard cannot hold a modifier down while a second key is pressed,
/// so a Termux-style console arms the modifier and applies it to the next
/// keystroke. Once applied the arm releases, exactly like a real chord.
class ConsoleModifiers extends ChangeNotifier {
  bool _ctrl = false;
  bool _alt = false;

  bool get ctrl => _ctrl;
  bool get alt => _alt;
  bool get armed => _ctrl || _alt;

  void toggleCtrl() {
    _ctrl = !_ctrl;
    if (_ctrl) _alt = false;
    notifyListeners();
  }

  void toggleAlt() {
    _alt = !_alt;
    if (_alt) _ctrl = false;
    notifyListeners();
  }

  void release() {
    if (!armed) return;
    _ctrl = false;
    _alt = false;
    notifyListeners();
  }

  /// Applies the armed modifiers to one chunk of typed text and releases them.
  String apply(String data) {
    if (!armed) return data;
    var out = _ctrl ? _control(data) : data;
    if (_alt) out = '\x1b$out';
    release();
    return out;
  }

  static String _control(String data) {
    final buffer = StringBuffer();
    for (final rune in data.runes) {
      if (rune == 0x20 || rune == 0x40) {
        buffer.writeCharCode(0x00);
      } else if (rune == 0x3f) {
        buffer.writeCharCode(0x7f);
      } else if (rune >= 0x41 && rune <= 0x7e) {
        buffer.writeCharCode(rune & 0x1f);
      } else {
        buffer.writeCharCode(rune);
      }
    }
    return buffer.toString();
  }
}

/// The terminal's navigation row: the keys a soft keyboard cannot send, with
/// Ctrl and Alt as sticky modifiers. Modifiers arm the next keystroke, so a
/// phone can still type Ctrl+C or a Meta sequence.
class TerminalKeyBar extends StatelessWidget {
  const TerminalKeyBar({
    super.key,
    required this.target,
    required this.enabled,
    required this.modifiers,
    this.dark = false,
    this.onPaste,
    this.onToggleKeyboard,
    this.onToggleFullscreen,
  });

  final ConsoleTarget target;
  final bool enabled;
  final ConsoleModifiers modifiers;
  final bool dark;
  final VoidCallback? onPaste;
  final VoidCallback? onToggleKeyboard;
  final VoidCallback? onToggleFullscreen;

  @override
  Widget build(BuildContext context) => Consumer(
    builder: (context, ref, _) {
      final controller = ref.watch(consoleSessionProvider(target).notifier);
      // A control sequence (Esc, an arrow, Ctrl+C) is complete on its own, so
      // it is sent literally and clears any armed modifier. A printable key
      // takes the armed modifier, exactly like a real chord.
      void send(String text) {
        if (!enabled) return;
        controller.sendText(text);
        modifiers.release();
      }

      void chord(String text) {
        if (!enabled) return;
        controller.sendText(modifiers.apply(text));
      }

      Widget key(
        String label,
        String id,
        VoidCallback? action, {
        bool armed = false,
      }) => Padding(
        padding: const EdgeInsets.only(right: 6),
        child: ConsoleKeyTile(
          key: Key('console-key-$id'),
          label: label,
          dark: dark,
          armed: armed,
          onPressed: enabled ? action : null,
        ),
      );

      return ListenableBuilder(
        listenable: modifiers,
        builder: (context, _) => SingleChildScrollView(
          key: PageStorageKey(
            'terminal-shortcuts:${target.connectionId}:${target.node}:${target.id}',
          ),
          scrollDirection: Axis.horizontal,
          child: Row(
            children: [
              if (onToggleKeyboard != null)
                key('⌨', 'Keyboard', onToggleKeyboard),
              key('Esc', 'Esc', () => send('\x1b')),
              key('Ctrl', 'Ctrl', modifiers.toggleCtrl, armed: modifiers.ctrl),
              key('Alt', 'Alt', modifiers.toggleAlt, armed: modifiers.alt),
              key('Tab', 'Tab', () => send('\t')),
              key('←', 'Left', () => send('\x1b[D')),
              key('↑', 'Up', () => send('\x1b[A')),
              key('↓', 'Down', () => send('\x1b[B')),
              key('→', 'Right', () => send('\x1b[C')),
              key('Enter', 'Enter', () => send('\r')),
              key('Space', 'Space', () => send(' ')),
              key('Home', 'Home', () => send('\x1b[H')),
              key('End', 'End', () => send('\x1b[F')),
              key('PgUp', 'PgUp', () => send('\x1b[5~')),
              key('PgDn', 'PgDn', () => send('\x1b[6~')),
              key('Ctrl+C', 'CtrlC', () => send('\x03')),
              key('Ctrl+D', 'CtrlD', () => send('\x04')),
              key('Ctrl+Z', 'CtrlZ', () => send('\x1a')),
              key('|', 'Pipe', () => chord('|')),
              key('-', 'Minus', () => chord('-')),
              key('/', 'Slash', () => chord('/')),
              if (onPaste != null) key('Paste…', 'Paste', onPaste),
              if (onToggleFullscreen != null)
                key('⛶', 'Fullscreen', onToggleFullscreen),
            ],
          ),
        ),
      );
    },
  );
}

/// The console at the size of the screen: only the guest and its navigation
/// row, with the system bars hidden while it is open. Proxmie still owns the
/// session — leaving this view never starts a second one.
class ConsoleFullscreen extends ConsumerWidget {
  const ConsoleFullscreen({
    super.key,
    required this.target,
    required this.mode,
    required this.modifiers,
    required this.onExit,
    this.terminal,
    this.focusNode,
    this.rfbFocusNode,
    this.onPaste,
    this.onToggleKeyboard,
  });

  final ConsoleTarget target;
  final ConsoleMode mode;
  final ConsoleModifiers modifiers;
  final VoidCallback onExit;
  final Terminal? terminal;
  final FocusNode? focusNode;

  /// The VM's own soft-keyboard attachment point, owned by the console page so
  /// the same keyboard follows the display into full screen.
  final FocusNode? rfbFocusNode;
  final VoidCallback? onPaste;
  final VoidCallback? onToggleKeyboard;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(consoleSessionProvider(target));
    final ready = state.phase == ConsolePhase.connected;
    final terminal = this.terminal;
    return Scaffold(
      backgroundColor: const Color(0xFF120E10),
      body: SafeArea(
        child: Stack(
          children: [
            Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Expanded(
                  child: !state.active
                      ? _Ended(state: state, onExit: onExit)
                      : mode == ConsoleMode.graphical
                      ? Stack(
                          children: [
                            RfbSurface(target: target, enabled: ready),
                            // Pixels have nothing to focus, so the keyboard
                            // types into this instead of nowhere.
                            if (rfbFocusNode != null)
                              RfbKeyboardInput(
                                target: target,
                                enabled: ready,
                                focusNode: rfbFocusNode!,
                              ),
                          ],
                        )
                      : terminal == null
                      ? const Center(
                          child: Text(
                            'Starting the terminal…',
                            style: TextStyle(color: Colors.white70),
                          ),
                        )
                      : ZoomableTerminal(
                          terminal: terminal,
                          focusNode: focusNode,
                        ),
                ),
                Padding(
                  padding: const EdgeInsets.only(left: 4, right: 4, bottom: 4),
                  child: mode == ConsoleMode.graphical
                      ? RfbKeyBar(
                          target: target,
                          enabled: ready,
                          dark: true,
                          onToggleKeyboard: onToggleKeyboard,
                        )
                      : TerminalKeyBar(
                          target: target,
                          enabled: ready,
                          modifiers: modifiers,
                          dark: true,
                          onPaste: onPaste,
                          onToggleKeyboard: onToggleKeyboard,
                        ),
                ),
              ],
            ),
            Positioned(
              top: 6,
              right: 8,
              child: _ExitFullscreen(onExit: onExit),
            ),
          ],
        ),
      ),
    );
  }
}

class _ExitFullscreen extends StatelessWidget {
  const _ExitFullscreen({required this.onExit});

  final VoidCallback onExit;

  @override
  Widget build(BuildContext context) => Material(
    color: const Color(0xCC1B181C),
    borderRadius: BorderRadius.circular(20),
    child: InkWell(
      key: const Key('console-exit-fullscreen'),
      borderRadius: BorderRadius.circular(20),
      onTap: onExit,
      child: const Padding(
        padding: EdgeInsets.symmetric(horizontal: 12, vertical: 8),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.fullscreen_exit, size: 18, color: Colors.white70),
            SizedBox(width: 6),
            Text('Exit', style: TextStyle(color: Colors.white70, fontSize: 13)),
          ],
        ),
      ),
    ),
  );
}

/// The session can end while the view is full screen. Say so plainly instead
/// of leaving a stale frame on screen.
class _Ended extends StatelessWidget {
  const _Ended({required this.state, required this.onExit});

  final ConsoleState state;
  final VoidCallback onExit;

  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Icon(Icons.link_off, color: Colors.white70, size: 32),
          const SizedBox(height: 12),
          Text(
            state.failure?.message ?? 'This session has ended.',
            textAlign: TextAlign.center,
            style: const TextStyle(color: Colors.white70),
          ),
          const SizedBox(height: 16),
          OutlinedButton.icon(
            key: const Key('console-fullscreen-ended-back'),
            onPressed: onExit,
            icon: const Icon(Icons.arrow_back),
            label: const Text('Back to the console page'),
          ),
        ],
      ),
    ),
  );
}
