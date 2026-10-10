import 'dart:async';

import '../domain/upstream_script.dart';
import 'node_shell.dart';
import 'upstream_result.dart';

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
/// claim. A fresh terminal cannot resume this execution or replay its command.
class UpstreamTerminalExecution {
  UpstreamTerminalExecution({required this.submit, required this.changed});
  final bool Function(String) submit;
  final void Function() changed;
  final String _nonce = NodeShell.nonce();
  UpstreamTerminalPhase phase = UpstreamTerminalPhase.idle;
  int? exitCode;
  Completer<void>? _ready;
  Timer? _startTimeout;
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

  Future<void> prepare({bool requireReceipt = false}) async {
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
      accepted = submit(
        requireReceipt
            ? "bash -c ${UpstreamResult.quote(check)}\r"
            : '$ready\r',
      );
    } catch (_) {
      // A socket send can fail synchronously; the no-replay rule still applies.
    }
    if (!accepted) interrupt();
    try {
      await _ready!.future.timeout(acknowledgmentTimeout);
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
  }) {
    var body =
        "printf '\\nPROXMIE_STARTED_%s\\n' '$_nonce'; ${script.command}; "
        '__proxmie_status=\$?; '
        "printf '\\nPROXMIE_EXIT_%s:%s\\n' '$_nonce' \"\$__proxmie_status\"";
    if (resultId != null && resultDigest != null) {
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

  bool start(UpstreamScript script, {String? resultId, String? resultDigest}) {
    if (_closed || _sent || phase != UpstreamTerminalPhase.ready) return false;
    _sent = true;
    _set(UpstreamTerminalPhase.submitted);
    var accepted = false;
    try {
      accepted = submit(
        command(script, resultId: resultId, resultDigest: resultDigest),
      );
    } catch (_) {
      // Keep the durable attempt for explicit review after a failed send.
    }
    if (!accepted) {
      interrupt();
      return false;
    }
    _startTimeout = Timer(acknowledgmentTimeout, () {
      if (!_closed && phase == UpstreamTerminalPhase.submitted) {
        _set(UpstreamTerminalPhase.unconfirmed);
      }
    });
    return true;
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
          'Use a root shell with Python 3 to save the command result. No installer command was sent.';
      interrupt();
    } else if (_sent && line == _startMarker) {
      if (phase != UpstreamTerminalPhase.exited) {
        _startTimeout?.cancel();
        _set(UpstreamTerminalPhase.running);
      }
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
    _line = '';
    if (_ready != null && !_ready!.isCompleted) {
      _ready!.completeError(StateError('The terminal closed.'));
    }
    if (phase != UpstreamTerminalPhase.exited) {
      _set(UpstreamTerminalPhase.interrupted);
    }
  }
}
