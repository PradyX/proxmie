import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/console/data/console_socket.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/console/domain/rfb.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';

class ScriptedSocket implements ConsoleSocket {
  final _incoming = StreamController<Uint8List>();
  final _done = Completer<ConnectionFailure?>();
  final sent = <Uint8List>[];
  bool closed = false;
  @override
  Stream<Uint8List> get incoming => _incoming.stream;
  @override
  Future<ConnectionFailure?> get done => _done.future;
  @override
  void send(List<int> bytes) {
    if (closed) return;
    sent.add(Uint8List.fromList(bytes));
  }

  void push(List<int> bytes) {
    if (!_incoming.isClosed) _incoming.add(Uint8List.fromList(bytes));
  }

  void end() {
    if (!_done.isCompleted) _done.complete(null);
    if (!_incoming.isClosed) _incoming.close();
  }

  @override
  Future<void> close() async {
    closed = true;
    end();
  }
}

class ScriptedSocketFactory implements ConsoleSocketFactory {
  ScriptedSocket? socket;
  Uri? uri;
  Map<String, String>? headers;
  CertificateDetails? certificate;
  ConnectionFailure? failOpen;
  int opens = 0;
  @override
  Future<ConsoleSocket> open({
    required Uri uri,
    required CertificateDetails certificate,
    required Map<String, String> headers,
  }) async {
    opens++;
    this.uri = uri;
    this.certificate = certificate;
    this.headers = headers;
    if (failOpen != null) throw failOpen!;
    return socket ??= ScriptedSocket();
  }
}

class ConsoleFixtureTransport extends InventoryFixtureTransport {
  ConsoleFixtureTransport() {
    response = {
      'version': {'version': '9.2.3', 'release': '9.2'},
      'permissions': {
        '/': {'Sys.Audit': 1, 'VM.Audit': 1},
        '/vms/100': {'VM.Console': 0},
        '/vms/101': {'VM.Console': 0},
      },
    };
  }
  bool running = true;
  ConsoleProxyMode? lastMode;

  @override
  Future<Object?> resources(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) {
    data = resourceFixture()
        .map(
          (row) => row['id'] == 'lxc/101'
              ? {...row, 'status': running ? 'running' : 'stopped'}
              : row,
        )
        .toList();
    return super.resources(address, token, certificate, cancellation);
  }
  int proxies = 0;
  @override
  Future<Object?> consoleProxy(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required int guestId,
    required ConsoleProxyMode mode,
  }) async {
    proxies++;
    lastMode = mode;
    return const {
      'ticket': 'PVEVNC:fixture-ticket',
      'port': 5900,
      'user': 'fixture@pve!companion',
      'password': 'fixture-vnc-password',
    };
  }
}

