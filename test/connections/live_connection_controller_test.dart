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
  setUp(() {
    store = MemoryConnectionStore();
    transport = FixtureTransport();
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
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
    'restores, verifies, disconnects persistently and removes only the owned connection',
    () async {
      store.saved = fixtureConnection();
      store.token = fixtureToken();
      await boot();
      expect(container.read(liveConnectionProvider).connected, isTrue);
      expect(container.read(inventoryProvider), isNull);
      expect(container.read(companionProvider).activeProfile!.isDemo, isFalse);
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
  test(
    'an obsolete read cannot reconnect after disconnect or enter demo inventory',
    () async {
      store.saved = fixtureConnection(autoConnect: false);
      await boot();
      transport.pending = Completer();
      final running = container
          .read(liveConnectionProvider.notifier)
          .reconnect();
      await Future<void>.delayed(Duration.zero);
      container.read(companionProvider.notifier).openSample();
      transport.pending!.complete(fixtureResponse());
      await running;
      expect(container.read(liveConnectionProvider).connected, isFalse);
      expect(container.read(companionProvider).activeProfile!.isDemo, isTrue);
      expect(container.read(inventoryProvider)!.guests, isNotEmpty);
    },
  );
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
            token: fixtureToken(),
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
