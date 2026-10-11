import 'dart:convert';

import 'upstream_result.dart';

/// Each attempt owns one server-side PTY. Reattachment has no creation path
/// and can never download or run the installer again.
abstract final class UpstreamTmux {
  static const client = 'tmux -L proxmie-installers -f /dev/null';

  static String session(String id) {
    if (!RegExp(r'^upstream-[a-f0-9]{32}$').hasMatch(id)) {
      throw const FormatException('Invalid installer session');
    }
    return 'proxmie-${id.substring(9)}';
  }

  static String prepare(String ready, String unavailable) =>
      'if test "\$(id -u)" = 0 && command -v python3 >/dev/null; then '
      'if ! command -v tmux >/dev/null; then '
      "printf '\\nInstalling tmux so this installer can resume…\\n'; "
      'timeout 180 apt-get update && '
      'DEBIAN_FRONTEND=noninteractive timeout 180 apt-get install -y --no-install-recommends tmux; '
      'fi; '
      'if command -v tmux >/dev/null; then $ready; else $unavailable; fi; '
      'else $unavailable; fi';

  static String launch(String command, String id, String digest) {
    final name = session(id);
    final runner =
        '$client set-option -w -t ${UpstreamResult.quote('$name:0')} remain-on-exit on || exit 125; '
        '${UpstreamResult.wrap(command, id, digest)}';
    // Short base64 lines avoid nested quote expansion and terminal line limits.
    // Decoding happens inside the new PTY, preserving its interactive stdin.
    final encoded = base64Encode(
      utf8.encode(runner),
    ).replaceAllMapped(RegExp(r'.{512}'), (match) => '${match[0]}\n');
    final shell =
        'bash -c "\$(printf %s ${UpstreamResult.quote(encoded)} | base64 -d)"';
    return '$client new-session -d -s $name '
        '-e PROXMIE_RESULT_DIGEST=${UpstreamResult.quote(digest)} '
        '${UpstreamResult.quote(shell)}';
  }

  static String attach(
    String id,
    String digest,
    String started,
    String missing,
  ) {
    final name = session(id);
    if (!RegExp(r'^[a-f0-9]{64}$').hasMatch(digest)) {
      throw const FormatException('Invalid installer identity');
    }
    // Exact target matching and the full saved digest bind the PTY to the
    // durable attempt. Never use new-session -A on a recovery path.
    return 'if test "\$($client show-environment -t =$name PROXMIE_RESULT_DIGEST 2>/dev/null)" '
        '= ${UpstreamResult.quote('PROXMIE_RESULT_DIGEST=$digest')}; then '
        '$started; $client attach-session -d -t =$name; else $missing; fi';
  }
}
