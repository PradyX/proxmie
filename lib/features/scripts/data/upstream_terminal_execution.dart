import 'dart:async';

import '../domain/upstream_script.dart';
import 'node_shell.dart';
import 'upstream_result.dart';
import 'upstream_tmux.dart';

enum UpstreamTerminalPhase {
  idle,
  checking,
  ready,
  submitted,
  unconfirmed,
  running,
  exited,
  interrupted,
}

/// Transient shell acknowledgments, never a transcript or application-success
/// claim. Recovery attaches a saved tmux session without replaying its command.
class UpstreamTerminalExecution {
  UpstreamTerminalExecution({
    required this.submit,
    required this.changed,
    String? nonce,
  }) : _nonce = nonce ?? NodeShell.nonce();
  final bool Function(String) submit;
  final void Function() changed;
  String _nonce;
  UpstreamTerminalPhase phase = UpstreamTerminalPhase.idle;
  int? exitCode;
  Completer<void>? _ready;
  Timer? _startTimeout;
  Timer? _transmission;
  String _line = '';
  bool _overflow = false;
  bool _closed = false;
  bool _sent = false;
  String? _preparationFailure;

  static const acknowledgmentTimeout = Duration(seconds: 15);
  String get _readyMarker => 'PROXMIE_READY_$_nonce';
  String get _unavailableMarker => 'PROXMIE_UNAVAILABLE_$_nonce';
  String get _startMarker => 'PROXMIE_STARTED_$_nonce';
  String get _exitMarker => 'PROXMIE_EXIT_$_nonce';

  void _set(UpstreamTerminalPhase value) {
    phase = value;
    changed();
  }

  Future<void> prepare({
    bool requireReceipt = false,
    bool requireTmux = false,
  }) async {
    if (_closed || phase != UpstreamTerminalPhase.idle) {
      throw StateError('Open a new terminal before starting the installer.');
    }
    _ready = Completer<void>();
    _set(UpstreamTerminalPhase.checking);
    // Enter is CR, just as with hardware keyboard input. The separate printf
    // proves that a shell is accepting commands, beyond termproxy's OK login.
    var accepted = false;
    try {
      // Separate the prefix and nonce so wrapped shell echo cannot produce the
      // complete acknowledgment line.
      final ready = "printf '\\nPROXMIE_READY_%s\\n' '$_nonce'";
      final check =
          "if test \"\$(id -u)\" = 0 && command -v python3 >/dev/null; then $ready; else printf '\\nPROXMIE_UNAVAILABLE_%s\\n' '$_nonce'; fi";
      final tmux = UpstreamTmux.prepare(
        ready,
        "printf '\\nPROXMIE_UNAVAILABLE_%s\\n' '$_nonce'",
      );
      accepted = submit(
        requireTmux
            ? "bash -c ${UpstreamResult.quote(tmux)}\r"
            : requireReceipt
            ? "bash -c ${UpstreamResult.quote(check)}\r"
            : '$ready\r',
      );
    } catch (_) {
      // A socket send can fail synchronously; the no-replay rule still applies.
    }
    if (!accepted) interrupt();
    try {
      await _ready!.future.timeout(
        requireTmux ? const Duration(minutes: 7) : acknowledgmentTimeout,
      );
    } catch (_) {
      interrupt();
      if (_preparationFailure != null) throw StateError(_preparationFailure!);
      throw StateError(
        'The shell did not respond. No installer command was sent. Check the terminal and sign in if prompted, then try Install again.',
      );
    }
  }

  String command(
    UpstreamScript script, {
    String? resultId,
    String? resultDigest,
    bool persistentTerminal = false,
  }) {
    var body =
        "printf '\\nPROXMIE_STARTED_%s\\n' '$_nonce'; ${script.command}; "
        '__proxmie_status=\$?; '
        "printf '\\nPROXMIE_EXIT_%s:%s\\n' '$_nonce' \"\$__proxmie_status\"";
    if (persistentTerminal) {
      if (resultId == null || resultDigest == null) {
        throw const FormatException();
      }
      final launch = UpstreamTmux.launch(
        '$body; exit "\$__proxmie_status"',
        resultId,
        resultDigest,
      );
      body = '$launch && ${_attach(resultId, resultDigest)}';
    } else if (resultId != null && resultDigest != null) {
      body = UpstreamResult.wrap(
        '$body; exit "\$__proxmie_status"',
        resultId,
        resultDigest,
      );
    }
    // The login shell may be fish or zsh. Bash owns the wrapper syntax and
    // preserves the terminal's stdin/stdout for upstream interactive prompts.
    return "bash -c '${body.replaceAll("'", "'\\''")}'\r";
  }

