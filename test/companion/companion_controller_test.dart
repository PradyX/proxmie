import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';

void main() {
  late ProviderContainer container;
  late CompanionController controller;
  setUp(() {
    container = ProviderContainer();
    controller = container.read(companionProvider.notifier);
  });
  tearDown(() => container.dispose());

  test(
    'primary and optional backup are one profile; edit and remove preserve identity',
    () {
      controller.openSample();
      final id = container.read(companionProvider).activeId!;
      controller.save(
        id: id,
        name: 'Renamed',
        primary: ServerAddress.parse('pve.local:8006'),
        kind: AddressKind.other,
      );
      final session = container.read(companionProvider);
      expect(session.profiles, hasLength(1));
      expect(session.activeProfile!.name, 'Renamed');
      expect(session.activeProfile!.id, id);
      expect(session.activeProfile!.localBackup, isNull);
      controller.remove(id);
      expect(container.read(companionProvider).activeProfile, isNull);
      expect(container.read(inventoryProvider), isNull);
    },
  );
  test(
    'connection scenarios are isolated, and no backup cannot pretend to connect locally',
    () {
      controller.openSample();
      final first = container.read(companionProvider).activeId!;
      controller.preview(DemoScenario.authenticationFailed);
      controller.save(
        name: 'Second',
        primary: ServerAddress.parse('10.1.1.2'),
        kind: AddressKind.local,
      );
      final second = container.read(companionProvider).activeId!;
      expect(
        container.read(companionProvider).scenario,
        DemoScenario.connected,
      );
      controller.preview(DemoScenario.localConnected);
      expect(
        container.read(companionProvider).scenario,
        DemoScenario.primaryUnavailable,
      );
      controller.select(first);
      expect(
        container.read(companionProvider).scenario,
        DemoScenario.authenticationFailed,
      );
      controller.remove(first);
      expect(container.read(companionProvider).activeId, second);
      expect(
        container.read(companionProvider).scenarios.containsKey(first),
        isFalse,
      );
    },
  );
  test(
    'switching connections cancels an obsolete simulated fallback result',
    () async {
      controller.openSample();
      final pending = controller.tryLocalBackup();
      expect(
        container.read(companionProvider).scenario,
        DemoScenario.tryingLocal,
      );
      controller.save(
        name: 'Other',
        primary: ServerAddress.parse('10.1.1.2'),
        kind: AddressKind.local,
      );
      controller.preview(DemoScenario.permissionDenied);
      await pending;
      expect(
        container.read(companionProvider).scenario,
        DemoScenario.permissionDenied,
      );
    },
  );
}
