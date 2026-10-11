import 'dart:async';

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:xterm2/xterm.dart';

/// Selection and copying belong to the displayed buffer, including tmux's
/// alternate screen. They never send input to the remote application.
class SelectableTerminal extends StatefulWidget {
  const SelectableTerminal({
    super.key,
    required this.terminal,
    this.viewKey,
    this.focusNode,
    this.autofocus = false,
    this.padding,
    this.textScaler,
    this.readOnly = false,
  });

  final Terminal terminal;
  final GlobalKey<TerminalViewState>? viewKey;
  final FocusNode? focusNode;
  final bool autofocus, readOnly;
  final EdgeInsets? padding;
  final TextScaler? textScaler;

  @override
  State<SelectableTerminal> createState() => _SelectableTerminalState();
}

class _SelectableTerminalState extends State<SelectableTerminal>
    with WidgetsBindingObserver {
  final _ownViewKey = GlobalKey<TerminalViewState>();
  final _selection = TerminalController();
  final _menu = ContextMenuController();
  final _pointers = <int>{};
  bool _scheduled = false;
  bool _multiTouch = false;
  bool _focusOnTap = false;

  GlobalKey<TerminalViewState> get _viewKey => widget.viewKey ?? _ownViewKey;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _selection.addListener(_changed);
    widget.terminal.addListener(_bufferChanged);
  }

  @override
  void didUpdateWidget(SelectableTerminal oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.terminal != widget.terminal) {
      oldWidget.terminal.removeListener(_bufferChanged);
      widget.terminal.addListener(_bufferChanged);
      _dismiss();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    widget.terminal.removeListener(_bufferChanged);
    _selection.removeListener(_changed);
    _menu.remove();
    _selection.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed) _dismiss();
  }

  @override
  void didChangeMetrics() => _dismiss();

  void _dismiss() {
    _menu.remove();
    _selection.clearSelection();
  }

  void _bufferChanged() {
    if (_menu.isShown || _selection.selection != null) _changed();
  }

  void _changed() {
    if (_scheduled || !mounted) return;
    _scheduled = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _scheduled = false;
      if (!mounted) return;
      if (_multiTouch) {
        _menu.remove();
        if (_selection.selection != null) _selection.clearSelection();
        return;
      }
      final range = _selection.selectionFor(widget.terminal.buffer);
      if (range == null || range.isCollapsed) {
        _menu.remove();
      } else if (_pointers.isEmpty) {
        _showMenu(range);
      }
    });
    WidgetsBinding.instance.ensureVisualUpdate();
  }

  void _showMenu(BufferRange range) {
    final render = _viewKey.currentState?.renderTerminal;
    if (render == null || !render.attached) return;
    final normalized = range.normalized;
    final above = render.getOffset(normalized.begin);
    final below =
        render.getOffset(normalized.end) + Offset(0, render.lineHeight);
    Offset visible(Offset position) => render.localToGlobal(
      Offset(
        position.dx.clamp(0.0, render.size.width),
        position.dy.clamp(0.0, render.size.height),
      ),
    );
    final anchors = TextSelectionToolbarAnchors(
      primaryAnchor: visible(above),
      secondaryAnchor: visible(below),
    );
    _menu.show(
      context: context,
      contextMenuBuilder: (context) => TapRegion(
        onTapOutside: (_) => _dismiss(),
        child: AdaptiveTextSelectionToolbar.buttonItems(
          anchors: anchors,
          buttonItems: [
            ContextMenuButtonItem(
              type: ContextMenuButtonType.copy,
              onPressed: () => unawaited(_copy()),
            ),
            ContextMenuButtonItem(
              type: ContextMenuButtonType.selectAll,
              onPressed: _selectAll,
            ),
          ],
        ),
      ),
    );
  }

  void _selectAll() {
    final terminal = widget.terminal;
    final buffer = terminal.buffer;
    var lastLine = buffer.height - 1;
    while (lastLine > 0 && buffer.lines[lastLine].getTrimmedLength() == 0) {
      lastLine--;
    }
    _selection.setSelection(
      buffer.createAnchor(0, 0),
      buffer.createAnchor(buffer.lines[lastLine].getTrimmedLength(), lastLine),
    );
  }

  Future<void> _copy() async {
    final terminal = widget.terminal;
    final range = _selection.selectionFor(terminal.buffer);
    if (range == null) {
      _dismiss();
      return;
    }
    final text = terminal.buffer.getText(range, true);
    if (text.isEmpty) return;
    try {
      await Clipboard.setData(ClipboardData(text: text));
      if (mounted &&
          widget.terminal == terminal &&
          _selection.selection == range) {
        _dismiss();
      }
    } on PlatformException {
      // Leave the selection/menu available for retry. Never expose its text
      // in diagnostics or fall back to sending it into the terminal.
    }
  }

  @override
  Widget build(BuildContext context) => Listener(
    onPointerDown: (event) {
      if (_pointers.isEmpty) {
        _multiTouch = false;
        _focusOnTap =
            event.kind == PointerDeviceKind.touch &&
            _selection.selection == null;
      }
      _pointers.add(event.pointer);
      if (_pointers.length > 1) {
        _multiTouch = true;
        _dismiss();
      } else if (_focusOnTap) {
        // xterm requests the IME on tap-down, before a long press wins.
        // Its tap-down clears this collapsed selection instead. Open the
        // keyboard only after an actual tap, so IME reflow cannot interrupt
        // a hold or move the word beneath the user's finger.
        final buffer = widget.terminal.buffer;
        _selection.setSelection(
          buffer.createAnchor(0, 0),
          buffer.createAnchor(0, 0),
        );
      }
      // A phone's press is local selection/focus even if tmux enables mouse
      // reporting. Desktop mouse clicks retain their usual terminal behavior.
      _selection.setPointerInputs(
        event.kind == PointerDeviceKind.mouse
            ? const PointerInputs({PointerInput.tap, PointerInput.scroll})
            : const PointerInputs({PointerInput.scroll}),
      );
    },
    onPointerUp: (event) {
      _pointers.remove(event.pointer);
      _changed();
    },
    onPointerCancel: (event) {
      _pointers.remove(event.pointer);
      _dismiss();
    },
    child: TerminalView(
      widget.terminal,
      key: _viewKey,
      controller: _selection,
      focusNode: widget.focusNode,
      autofocus: widget.autofocus,
      padding: widget.padding,
      textScaler: widget.textScaler,
      readOnly: widget.readOnly,
      onTapUp: (_, _) {
        if (_focusOnTap && !_multiTouch && !widget.readOnly) {
          _viewKey.currentState?.requestKeyboard();
        }
      },
    ),
  );
}
