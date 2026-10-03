import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'helpers.dart';

void main() {
  late MemoryConnectionStore store;
  late FixtureTransport transport;
  late ProviderContainer container;
  late DateTime now;
  setUp(() {
    now = DateTime.now();
    store = MemoryConnectionStore();
    transport = FixtureTransport();
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionClockProvider.overrideWithValue(() => now),
        connectionStoreProvider.overrideWithValue(store),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
      ],
    );
  });
  tearDown(() => container.dispose());
  Future<void> boot() async {
    container.read(companionProvider);
    container.read(liveConnectionProvider);
    await Future<void>.delayed(Duration.zero);
  }

  test(
    'password restoration caches session and credential, renewing concurrent requests once',
    () async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      transport.session = fixtureTicket(fixturePassword().id, now);
      await boot();
      final controller = container.read(liveConnectionProvider.notifier);
      final verification = container.read(liveConnectionProvider).verification!;
      expect(transport.logins, 1);
      final session = await controller.authenticationForRead(verification);
      expect(session, isA<TicketAuthentication>());
      expect(
        await controller.authenticationForRequest(verification),
        same(session),
      );
      expect(store.tokenReads, 1);
      now = now.add(const Duration(hours: 2));
      transport.pendingLogin = Completer<TicketAuthentication>();
      final first = controller.authenticationForRead(verification);
      final second = controller.authenticationForRequest(verification);
      await Future<void>.delayed(Duration.zero);
      expect(transport.logins, 2);
      final renewed = fixtureTicket(fixturePassword().id, now);
      transport.pendingLogin!.complete(renewed);
      expect(await first, same(renewed));
      expect(await second, same(renewed));
      expect(store.tokenReads, 1);
      expect(
        await controller.authenticationForRead(verification),
        same(renewed),
      );
      expect(transport.logins, 2);
    },
  );
  test(
    'late password renewal cannot survive disconnect or lend a ticket to a new sign-in',
    () async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      await boot();
      final controller = container.read(liveConnectionProvider.notifier);
      final verification = container.read(liveConnectionProvider).verification!;
      now = now.add(const Duration(hours: 2));
      transport.pendingLogin = Completer<TicketAuthentication>();
      final renewal = controller.authenticationForRead(verification);
      final assertion = expectLater(
        renewal,
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.cancelled,
          ),
        ),
      );
      await Future<void>.delayed(Duration.zero);
      await controller.disconnect();
      transport.pendingLogin!.complete(fixtureTicket());
      await assertion;
      transport.pendingLogin = null;
      final token = fixtureToken();
      expect(
        await controller.connectAndSave(
          name: 'Test',
          primary: fixtureConnection().primary,
          kind: fixtureConnection().kind,
          credential: token,
        ),
        true,
      );
      await expectLater(
        controller.authenticationForRead(verification),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        await controller.authenticationForRead(
          container.read(liveConnectionProvider).verification!,
        ),
        same(token),
      );
    },
  );
  test(
    '2FA or rejected renewal invalidates connection without switching routes',
    () async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      await boot();
      final controller = container.read(liveConnectionProvider.notifier);
      final verification = container.read(liveConnectionProvider).verification!;
      now = now.add(const Duration(hours: 2));
      transport.loginFailure = const ConnectionFailure(
        ConnectionProblem.authentication,
        'Synthetic 2FA requirement.',
      );
      await expectLater(
        controller.authenticationForRequest(verification),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(container.read(liveConnectionProvider).connected, false);
      expect(transport.loginAddresses, [
        store.saved!.primary.url,
        store.saved!.primary.url,
      ]);
      expect(store.token, isA<PasswordCredential>());
    },
  );
  test(
    'password fallback sends credentials only to the verified matching route',
    () async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      transport.primaryFailure = ConnectionProblem.unreachable;
      await boot();
      expect(
        container.read(liveConnectionProvider).verification!.activeUrl,
        store.saved!.localBackup!.url,
      );
      expect(transport.loginAddresses, [store.saved!.localBackup!.url]);
      transport.primaryFailure = ConnectionProblem.certificateChanged;
      await container.read(liveConnectionProvider.notifier).reconnect();
      expect(transport.logins, 1);
      expect(container.read(liveConnectionProvider).connected, false);
    },
  );
  test(
    'restores, verifies, disconnects persistently and removes only the owned connection',
    () async {
      store.saved = fixtureConnection();
      store.token = fixtureToken();
      await boot();
      expect(container.read(liveConnectionProvider).connected, isTrue);
      expect(
        container.read(companionProvider).activeProfile!.id,
        store.saved!.id,
      );
      final controller = container.read(liveConnectionProvider.notifier);
      await controller.disconnect();
      expect(store.saved!.autoConnect, isFalse);
      await controller.restore();
      expect(
        container.read(liveConnectionProvider).phase,
        LivePhase.disconnected,
      );
      await controller.remove();
      expect(store.saved, isNull);
      expect(store.token, isNull);
      expect(container.read(companionProvider).activeProfile, isNull);
    },
  );
  test('only unreachable primary failures use the verified fallback', () async {
    store.saved = fixtureConnection();
    await boot();
    final controller = container.read(liveConnectionProvider.notifier);
    for (final problem in [
      ConnectionProblem.authentication,
      ConnectionProblem.permission,
      ConnectionProblem.certificateChanged,
    ]) {
      transport.inspections.clear();
      transport.primaryFailure = problem;
      await controller.reconnect();
      expect(container.read(liveConnectionProvider).connected, isFalse);
      expect(transport.inspections, [store.saved!.primary.url]);
    }
    transport.primaryFailure = ConnectionProblem.unreachable;
    await controller.reconnect();
    expect(
      container.read(liveConnectionProvider).verification!.activeUrl,
      store.saved!.localBackup!.url,
    );
  });
  test('unverified or unavailable backup cannot pretend to connect', () async {
    store.saved = fixtureConnection(backupVerified: false);
    transport.primaryFailure = ConnectionProblem.unreachable;
    await boot();
    expect(transport.inspections, [store.saved!.primary.url]);
    expect(container.read(liveConnectionProvider).connected, isFalse);
    store.saved = fixtureConnection();
    transport.backupFailure = ConnectionProblem.unreachable;
    await container.read(liveConnectionProvider.notifier).restore();
    expect(container.read(liveConnectionProvider).connected, isFalse);
  });
  test('an obsolete read cannot reconnect after disconnect', () async {
    store.saved = fixtureConnection(autoConnect: false);
    await boot();
    transport.pending = Completer();
    final running = container.read(liveConnectionProvider.notifier).reconnect();
    await Future<void>.delayed(Duration.zero);
    await container.read(liveConnectionProvider.notifier).disconnect();
    transport.pending!.complete(fixtureResponse());
    await running;
    expect(container.read(liveConnectionProvider).connected, isFalse);
    expect(
      container.read(companionProvider).activeProfile!.id,
      store.saved!.id,
    );
    expect(store.saved!.autoConnect, isFalse);
  });
  test('an obsolete check cannot release a newer secure write lock', () async {
    store.saved = fixtureConnection(autoConnect: false);
    await boot();
    final controller = container.read(liveConnectionProvider.notifier);
    final oldReply = Completer<Map<String, dynamic>>();
    transport.pending = oldReply;
    final obsolete = controller.reconnect();
    await Future<void>.delayed(Duration.zero);
    transport.pending = null;
    store.pendingMetadata = Completer<void>();
    final current = controller.reconnect();
    await Future<void>.delayed(Duration.zero);
    expect(store.metadataWrites, 1);
    oldReply.complete(fixtureResponse());
    await obsolete;
    controller.pause();
    await controller.disconnect();
    expect(container.read(liveConnectionProvider).phase, LivePhase.connecting);
    expect(store.metadataWrites, 1);
    store.pendingMetadata!.complete();
    await current;
    expect(container.read(liveConnectionProvider).connected, isTrue);
    expect(store.saved!.autoConnect, isTrue);
  });
  test(
    'failed secure saving never reports a connected or saved draft',
    () async {
      await boot();
      store.failSave = true;
      final profile = fixtureConnection();
      final success = await container
          .read(liveConnectionProvider.notifier)
          .connectAndSave(
            name: profile.name,
            primary: profile.primary,
            kind: profile.kind,
            credential: fixtureToken(),
          );
      expect(success, isFalse);
      expect(store.saved, isNull);
      expect(container.read(liveConnectionProvider).connected, isFalse);
      expect(
        container.read(liveConnectionProvider).failure!.problem,
        ConnectionProblem.storage,
      );
    },
  );
  test(
    'permission propagation zero is a granted privilege; malformed replies stay safe',
    () async {
      await boot();
      final profile = fixtureConnection();
      final client = ProxmoxClient(transport);
      final verified = await client.verify(
        profile.primary,
        fixtureToken(),
        CancelToken(),
      );
      expect(verified.permissions['/vms/100'], contains('VM.Audit'));
      transport.response = {
        'version': {'version': fixtureToken().secretForStorage},
        'permissions': [],
      };
      await expectLater(
        client.verify(profile.primary, fixtureToken(), CancelToken()),
        throwsA(
          isA<ConnectionFailure>().having(
            (error) =>
                error.toString().contains(fixtureToken().secretForStorage),
            'redaction',
            isFalse,
          ),
        ),
      );
      expect(fixtureToken().toString(), 'ApiToken(redacted)');
    },
  );
}