  bool start(
    UpstreamScript script, {
    String? resultId,
    String? resultDigest,
    bool persistentTerminal = false,
  }) {
    if (_closed || _sent || phase != UpstreamTerminalPhase.ready) return false;
    if (persistentTerminal && resultId != null) _nonce = resultId.substring(9);
    return _send(
      command(
        script,
        resultId: resultId,
        resultDigest: resultDigest,
        persistentTerminal: persistentTerminal,
      ),
    );
  }

  String _attach(String id, String digest) => UpstreamTmux.attach(
    id,
    digest,
    "printf '\\nPROXMIE_STARTED_%s\\n' '$_nonce'",
    "printf '\\nPROXMIE_MISSING_%s\\n' '$_nonce'",
  );

  bool resume(String id, String digest, {int? guestId}) {
    if (_closed || _sent || phase != UpstreamTerminalPhase.ready) return false;
    _nonce = id.substring(9);
    var body = "bash -c ${UpstreamResult.quote(_attach(id, digest))}";
    if (guestId != null) {
      if (guestId < 100 || guestId > 999999999) throw const FormatException();
      body = 'pct exec $guestId -- $body';
    }
    return _send('$body\r');
  }

  bool _send(String input) {
    _sent = true;
    _set(UpstreamTerminalPhase.submitted);
    // Reviewed launch input can exceed a PTY's pending-input capacity. Pace
    // bounded chunks once, like the existing node-shell uploader. A broken
    // transmission is abandoned, never restarted or continued on a new shell.
    var offset = 0;
    bool part() {
      if (_closed) return false;
      final end = (offset + (input.length > 1024 ? 256 : input.length)).clamp(
        0,
        input.length,
      );
      var accepted = false;
      try {
        accepted = submit(input.substring(offset, end));
      } catch (_) {}
      if (!accepted) {
        interrupt();
        return false;
      }
      offset = end;
      if (offset == input.length) {
        _transmission?.cancel();
        _awaitStart();
      }
      return true;
    }

    if (!part()) return false;
    if (offset < input.length) {
      _transmission = Timer.periodic(
        const Duration(milliseconds: 20),
        (_) => part(),
      );
    }
    return true;
  }

  void _awaitStart() {
    if (_closed || phase != UpstreamTerminalPhase.submitted) return;
    _startTimeout = Timer(acknowledgmentTimeout, () {
      if (!_closed && phase == UpstreamTerminalPhase.submitted) {
        _set(UpstreamTerminalPhase.unconfirmed);
      }
    });
  }

  /// A small bounded line scanner recognizes exact nonce-bearing frames. An
  /// echoed command, split output, unrelated markers or long lines cannot
  /// establish readiness or a result. Raw output stays in the terminal view.
  void acceptOutput(String text) {
    if (_closed) return;
    for (final unit in text.codeUnits) {
      if (unit == 10) {
        if (!_overflow) _acceptLine(_line);
        _line = '';
        _overflow = false;
      } else if (unit != 13 && !_overflow) {
        if (_line.length >= 256) {
          _line = '';
          _overflow = true;
        } else {
          _line += String.fromCharCode(unit);
        }
      }
    }
  }

  void _acceptLine(String line) {
    if (phase == UpstreamTerminalPhase.checking && line == _readyMarker) {
      _set(UpstreamTerminalPhase.ready);
      if (!_ready!.isCompleted) _ready!.complete();
    } else if (phase == UpstreamTerminalPhase.checking &&
        line == _unavailableMarker) {
      _preparationFailure =
          'Use a root shell with Python 3 and tmux. Tmux could not be prepared. No installer command was sent.';
      interrupt();
    } else if (_sent && line == _startMarker) {
      if (phase != UpstreamTerminalPhase.exited) {
        _startTimeout?.cancel();
        _set(UpstreamTerminalPhase.running);
      }
    } else if (_sent && line == 'PROXMIE_MISSING_$_nonce') {
      interrupt();
    } else if (_sent && line.startsWith('$_exitMarker:')) {
      final code = line.substring(_exitMarker.length + 1);
      if (!RegExp(r'^[0-9]{1,3}$').hasMatch(code)) return;
      final value = int.parse(code);
      if (value > 255 || phase == UpstreamTerminalPhase.exited) return;
      exitCode = value;
      _startTimeout?.cancel();
      _set(UpstreamTerminalPhase.exited);
    }
  }

  void interrupt() {
    if (_closed) return;
    _closed = true;
    _startTimeout?.cancel();
    _transmission?.cancel();
    _line = '';
    if (_ready != null && !_ready!.isCompleted) {
      _ready!.completeError(StateError('The terminal closed.'));
    }
    if (phase != UpstreamTerminalPhase.exited) {
      _set(UpstreamTerminalPhase.interrupted);
    }
  }
}