void main() {
  late ProviderContainer container;
  late ConsoleFixtureTransport transport;
  late ScriptedSocketFactory sockets;
  late ConsoleTarget target;
  ConsoleController getController() =>
      container.read(consoleSessionProvider(target).notifier);
  ConsoleState getState() => container.read(consoleSessionProvider(target));

  Future<void> boot(
    WidgetTester tester, {
    GuestKind kind = GuestKind.container,
    int id = 101,
    ConsoleMode mode = ConsoleMode.terminal,
  }) async {
    transport = ConsoleFixtureTransport();
    sockets = ScriptedSocketFactory();
    target = ConsoleTarget(
      fixtureConnection().id,
      'alpha',
      kind,
      id,
      mode,
    );
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()
            ..saved = fixtureConnection()
            ..token = fixtureToken(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        consoleSocketFactoryProvider.overrideWithValue(sockets),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
        inventoryRefreshPolicyProvider.overrideWithValue(
          const RefreshPolicy(
            interval: Duration(seconds: 30),
            freshFor: Duration(days: 1),
          ),
        ),
      ],
    );
    await container.read(liveConnectionProvider.notifier).restore();
    container.read(companionProvider);
    container.read(liveInventoryProvider);
    // autoDispose: hold the session so reads do not recreate it mid-test.
    container.listen(consoleSessionProvider(target), (_, _) {});
    container
        .read(liveInventoryProvider.notifier)
        .setMonitoring(Object(), true);
    await tester.pump();
    await tester.pump();
    expect(container.read(liveConnectionProvider).connected, true);
  }

  void check(
    String name,
    Future<void> Function(WidgetTester) body, {
    GuestKind kind = GuestKind.container,
    int id = 101,
    ConsoleMode mode = ConsoleMode.terminal,
  }) => testWidgets(name, (tester) async {
    try {
      await boot(tester, kind: kind, id: id, mode: mode);
      await body(tester);
    } finally {
      container.dispose();
      await tester.pump();
    }
  });

  /// Starts an open and answers the handshake, so a test never awaits a
  /// session that has not been given its first frame yet.
  Future<void> start(
    WidgetTester tester, {
    List<int> first = const [0x4f, 0x4b],
  }) async {
    final opening = getController().open();
    await tester.pump();
    await tester.pump();
    sockets.socket!.push(first);
    await tester.pump();
    await opening;
    await tester.pump();
  }

  check('a stopped guest refuses to open a console and never starts it', (
    tester,
  ) async {
    transport.running = false;
    await container.read(liveInventoryProvider.notifier).refresh();
    await tester.pump();
    expect(getState().canOpen, false);
    expect(getState().blockedReason, contains('not running'));
    await getController().open();
    await tester.pump();
    expect(transport.proxies, 0);
    expect(sockets.opens, 0);
  });

  check('a refused first frame never becomes a session and reports honestly', (
    tester,
  ) async {
    await start(tester, first: utf8.encode('DENIED'));
    expect(getState().phase, ConsolePhase.unavailable);
    expect(sockets.socket!.sent, isEmpty);
    expect(getState().canOpen, true);
  });

  check('input, resize and keepalive use the documented wire framing', (
    tester,
  ) async {
    await start(tester, first: [0x4f, 0x4b, 0x68, 0x69]);
    expect(getState().phase, ConsolePhase.connected);
    expect(sockets.socket!.sent.single, utf8.encode('fixture@pve!companion:PVEVNC:fixture-ticket\n'));

    getController().sendText('ls\n');
    getController().resize(120, 40);
    expect(sockets.socket!.sent[1], utf8.encode('0:3:ls\n'));
    expect(sockets.socket!.sent[2], utf8.encode('1:120:40:'));

    // Nothing is sent automatically before a session exists.
    getController().close();
    await tester.pump();
    expect(getState().phase, ConsolePhase.ended);
    final sent = sockets.socket!.sent.length;
    getController().sendText('whoami\n');
    getController().resize(80, 24);
    expect(sockets.socket!.sent, hasLength(sent));
    expect(sockets.socket!.closed, true);
  });

  check('the proxy is bound to this guest, node and pinned certificate', (
    tester,
  ) async {
    await start(tester);
    expect(transport.proxies, 1);
    expect(sockets.uri!.path, '/api2/json/nodes/alpha/lxc/101/vncwebsocket');
    expect(sockets.uri!.queryParameters['vncticket'], 'PVEVNC:fixture-ticket');
    expect(sockets.uri!.queryParameters['port'], '5900');
    expect(sockets.certificate!.fingerprint, fixturePin);
  });

  check('a connection change ends the session and a new open is required', (
    tester,
  ) async {
    await start(tester);
    expect(getState().phase, ConsolePhase.connected);
    await container.read(liveConnectionProvider.notifier).disconnect();
    await tester.pump();
    expect(getState().active, false);
    expect(sockets.socket!.closed, true);
    final opens = sockets.opens;
    await tester.pump(const Duration(seconds: 2));
    expect(sockets.opens, opens);
    // One proxy request for one explicit open; an ended session never asks again.
    expect(transport.proxies, 1);
  });

  /// Answers the RFB handshake a running VM's display sends.
  Future<void> startGraphical(WidgetTester tester) async {
    final opening = getController().open();
    await tester.pump();
    await tester.pump();
    sockets.socket!.push(utf8.encode('RFB 003.008\n'));
    sockets.socket!.push([1, 2]);
    sockets.socket!.push(List.filled(16, 0));
    sockets.socket!.push([0, 0, 0, 0]);
    sockets.socket!.push(
      Uint8List.fromList([
        0, 2, 0, 2, // A 2x2 display.
        32, 24, 0, 1, 0, 255, 0, 255, 0, 255, 0, 8, 16, 0, 0, 0,
        0, 0, 0, 0, // Empty display name.
      ]),
    );
    await tester.pump();
    await opening;
    await tester.pump();
  }

  check(
    'a VM display negotiates RFB and never sends the terminal login',
    (tester) async {
      await startGraphical(tester);
      expect(getState().phase, ConsolePhase.connected);
      expect(transport.lastMode, ConsoleProxyMode.graphical);
      final sent = sockets.socket!.sent;
      expect(utf8.decode(sent.first), 'RFB 003.008\n');
      expect(sent[1], [2]);
      expect(sent[2], hasLength(16));
      expect(sent[3], [1]); // ClientInit
      expect(
        sent.any(
          (frame) => utf8
              .decode(frame, allowMalformed: true)
              .contains('fixture@pve'),
        ),
        false,
      );
      // The client asked only for Raw/DesktopSize and the whole screen.
      expect(sent.last, [3, 0, 0, 0, 0, 0, 0, 2, 0, 2]);
      expect(getController().framebuffer!.width, 2);
    },
    kind: GuestKind.vm,
    id: 100,
    mode: ConsoleMode.graphical,
  );

  check(
    'VM display input is refused before connecting and uses RFB framing after',
    (tester) async {
      getController().sendPointer(x: 1, y: 1, buttons: 1);
      await tester.pump();
      expect(sockets.socket, isNull);
      await startGraphical(tester);
      sockets.socket!.sent.clear();
      getController().sendPointer(x: 1, y: 0, buttons: 1);
      getController().sendKey(keysym: RfbKeys.enter, down: true);
      getController().sendCharacterKeys('Hi!');
      expect(sockets.socket!.sent[0], [5, 1, 0, 1, 0, 0]);
      expect(sockets.socket!.sent[1], [4, 1, 0, 0, 0, 0, 0xff, 0x0d]);
      // 'H', 'i' and '!' become key presses, each with its release.
      expect(sockets.socket!.sent, hasLength(8));
    },
    kind: GuestKind.vm,
    id: 100,
    mode: ConsoleMode.graphical,
  );

  check(
    'a VM display that refuses RFB security reports honestly',
    (tester) async {
      final opening = getController().open();
      await tester.pump();
      await tester.pump();
      sockets.socket!.push(utf8.encode('RFB 003.008\n'));
      sockets.socket!.push([1, 19]);
      await tester.pump();
      await opening;
      await tester.pump();
      expect(getState().phase, ConsolePhase.unavailable);
      expect(getState().failure!.problem, ConnectionProblem.unsupported);
      expect(sockets.socket!.closed, true);
    },
    kind: GuestKind.vm,
    id: 100,
    mode: ConsoleMode.graphical,
  );
}
