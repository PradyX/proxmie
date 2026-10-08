import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import '../data/console_framing.dart';
import '../data/console_proxy_parser.dart';
import '../data/console_socket.dart';
import '../data/rfb_client.dart';
import '../domain/console_session.dart';
import '../domain/rfb.dart';
import '../../scripts/data/node_shell.dart';

final consoleSocketFactoryProvider = Provider<ConsoleSocketFactory>(
  (ref) => createConsoleSocketFactory(),
);

final consoleSessionProvider = StateNotifierProvider.autoDispose
    .family<ConsoleController, ConsoleState, ConsoleTarget>((ref, target) {
      final controller = ConsoleController(ref, target);
      ref.listen(liveConnectionProvider, (_, _) => controller.sessionChanged());
      ref.listen(
        companionProvider.select((s) => s.activeProfile),
        (_, _) => controller.sessionChanged(),
      );
      ref.listen(liveInventoryProvider, (_, _) => controller.sync());
      unawaited(Future.microtask(controller.sync));
      return controller;
    });

/// Owns exactly one short-lived console session. It never polls, never keeps a
/// transcript, never stores a ticket, and never replays input.
class ConsoleController extends StateNotifier<ConsoleState> {
  ConsoleController(this.ref, this.target) : super(const ConsoleState());
  final Ref ref;
  final ConsoleTarget target;
  static const keepAliveEvery = Duration(seconds: 30);

  /// Terminal output is streamed to the renderer instead of being buffered
  /// here. A session whose total output passes the ceiling is ended honestly
  /// rather than allowed to grow without limit on a phone.
  static const outputCeilingBytes = 16 * 1024 * 1024;

  bool _alive = true;
  bool _opening = false;
  int _generation = 0;
  int _written = 0;
  ConsoleSocket? _socket;
  RfbClient? _rfb;
  StreamSubscription<Uint8List>? _subscription;
  Timer? _keepAlive;
  final _output = StreamController<Uint8List>.broadcast();

  /// Increases whenever the VM display changes, including when a session ends
  /// and the framebuffer is released. A renderer coalesces repaints on this.
  final ValueNotifier<int> framebufferRevision = ValueNotifier<int>(0);

  /// The live VM display, or null for a terminal session (or before the
  /// server has described the display).
  RfbFramebuffer? get framebuffer => _rfb?.framebuffer;

  /// UTF-8 output frames. The subscriber must tolerate split sequences.
  Stream<Uint8List> get incoming => _output.stream;

  ConnectionVerification? get verification =>
      ref.read(liveConnectionProvider).verification;

  @override
  void dispose() {
    _alive = false;
    _generation++;
    _teardown();
    _output.close();
    framebufferRevision.dispose();
    super.dispose();
  }

  void _teardown() {
    _keepAlive?.cancel();
    _keepAlive = null;
    final rfb = _rfb;
    _rfb = null;
    rfb?.dispose();
    if (rfb != null) framebufferRevision.value++;
    final socket = _socket;
    _socket = null;
    if (socket != null) unawaited(socket.close());
    unawaited(_subscription?.cancel());
    _subscription = null;
  }

  void _set({
    required ConsolePhase phase,
    ConnectionFailure? failure,
    String? message,
    String? blockedReason,
    String? guestName,
  }) {
    if (!_alive) return;
    state = ConsoleState(
      phase: phase,
      failure: failure,
      message: message,
      blockedReason: blockedReason,
      guestName: guestName ?? state.guestName,
    );
  }

  /// A connection or principal change always ends the session. Console input
  /// is never carried across a route or account change.
  void sessionChanged() {
    if (!_alive) return;
    if (state.active) {
      _generation++;
      _teardown();
      _set(
        phase: ConsolePhase.ended,
        message:
            'This console closed because the connection changed. Open it again for a new session.',
      );
    }
    sync();
  }

