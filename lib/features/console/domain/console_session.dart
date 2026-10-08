import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';

enum ConsoleMode { terminal, graphical }

extension ConsoleModeLabel on ConsoleMode {
  String get label =>
      this == ConsoleMode.graphical ? 'Graphical console' : 'Terminal';
  String get blurb => this == ConsoleMode.graphical
      ? 'The VM’s own display, including BIOS and installers.'
      : 'An interactive terminal inside this LXC.';
}

enum ConsolePhase {
  idle,
  checking,
  connecting,
  connected,
  ended,
  failed,

  /// The deployed server refused the console for this sign-in.
  unavailable,
}

/// One explicit console target. A session is bound to this exact connection,
/// guest and mode; it is never transferred to another guest or route.
class ConsoleTarget {
  const ConsoleTarget(
    this.connectionId,
    this.node,
    this.kind,
    this.id,
    this.mode,
  ) : isNode = false;
  const ConsoleTarget.node(this.connectionId, this.node)
    : kind = GuestKind.container,
      id = 0,
      mode = ConsoleMode.terminal,
      isNode = true;
  final String connectionId, node;
  final bool isNode;
  final GuestKind kind;
  final int id;
  final ConsoleMode mode;
  String get key => isNode
      ? '$connectionId/node/$node/terminal'
      : '$connectionId/${kind.name}/$id/${mode.name}';
  bool get valid =>
      node.isNotEmpty &&
      node.length <= 64 &&
      RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$').hasMatch(node) &&
      (isNode ||
          (id >= 100 &&
              id <= 999999999 &&
              !(mode == ConsoleMode.graphical && kind != GuestKind.vm)));
  @override
  bool operator ==(Object other) =>
      other is ConsoleTarget &&
      other.connectionId == connectionId &&
      other.node == node &&
      other.kind == kind &&
      other.id == id &&
      other.mode == mode &&
      other.isNode == isNode;
  @override
  int get hashCode => Object.hash(connectionId, node, kind, id, mode, isNode);
}

class ConsoleState {
  const ConsoleState({
    this.phase = ConsolePhase.idle,
    this.failure,
    this.message,
    this.blockedReason,
    this.guestName,
  });
  final ConsolePhase phase;
  final ConnectionFailure? failure;
  final String? message;

  /// Why Open is unavailable, e.g. a stopped guest or a missing grant.
  final String? blockedReason;
  final String? guestName;
  bool get canOpen =>
      blockedReason == null &&
      {
        ConsolePhase.idle,
        ConsolePhase.ended,
        ConsolePhase.failed,
        // A refused attempt is retryable: the next Open asks for a fresh
        // ticket and never reuses anything from the failed one.
        ConsolePhase.unavailable,
      }.contains(phase);
  bool get active =>
      phase == ConsolePhase.checking ||
      phase == ConsolePhase.connecting ||
      phase == ConsolePhase.connected;
}
