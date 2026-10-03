import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../connections/helpers.dart';

void main() {
  late ProviderContainer container;
  late MemoryConnectionStore store;
  late FixtureTransport transport;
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

  test(
    'UI context follows secure restoration, disconnect and removal',
    () async {
      expect(container.read(companionProvider).profiles, isEmpty);
      store.saved = fixtureConnection();
      store.token = fixtureToken();
      final controller = container.read(liveConnectionProvider.notifier);
      await controller.restore();
      var session = container.read(companionProvider);
      expect(session.activeId, store.saved!.id);
      expect(session.profiles, hasLength(1));
      expect(session.activeProfile!.primary.url, store.saved!.primary.url);
      expect(
        session.activeProfile!.localBackup!.url,
        store.saved!.localBackup!.url,
      );
      await controller.disconnect();
      expect(container.read(companionProvider).activeId, store.saved!.id);
      expect(container.read(liveConnectionProvider).connected, isFalse);
      await controller.remove();
      session = container.read(companionProvider);
      expect(session.activeProfile, isNull);
      expect(session.profiles, isEmpty);
      expect(store.saved, isNull);
      expect(store.token, isNull);
    },
  );

  test(
    'replacement metadata becomes the only profile without independent selection',
    () async {
      store.saved = fixtureConnection(autoConnect: false);
      final controller = container.read(liveConnectionProvider.notifier);
      await controller.restore();
      final first = container.read(companionProvider).activeProfile!;
      store.saved = SavedConnection(
        id: 'server-${List.filled(32, 'b').join()}',
        name: 'Replacement',
        primary: first.primary,
        kind: first.kind,
        tokenId: fixtureToken().id,
        primaryFingerprint: fixturePin,
        autoConnect: false,
      );
      await controller.restore();
      final session = container.read(companionProvider);
      expect(session.profiles, hasLength(1));
      expect(session.activeId, store.saved!.id);
      expect(session.activeId, isNot(first.id));
      expect(session.activeProfile!.name, 'Replacement');
      expect(session.activeProfile!.localBackup, isNull);
      expect(store.tokenReads, 0);
      expect(transport.reads, isEmpty);
    },
  );

  test(
    'unsupported platforms do not create or expose a server profile',
    () async {
      container.dispose();
      store.saved = fixtureConnection();
      container = ProviderContainer(
        overrides: [
          liveConnectionsSupportedProvider.overrideWithValue(false),
          connectionStoreProvider.overrideWithValue(store),
          proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        ],
      );
      container.read(companionProvider);
      await Future<void>.delayed(Duration.zero);
      expect(container.read(companionProvider).profiles, isEmpty);
      expect(container.read(liveConnectionProvider).connected, isFalse);
      expect(store.tokenReads, 0);
      expect(transport.reads, isEmpty);
    },
  );
}