  void sync() {
    if (!_alive) return;
    final profile = ref.read(companionProvider).activeProfile;
    final live = ref.read(liveConnectionProvider);
    final inventory = ref.read(liveInventoryProvider);
    final saved = live.saved;
    final owns =
        profile != null &&
        profile.id == target.connectionId &&
        saved?.id == target.connectionId &&
        target.valid;
    String? reason;
    String? name;
    if (!ref.read(platformCapabilitiesProvider).internalConsoles) {
      reason = 'Internal consoles are unavailable on this platform.';
    } else if (!owns) {
      reason = 'Select the server that owns this target.';
    } else if (!live.connected || live.verification == null) {
      reason = 'Reconnect this server to open a console.';
    } else if (target.isNode &&
        (saved?.authenticationMethod != AuthenticationMethod.password ||
            saved?.username != 'root@pam')) {
      reason = 'Use a root@pam password connection for the node terminal.';
    } else if (!_hasConsoleGrant(live.verification!)) {
      reason = target.isNode
          ? 'This sign-in needs Sys.Console on the selected node.'
          : 'This sign-in has no VM.Console grant for this VM or LXC. A console is interactive control, so it needs that grant on this path.';
    } else if (!inventory.fresh ||
        inventory.snapshot?.connectionId != target.connectionId) {
      reason = 'Refresh the inventory before opening a console.';
    } else if (target.isNode) {
      final nodes = inventory.snapshot!.nodes.where(
        (n) => n.name == target.node,
      );
      name = target.node;
      if (nodes.length != 1 || nodes.single.status != NodeStatus.online) {
        reason = 'The selected node is not online in the current inventory.';
      }
    } else {
      final matches = inventory.snapshot!.guests
          .where(
            (g) =>
                g.id == target.id &&
                g.kind == target.kind &&
                g.node == target.node,
          )
          .toList();
      if (matches.length != 1) {
        reason =
            'This ${target.kind.shortLabel} or its node is no longer visible. Refresh the inventory.';
      } else {
        final guest = matches.single;
        name = guest.name;
        if (guest.template) {
          reason = 'Templates have no console session.';
        } else if (target.mode == ConsoleMode.graphical &&
            guest.status != GuestStatus.running) {
          reason =
              'This VM is not running. Start it first; Proxmie never starts a guest from the console.';
        } else if (target.mode == ConsoleMode.terminal &&
            guest.status != GuestStatus.running) {
          reason =
              'This ${target.kind.shortLabel} is not running. Start it first; Proxmie never starts a guest from the console.';
        }
      }
    }
    // An in-flight session owns its own state; only idle screens are updated.
    if (state.active && reason == null) {
      if (name != null && name != state.guestName) {
        _set(phase: state.phase, guestName: name);
      }
      return;
    }
    if (state.phase == ConsolePhase.idle ||
        state.phase == ConsolePhase.ended ||
        state.phase == ConsolePhase.failed ||
        state.phase == ConsolePhase.unavailable) {
      _set(
        phase: state.phase,
        failure: state.failure,
        message: state.message,
        blockedReason: reason,
        guestName: name,
      );
    }
  }

  bool _hasConsoleGrant(ConnectionVerification verification) {
    final permissions = verification.permissions;
    if (target.isNode) {
      return [
        '/nodes/${target.node}',
        '/nodes',
        '/',
      ].any((path) => permissions[path]?.contains('Sys.Console') == true);
    }
    for (final path in ['/vms/${target.id}', '/vms', '/']) {
      if (permissions[path]?.contains('VM.Console') == true) return true;
    }
    return false;
  }

