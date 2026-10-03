import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';

void main() {
  late ProviderContainer container;
  late InventoryFixtureTransport transport;
  late MemoryConnectionStore store;
  late LiveInventoryController controller;
  final owner = Object();
  Future<void> boot(WidgetTester tester) async {
    store = MemoryConnectionStore()..saved = fixtureConnection();
    transport = InventoryFixtureTransport();
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(store),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
        inventoryRefreshPolicyProvider.overrideWithValue(
          const RefreshPolicy(
            interval: Duration(seconds: 1),
            freshFor: Duration(seconds: 3),
            maxBackoff: Duration(seconds: 8),
          ),
        ),
      ],
    );
    container.read(companionProvider);
    controller = container.read(liveInventoryProvider.notifier);
    await tester.pump();
    controller.setMonitoring(owner, true);
    await tester.pump();
    expect(container.read(liveInventoryProvider).fresh, isTrue);
  }

  void inventoryTest(
    String description,
    Future<void> Function(WidgetTester) body,
  ) {
    testWidgets(description, (tester) async {
      try {
        await body(tester);
      } finally {
        container.dispose();
        await tester.pump();
      }
    });
  }

  inventoryTest(
    'polling reuses only the verified session token and disconnect forgets it',
    (tester) async {
      await boot(tester);
      expect(store.tokenReads, 1);
      final verification = container.read(liveConnectionProvider).verification!;
      await controller.refresh();
      await tester.pump(const Duration(seconds: 1));
      expect(store.tokenReads, 1);
      await container.read(liveConnectionProvider.notifier).disconnect();
      await expectLater(
        container
            .read(liveConnectionProvider.notifier)
            .authenticationForRead(verification),
        throwsA(isA<ConnectionFailure>()),
      );
      await controller.refresh(reconnect: true);
      expect(store.tokenReads, 2);
      expect(container.read(liveInventoryProvider).fresh, isTrue);
    },
  );
  inventoryTest('one shared read, timestamp, manual refresh and pause/resume', (
    tester,
  ) async {
    await boot(tester);
    expect(transport.resourceReads, hasLength(1));
    final first = container.read(liveInventoryProvider).snapshot!;
    await tester.pump(const Duration(seconds: 1));
    expect(transport.resourceReads, hasLength(2));
    expect(
      container.read(liveInventoryProvider).snapshot!.checkedAt,
      isNot(first.checkedAt),
    );
    await controller.refresh();
    expect(transport.resourceReads, hasLength(3));
    controller.setMonitoring(owner, false);
    expect(container.read(liveInventoryProvider).fresh, isTrue);
    expect(container.read(liveInventoryProvider).monitoring, isFalse);
    await tester.pump(const Duration(seconds: 10));
    expect(transport.resourceReads, hasLength(3));
    controller.setMonitoring(owner, true);
    await tester.pump();
    expect(transport.resourceReads, hasLength(4));
  });
  inventoryTest(
    'pausing keeps the original expiry and cannot freshen an expired read',
    (tester) async {
      await boot(tester);
      controller.setMonitoring(owner, false);
      await tester.pump(const Duration(seconds: 2));
      expect(container.read(liveInventoryProvider).fresh, isTrue);
      controller.setMonitoring(owner, true);
      // The resume request remains pending beyond the original read's deadline.
      transport.pendingResources = Completer<Object?>();
      await tester.pump();
      controller.setMonitoring(owner, false);
      await tester.pump(const Duration(seconds: 1));
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      expect(container.read(liveInventoryProvider).loading, isFalse);
      final reads = transport.resourceReads.length;
      await tester.pump(const Duration(seconds: 10));
      expect(transport.resourceReads, hasLength(reads));
      controller.setMonitoring(owner, true);
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      transport.pendingResources!.complete(resourceFixture());
      transport.pendingResources = null;
      await tester.pump();
      expect(container.read(liveInventoryProvider).fresh, isTrue);
      expect(transport.maxConcurrent, 1);
    },
  );
  inventoryTest(
    'network failure keeps stale cache, invalidates connected status and recovers via verified backup',
    (tester) async {
      await boot(tester);
      final first = container.read(liveInventoryProvider).snapshot;
      transport.resourceFailure = ConnectionProblem.unreachable;
      await controller.refresh();
      expect(container.read(liveInventoryProvider).snapshot, same(first));
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      expect(container.read(liveConnectionProvider).connected, isFalse);
      transport.resourceFailure = null;
      transport.primaryFailure = ConnectionProblem.unreachable;
      await tester.pump(const Duration(seconds: 1));
      expect(transport.resourceReads, hasLength(2));
      await tester.pump(const Duration(seconds: 1));
      expect(transport.resourceReads.last, store.saved!.localBackup!.url);
      expect(container.read(liveInventoryProvider).fresh, isTrue);
      expect(
        container.read(liveInventoryProvider).snapshot!.sourceUrl,
        store.saved!.localBackup!.url,
      );
      expect(transport.maxConcurrent, 1);
    },
  );
  inventoryTest(
    'auth, certificate and permission errors stop automatic retries without fallback',
    (tester) async {
      await boot(tester);
      for (final problem in [
        ConnectionProblem.permission,
        ConnectionProblem.authentication,
        ConnectionProblem.certificateChanged,
      ]) {
        transport.resourceFailure = problem;
        await controller.refresh(reconnect: true);
        final count = transport.resourceReads.length;
        final checks = transport.inspections.length;
        await tester.pump(const Duration(seconds: 30));
        expect(transport.resourceReads.length, count);
        expect(transport.inspections.length, checks);
        expect(container.read(liveInventoryProvider).fresh, isFalse);
      }
      transport.resourceFailure = null;
      await controller.refresh(reconnect: true);
      expect(container.read(liveInventoryProvider).fresh, isTrue);
    },
  );
  inventoryTest('failed retries back off and never exceed one inventory read', (
    tester,
  ) async {
    await boot(tester);
    transport.resourceFailure = ConnectionProblem.response;
    await controller.refresh();
    expect(transport.resourceReads, hasLength(2));
    await tester.pump(const Duration(seconds: 2));
    expect(transport.resourceReads, hasLength(3));
    await tester.pump(const Duration(seconds: 3));
    expect(transport.resourceReads, hasLength(3));
    await tester.pump(const Duration(seconds: 1));
    expect(transport.resourceReads, hasLength(4));
    await tester.pump(const Duration(seconds: 8));
    expect(transport.resourceReads, hasLength(5));
    expect(transport.maxConcurrent, 1);
  });
  inventoryTest(
    'pending refresh expires and cannot republish after hiding the app',
    (tester) async {
      await boot(tester);
      final first = container.read(liveInventoryProvider).snapshot;
      transport.pendingResources = Completer<Object?>();
      final pending = controller.refresh();
      await tester.pump();
      await controller.refresh();
      expect(transport.resourceReads, hasLength(2));
      await tester.pump(const Duration(seconds: 3));
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      controller.setMonitoring(owner, false);
      expect(transport.cancellations.last.isCancelled, isTrue);
      transport.pendingResources!.complete([]);
      await pending;
      expect(container.read(liveInventoryProvider).snapshot, same(first));
      expect(container.read(liveInventoryProvider).loading, isFalse);
      expect(transport.maxConcurrent, 1);
    },
  );
  inventoryTest(
    'disconnect stops reads, manual recovery resumes, removal clears cache',
    (tester) async {
      await boot(tester);
      await container.read(liveConnectionProvider.notifier).disconnect();
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      await tester.pump(const Duration(seconds: 30));
      expect(transport.resourceReads, hasLength(1));
      await controller.refresh(reconnect: true);
      expect(container.read(liveInventoryProvider).fresh, isTrue);
      await container.read(liveConnectionProvider.notifier).remove();
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      await tester.pump(const Duration(seconds: 30));
      expect(transport.resourceReads, hasLength(2));
    },
  );
  inventoryTest(
    'removing the saved server clears real cache and rejects a late response',
    (tester) async {
      await boot(tester);
      transport.pendingResources = Completer<Object?>();
      final pending = controller.refresh();
      await tester.pump();
      await container.read(liveConnectionProvider.notifier).remove();
      expect(transport.cancellations.last.isCancelled, isTrue);
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      transport.pendingResources!.complete(resourceFixture());
      await pending;
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      expect(container.read(companionProvider).activeProfile, isNull);
    },
  );
  inventoryTest(
    'a replaced connection waits for cancellation and rejects old data with the same VM ID',
    (tester) async {
      await boot(tester);
      final old = store.saved!;
      transport.pendingResources = Completer<Object?>();
      final pending = controller.refresh();
      await tester.pump();
      store.saved = SavedConnection(
        id: 'server-${List.filled(32, 'b').join()}',
        name: 'Second server',
        primary: old.primary,
        kind: old.kind,
        tokenId: old.tokenId,
        primaryFingerprint: old.primaryFingerprint,
      );
      await container.read(liveConnectionProvider.notifier).restore();
      expect(container.read(liveInventoryProvider).snapshot, isNull);
      final completer = transport.pendingResources!;
      transport.pendingResources = null;
      completer.complete([]);
      await pending;
      await tester.pump();
      expect(
        container.read(liveInventoryProvider).snapshot!.connectionId,
        store.saved!.id,
      );
      expect(
        container.read(liveInventoryProvider).snapshot!.guests.first.key,
        startsWith(store.saved!.id),
      );
      expect(transport.maxConcurrent, 1);
    },
  );
  inventoryTest(
    'a verified route change retains ownership and rejects a late primary response',
    (tester) async {
      await boot(tester);
      final first = container.read(liveInventoryProvider).snapshot;
      transport.pendingResources = Completer<Object?>();
      final pending = controller.refresh();
      await tester.pump();
      transport.primaryFailure = ConnectionProblem.unreachable;
      await container.read(liveConnectionProvider.notifier).reconnect();
      expect(transport.cancellations.last.isCancelled, isTrue);
      expect(container.read(liveInventoryProvider).snapshot, same(first));
      expect(container.read(liveInventoryProvider).fresh, isFalse);
      final late = resourceFixture()..first['cpu'] = .99;
      final completer = transport.pendingResources!;
      transport.pendingResources = null;
      completer.complete(late);
      await pending;
      await tester.pump();
      final current = container.read(liveInventoryProvider);
      expect(current.fresh, isTrue);
      expect(current.snapshot!.sourceUrl, store.saved!.localBackup!.url);
      expect(current.snapshot!.connectionId, first!.connectionId);
      expect(current.snapshot!.nodes.first.metrics.cpu, .25);
      expect(transport.maxConcurrent, 1);
    },
  );
  inventoryTest('old monitor disposal cannot stop its replacement', (
    tester,
  ) async {
    await boot(tester);
    final replacement = Object();
    controller.setMonitoring(replacement, true);
    controller.setMonitoring(owner, false);
    await tester.pump(const Duration(seconds: 1));
    expect(container.read(liveInventoryProvider).monitoring, isTrue);
    expect(transport.resourceReads, hasLength(2));
    controller.setMonitoring(replacement, false);
  });
}
