import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/domain/second_factor.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../connections/helpers.dart';
import 'fixtures.dart';
import '../scripts/installation_fixtures.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';

void main() {
  late ProviderContainer container;
  late OperationFixtureTransport transport;
  late MemoryOperationStore journal;
  final lease = Object();
  OperationController getController() =>
      container.read(operationsProvider.notifier);
  Future<void> boot(WidgetTester tester) async {
    journal = MemoryOperationStore();
    transport = OperationFixtureTransport(events: journal.events);
    container = ProviderContainer(
      overrides: [
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = fixtureConnection(),
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        operationStoreProvider.overrideWithValue(journal),
        installationStoreProvider.overrideWithValue(MemoryInstallationStore()),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
        operationPolicyProvider.overrideWithValue(
          const OperationPolicy(
            interval: Duration(seconds: 1),
            trackFor: Duration(seconds: 4),
            confirmFor: Duration(seconds: 2),
          ),
        ),
        inventoryRefreshPolicyProvider.overrideWithValue(
          const RefreshPolicy(
            interval: Duration(seconds: 30),
            freshFor: Duration(seconds: 3),
          ),
        ),
      ],
    );
    container.read(companionProvider);
    container.read(liveInventoryProvider);
    container.read(operationsProvider);
    await tester.pump();
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    getController().setVisible(lease, true);
    await tester.pump();
  }

  GuestTarget target() =>
      GuestTarget(fixtureConnection().id, 'alpha', GuestKind.vm, 100);
  GuestOperation entry() => container.read(operationsProvider).entries.first;
  void check(String name, Future<void> Function(WidgetTester) body) =>
      testWidgets(name, (tester) async {
        try {
          await boot(tester);
          await body(tester);
        } finally {
          container.dispose();
          await tester.pump();
        }
      });
  check(
    'reboot uses exact target, one submission and persisted task recovery',
    (tester) async {
      final ticket = await getController().prepare(
        target(),
        GuestAction.reboot,
      );
      expect(transport.posts, isEmpty);
      await getController().submit(ticket);
      expect(transport.posts.single.$3, GuestAction.reboot);
      expect(entry().taskId, contains(':qmreboot:100:'));
      await getController().restore();
      expect(entry().action, GuestAction.reboot);
      transport.taskPhase = OperationPhase.succeeded;
      await getController().check(entry().id);
      expect(entry().phase, OperationPhase.succeeded);
      expect(transport.posts, hasLength(1));
    },
  );
  check(
    'unresolved installation blocks power before preflight and again before POST',
    (tester) async {
      await container.read(liveConnectionProvider.notifier).restore();
      await tester.pump();
      final store = container.read(installationStoreProvider);
      final seed = installRecord();
      final pending = InstallationRecord(
        id: seed.id,
        connectionId: target().connectionId,
        fingerprint: seed.fingerprint,
        routes: seed.routes,
        adapterSlug: seed.adapterSlug,
        runnerDigest: seed.runnerDigest,
        settings: InstallationSettings.fromJson({
          ...installSettings.toJson(),
          'vmid': 100,
        }),
        submittedAt: seed.submittedAt,
        phase: InstallationPhase.uncertain,
      );
      await store.save([pending]);
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.preflights, isEmpty);
      expect(transport.posts, isEmpty);
      await store.save([]);
      final ticket = await getController().prepare(
        target(),
        GuestAction.shutdown,
      );
      await store.save([pending]);
      await expectLater(
        getController().submit(ticket),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.posts, isEmpty);
      expect(journal.entries, isEmpty);
    },
  );
  check(
    'pending 2FA blocks power preparation and completing it never submits an action',
    (tester) async {
      transport.challenge = fixtureChallenge();
      final connecting = container
          .read(liveConnectionProvider.notifier)
          .connectAndSave(
            name: 'Test',
            primary: fixtureConnection().primary,
            kind: fixtureConnection().kind,
            credential: fixturePassword(),
          );
      await tester.pump();
      final prompt = container.read(liveConnectionProvider).secondFactor!;
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.posts, isEmpty);
      await container
          .read(liveConnectionProvider.notifier)
          .submitSecondFactor(prompt, SecondFactor.totp, '123456');
      expect(await connecting, true);
      await tester.pump();
      expect(transport.posts, isEmpty);
      expect(journal.entries, isEmpty);
      expect(container.read(operationsProvider).entries, isEmpty);
    },
  );
  check(
    'password sign-in shares power preflight, confirmation and one-POST task tracking',
    (tester) async {
      await container
          .read(liveConnectionProvider.notifier)
          .connectAndSave(
            name: 'Test',
            primary: fixtureConnection().primary,
            kind: fixtureConnection().kind,
            credential: fixturePassword(),
          );
      await tester.pump();
      transport.power = false;
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.posts, isEmpty);
      transport.power = true;
      final confirmation = await getController().prepare(
        target(),
        GuestAction.shutdown,
      );
      expect(transport.posts, isEmpty);
      await getController().submit(confirmation);
      expect(transport.posts, hasLength(1));
      expect(entry().phase, OperationPhase.accepted);
      await tester.pump(const Duration(milliseconds: 1));
      transport.taskPhase = OperationPhase.succeeded;
      await getController().check(entry().id);
      expect(entry().phase, OperationPhase.succeeded);
      expect(transport.logins, 1);
    },
  );
  check(
    'authentication failure during preflight invalidates connected status without a POST',
    (tester) async {
      transport.pendingPreflight = Completer<Object?>();
      final prepared = getController().prepare(target(), GuestAction.shutdown);
      final assertion = expectLater(
        prepared,
        throwsA(isA<ConnectionFailure>()),
      );
      await tester.pump();
      transport.pendingPreflight!.completeError(
        const ConnectionFailure(
          ConnectionProblem.authentication,
          'Synthetic auth failure.',
        ),
      );
      await assertion;
      expect(container.read(liveConnectionProvider).connected, false);
      expect(transport.posts, isEmpty);
    },
  );
  check(
    'a repointed profile cannot read old task references or replay its operation',
    (tester) async {
      await getController().submit(
        await getController().prepare(target(), GuestAction.shutdown),
      );
      await tester.pump(const Duration(milliseconds: 1));
      final polls = transport.polls.length;
      await container
          .read(liveConnectionProvider.notifier)
          .connectAndSave(
            name: 'Replacement',
            primary: ServerAddress.parse('https://replacement.example:8006'),
            kind: AddressKind.other,
            credential: fixtureToken(),
            approvedFingerprint: fixturePin,
          );
      await tester.pump(const Duration(seconds: 2));
      expect(transport.polls, hasLength(polls));
      expect(transport.posts, hasLength(1));
    },
  );
  check(
    'forgetting a removed connection prevents a late accepted POST from restoring its records',
    (tester) async {
      transport.pendingPost = Completer<Object?>();
      final pending = getController().submit(
        await getController().prepare(target(), GuestAction.shutdown),
      );
      await tester.pump();
      await container.read(liveConnectionProvider.notifier).disconnect();
      expect(
        await getController().forgetConnection(target().connectionId),
        true,
      );
      transport.pendingPost!.complete(
        fixtureTask(target(), GuestAction.shutdown),
      );
      await pending;
      expect(container.read(operationsProvider).entries, isEmpty);
      expect(journal.entries, isEmpty);
    },
  );
  check(
    'journal reservation precedes one POST; acceptance waits for a matching finished task',
    (tester) async {
      final ticket = await getController().prepare(
        target(),
        GuestAction.shutdown,
      );
      await getController().submit(ticket);
      expect(entry().phase, OperationPhase.accepted);
      expect(
        journal.events.indexOf('journal:uncertain'),
        lessThan(journal.events.indexOf('post')),
      );
      expect(transport.preflights, hasLength(2));
      expect(transport.posts, hasLength(1));
      await tester.pump(const Duration(milliseconds: 1));
      expect(entry().phase, OperationPhase.running);
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      transport.taskPhase = OperationPhase.succeeded;
      await getController().check(entry().id);
      await tester.pump();
      expect(entry().phase, OperationPhase.succeeded);
      expect(transport.resourceReads, hasLength(2));
      expect(journal.entries.single.phase, OperationPhase.succeeded);
    },
  );
  check('paused fresh inventory cannot prepare or submit a power action', (
    tester,
  ) async {
    final ticket = await getController().prepare(
      target(),
      GuestAction.shutdown,
    );
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, false);
    expect(container.read(liveInventoryProvider).fresh, isTrue);
    await expectLater(
      getController().prepare(target(), GuestAction.shutdown),
      throwsA(isA<ConnectionFailure>()),
    );
    await expectLater(
      getController().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.posts, isEmpty);
    expect(journal.entries, isEmpty);
  });
  check(
    'read-only permission, HA, stale, locked and offline targets never submit',
    (tester) async {
      transport.power = false;
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      transport.power = true;
      transport.ha = true;
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      transport.ha = false;
      final offline = GuestTarget(
        target().connectionId,
        'beta',
        GuestKind.container,
        103,
      );
      await expectLater(
        getController().prepare(offline, GuestAction.start),
        throwsA(isA<ConnectionFailure>()),
      );
      await tester.pump(const Duration(seconds: 4));
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(transport.posts, isEmpty);
    },
  );
  check('confirmation expires and route changes invalidate it', (tester) async {
    final ticket = await getController().prepare(
      target(),
      GuestAction.shutdown,
    );
    await tester.pump(const Duration(seconds: 3));
    await expectLater(
      getController().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    await container.read(liveInventoryProvider.notifier).refresh();
    final next = await getController().prepare(target(), GuestAction.shutdown);
    transport.primaryFailure = ConnectionProblem.unreachable;
    await container.read(liveConnectionProvider.notifier).reconnect();
    await tester.pump();
    await expectLater(
      getController().submit(next),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(transport.posts, isEmpty);
  });
  check('preflight state changes and journal failures stop the POST', (
    tester,
  ) async {
    final ticket = await getController().prepare(
      target(),
      GuestAction.shutdown,
    );
    transport.currentOverride = 'stopped';
    await expectLater(
      getController().submit(ticket),
      throwsA(isA<ConnectionFailure>()),
    );
    transport.currentOverride = null;
    final next = await getController().prepare(target(), GuestAction.shutdown);
    journal.failSave = true;
    await getController().submit(next);
    expect(transport.posts, isEmpty);
    expect(container.read(operationsProvider).ready, false);
  });
  check(
    'uncertain POST is durable, not replayed on fallback, and blocks duplicates after restoration',
    (tester) async {
      transport.postFailure = ConnectionProblem.unreachable;
      await getController().submit(
        await getController().prepare(target(), GuestAction.shutdown),
      );
      expect(entry().phase, OperationPhase.uncertain);
      expect(journal.entries.single.phase, OperationPhase.uncertain);
      transport.primaryFailure = ConnectionProblem.unreachable;
      await container.read(liveConnectionProvider.notifier).reconnect();
      await tester.pump();
      await getController().restore();
      await expectLater(
        getController().prepare(target(), GuestAction.shutdown),
        throwsA(isA<ConnectionFailure>()),
      );
      await tester.pump(const Duration(seconds: 2));
      expect(transport.posts, hasLength(1));
    },
  );
  check('denied POST is rejected; malformed acceptance stays uncertain', (
    tester,
  ) async {
    transport.postFailure = ConnectionProblem.permission;
    await getController().submit(
      await getController().prepare(target(), GuestAction.shutdown),
    );
    expect(entry().phase, OperationPhase.rejected);
    transport.postFailure = null;
    transport.postResult = 'UPID:wrong';
    await getController().submit(
      await getController().prepare(target(), GuestAction.shutdown),
    );
    expect(entry().phase, OperationPhase.uncertain);
    expect(transport.posts, hasLength(2));
  });
  check(
    'hiding during a POST cancels the client, retains uncertainty and never repeats the mutation',
    (tester) async {
      transport.pendingPost = Completer<Object?>();
      final future = getController().submit(
        await getController().prepare(target(), GuestAction.shutdown),
      );
      await tester.pump();
      getController().setVisible(lease, false);
      expect(transport.postCancellations.single.isCancelled, true);
      transport.pendingPost!.completeError(
        const ConnectionFailure(
          ConnectionProblem.cancelled,
          'Synthetic cancellation.',
        ),
      );
      await future;
      expect(entry().phase, OperationPhase.uncertain);
      getController().setVisible(lease, true);
      await tester.pump(const Duration(seconds: 1));
      expect(transport.posts, hasLength(1));
    },
  );
  check(
    'task failure is sanitized; an unavailable task retains its reference for read-only reconciliation',
    (tester) async {
      await getController().submit(
        await getController().prepare(target(), GuestAction.shutdown),
      );
      transport.pollFailure = ConnectionProblem.permission;
      await tester.pump(const Duration(milliseconds: 1));
      expect(entry().phase, OperationPhase.uncertain);
      expect(entry().taskId, isNotNull);
      transport.pollFailure = null;
      transport.taskPhase = OperationPhase.failed;
      await getController().check(entry().id);
      expect(entry().phase, OperationPhase.failed);
      expect(entry().message, isNot(contains('confidential')));
      expect(transport.posts, hasLength(1));
    },
  );
  check(
    'long-running task stops automatic polling and can be checked manually',
    (tester) async {
      await getController().submit(
        await getController().prepare(target(), GuestAction.shutdown),
      );
      await tester.pump();
      await tester.pump(const Duration(seconds: 5));
      expect(entry().phase, OperationPhase.uncertain);
      final polls = transport.polls.length;
      await tester.pump(const Duration(seconds: 2));
      expect(transport.polls, hasLength(polls));
      transport.taskPhase = OperationPhase.succeeded;
      await getController().check(entry().id);
      expect(entry().phase, OperationPhase.succeeded);
      expect(transport.posts, hasLength(1));
    },
  );
}