  Future<void> open() async {
    if (!_alive || _opening || state.active) return;
    sync();
    final verification = ref.read(liveConnectionProvider).verification;
    if (verification == null || state.blockedReason != null) return;
    _opening = true;
    final generation = ++_generation;
    _written = 0;
    _set(phase: ConsolePhase.checking, guestName: state.guestName);
    CancelToken? proxyCancel;
    try {
      final token = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!_current(generation, verification)) return;
      proxyCancel = CancelToken();
      final transport = ref.read(proxmoxClientProvider).transport;
      final Object? raw;
      if (target.isNode) {
        if (transport is! NodeShellTransport ||
            token is! TicketAuthentication ||
            token.id != 'root@pam') {
          throw ConsoleProxyParser.unsupported;
        }
        raw = await (transport as NodeShellTransport).nodeShellProxy(
          ServerAddress.parse(verification.activeUrl),
          token,
          verification.certificate,
          proxyCancel,
          node: target.node,
        );
      } else {
        raw = await transport.consoleProxy(
          ServerAddress.parse(verification.activeUrl),
          token,
          verification.certificate,
          proxyCancel,
          kind: target.kind,
          node: target.node,
          guestId: target.id,
          mode: target.mode == ConsoleMode.graphical
              ? ConsoleProxyMode.graphical
              : ConsoleProxyMode.terminal,
        );
      }
      if (!_current(generation, verification)) return;
      final proxy = ConsoleProxyParser.parse(
        raw,
        graphical: target.mode == ConsoleMode.graphical,
      );
      if (target.isNode && proxy.user != 'root@pam') {
        throw ConsoleProxyParser.invalid;
      }
      _set(phase: ConsolePhase.connecting, guestName: state.guestName);
      final uri = target.isNode
          ? Uri(
              scheme: 'wss',
              host: Uri.parse(verification.activeUrl).host,
              port: Uri.parse(verification.activeUrl).port,
              path:
                  '/api2/json/nodes/${Uri.encodeComponent(target.node)}/vncwebsocket',
              queryParameters: {
                'port': '${proxy.port}',
                'vncticket': proxy.ticket,
              },
            )
          : ConsoleProxyParser.socketUri(
              server: Uri.parse(verification.activeUrl),
              kind: target.kind,
              node: target.node,
              guestId: target.id,
              ticket: proxy,
            );
      final socket = await ref
          .read(consoleSocketFactoryProvider)
          .open(
            uri: uri,
            certificate: verification.certificate,
            // The scoped vncticket authorizes this socket. The connection's own
            // headers are added so a ticket-authenticated profile also works.
            headers: {
              ...token.headersFor('GET'),
              'Origin': verification.activeUrl,
            },
          );
      if (!_current(generation, verification)) {
        await socket.close();
        return;
      }
      _socket = socket;
      if (target.mode == ConsoleMode.terminal) {
        // termproxy reads the documented "<identity>:<ticket>\n" login from the
        // socket *before* it answers with its own OK frame, so the login is the
        // first thing sent once the channel is open. Waiting for OK first would
        // trade nothing for a stalled session: the server gives up on the
        // missing login, closes the channel, and the console stays blank.
        final user = proxy.user;
        if (user == null) {
          await socket.close();
          throw ConsoleProxyParser.invalid;
        }
        socket.send(ConsoleFraming.login(user, proxy.ticket));
      }
      final connected = Completer<void>();
      final handshakeBytes = <int>[];
      if (target.mode == ConsoleMode.graphical) {
        // The VM display speaks RFB over this same byte channel. It never gets
        // the terminal login handshake, and a refused frame never becomes a
        // session.
        _rfb = RfbClient(
          password: proxy.password,
          outgoing: (bytes) => _socket?.send(bytes),
          ready: () {
            if (_alive && generation == _generation) {
              framebufferRevision.value++;
              if (!connected.isCompleted) connected.complete();
            }
          },
          failed: (failure) {
            if (!_alive || generation != _generation) return;
            if (!connected.isCompleted) {
              connected.completeError(failure);
            } else {
              _ended(generation, failure.message);
            }
          },
          updated: () {
            if (_alive && generation == _generation) {
              framebufferRevision.value++;
            }
          },
        );
      }
      _subscription = socket.incoming.listen(
        (frame) {
          if (!_current(generation, verification)) return;
          final rfb = _rfb;
          if (rfb != null) {
            rfb.write(frame);
            return;
          }
          if (!connected.isCompleted) {
            handshakeBytes.addAll(frame);
            if (handshakeBytes.length < 2) return;
            final handshake = ConsoleFraming.handshake(
              Uint8List.fromList(handshakeBytes),
            );
            handshakeBytes.clear();
            if (!handshake.connected) {
              if (!connected.isCompleted) {
                connected.completeError(ConsoleProxyParser.unsupported);
              }
              return;
            }
            if (!connected.isCompleted) connected.complete();
            if (handshake.rest.isNotEmpty) _emit(handshake.rest, generation);
            _startSession(generation);
            return;
          }
          _emit(frame, generation);
        },
        onError: (Object _) =>
            _ended(generation, 'The console connection was interrupted.'),
        onDone: () =>
            _ended(generation, 'The console session ended on the server.'),
        cancelOnError: true,
      );
      unawaited(
        socket.done.then((failure) {
          if (failure == null) return;
          _ended(generation, failure.message);
        }),
      );
      await connected.future.timeout(
        const Duration(seconds: 15),
        onTimeout: () {
          throw ConnectionFailure(
            ConnectionProblem.response,
            target.mode == ConsoleMode.graphical
                ? 'The VM display did not start in time. It may be disabled for this VM or blocked by your sign-in.'
                : 'The console did not confirm the session. It may be disabled for this guest or blocked by your sign-in.',
          );
        },
      );
      if (_rfb != null &&
          _current(generation, verification) &&
          state.phase == ConsolePhase.connecting) {
        _set(phase: ConsolePhase.connected, guestName: state.guestName);
      }
    } on ConnectionFailure catch (error) {
      if (!_current(generation, verification)) return;
      _generation++;
      _teardown();
      _set(
        phase: error.problem == ConnectionProblem.unsupported
            ? ConsolePhase.unavailable
            : error.problem == ConnectionProblem.cancelled
            ? ConsolePhase.idle
            : ConsolePhase.failed,
        failure: error,
        guestName: state.guestName,
      );
      if ({
        ConnectionProblem.unreachable,
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
      }.contains(error.problem)) {
        ref
            .read(liveConnectionProvider.notifier)
            .reportReadFailure(verification, error);
      }
    } catch (_) {
      if (_current(generation, verification)) {
        _generation++;
        _teardown();
        _set(
          phase: ConsolePhase.failed,
          failure: ConsoleProxyParser.invalid,
          guestName: state.guestName,
        );
      }
    } finally {
      _opening = false;
      if (_alive && state.phase == ConsolePhase.checking && _socket == null) {
        _set(phase: ConsolePhase.idle, guestName: state.guestName);
      }
    }
  }

  /// The server's OK frame: the login has been accepted and the terminal is
  /// live. The login itself was already sent when the channel opened.
  void _startSession(int generation) {
    if (!_alive || generation != _generation || _socket == null) return;
    _keepAlive?.cancel();
    _keepAlive = Timer.periodic(keepAliveEvery, (_) {
      final current = ref.read(liveConnectionProvider).verification;
      if (current == null ||
          !_current(generation, current) ||
          target.mode != ConsoleMode.terminal) {
        return;
      }
      _socket?.send(ConsoleFraming.keepAlive);
    });
    _set(phase: ConsolePhase.connected, guestName: state.guestName);
  }

  void _emit(Uint8List frame, int generation) {
    if (!_alive || generation != _generation) return;
    _written += frame.length;
    if (_written > outputCeilingBytes) {
      _generation++;
      _teardown();
      _set(
        phase: ConsolePhase.ended,
        message:
            'This console produced more output than Proxmie keeps in one session, so it was closed. Open it again for a fresh session.',
        guestName: state.guestName,
      );
      return;
    }
    if (!_output.isClosed) _output.add(frame);
  }

  void _ended(int generation, String message) {
    if (!_alive || generation != _generation) return;
    _generation++;
    _teardown();
    _set(
      phase: ConsolePhase.ended,
      message: message,
      guestName: state.guestName,
    );
  }

  bool _current(int generation, ConnectionVerification verification) =>
      _alive &&
      generation == _generation &&
      _ownerMatches() &&
      identical(ref.read(liveConnectionProvider).verification, verification);

  bool _ownerMatches() {
    final saved = ref.read(liveConnectionProvider).saved;
    if (saved == null) return false;
    final profile = ref.read(companionProvider).activeProfile;
    return profile?.id == target.connectionId &&
        saved.id == target.connectionId;
  }

  /// Explicit user input only. Nothing is ever sent automatically.
  void sendText(String text) {
    submitText(text);
  }

  bool submitText(String text) {
    if (!_alive || target.mode != ConsoleMode.terminal || !_ownerMatches()) {
      return false;
    }
    if (state.phase != ConsolePhase.connected ||
        text.isEmpty ||
        _socket == null) {
      return false;
    }
    _socket?.send(ConsoleFraming.input(text));
    return true;
  }

  /// Explicit pointer input for a VM display. It is refused unless that
  /// display is connected, and Proxmie never moves the remote pointer itself.
  void sendPointer({required int x, required int y, required int buttons}) {
    if (!_alive || target.mode != ConsoleMode.graphical) return;
    if (state.phase != ConsolePhase.connected) return;
    _rfb?.pointer(x: x, y: y, buttons: buttons);
  }

  void sendKey({required int keysym, required bool down}) {
    if (!_alive || target.mode != ConsoleMode.graphical) return;
    if (state.phase != ConsolePhase.connected) return;
    _rfb?.key(keysym: keysym, down: down);
  }

  void sendScroll({required bool up, int notches = 1}) {
    if (!_alive || target.mode != ConsoleMode.graphical) return;
    if (state.phase != ConsolePhase.connected) return;
    _rfb?.scroll(up: up, notches: notches);
  }

  /// Reviewed text, sent as individual key presses. Characters this build
  /// cannot map are skipped rather than guessed at.
  void sendCharacterKeys(String text) {
    if (!_alive || target.mode != ConsoleMode.graphical) return;
    if (state.phase != ConsolePhase.connected || text.isEmpty) return;
    for (final unit in text.codeUnits) {
      final keysym = RfbKeys.keysymForCharacter(unit);
      if (keysym == null) continue;
      _rfb?.key(keysym: keysym, down: true);
      _rfb?.key(keysym: keysym, down: false);
    }
  }

  void resize(int columns, int rows) {
    if (!_alive || state.phase != ConsolePhase.connected) return;
    if (target.mode != ConsoleMode.terminal) return;
    if (columns < 1 || rows < 1 || columns > 1000 || rows > 1000) return;
    _socket?.send(ConsoleFraming.resize(columns, rows));
  }

  void close() {
    if (!_alive) return;
    if (!state.active) return;
    _generation++;
    _teardown();
    _set(
      phase: ConsolePhase.ended,
      message: 'You closed this console. Open it again for a new session.',
      guestName: state.guestName,
    );
  }
}
