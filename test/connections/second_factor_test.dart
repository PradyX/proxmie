import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/domain/second_factor.dart';
import 'helpers.dart';

void main() {
  final stamp = DateTime.utc(2026, 10, 3, 12);
  test('only a modern, matching server challenge offers configured factors', () {
    final challenge = fixtureChallenge(now: stamp);
    expect(challenge.factors, [SecondFactor.totp, SecondFactor.recovery]);
    expect(challenge.toString(), 'SecondFactorChallenge(redacted)');
    expect(
      SecondFactorRequired(challenge).toString(),
      'SecondFactorRequired(redacted)',
    );
    expect(
      SecondFactorChallenge.fromLogin(
        {'ticket': 'complete'},
        'fixture@pve',
        stamp,
      ),
      isNull,
    );
    final hardware = fixtureChallenge(
      now: stamp,
      factors: {
        'webauthn': {'publicKey': {}},
        'recovery': [],
      },
    );
    expect(hardware.factors, isEmpty);
    expect(hardware.hardwareKeyAvailable, true);
    final yubico = fixtureChallenge(now: stamp, factors: {'yubico': true});
    expect(yubico.factors, [SecondFactor.yubico]);
    for (final payload in [
      fixtureChallengePayload(now: stamp, username: 'other@pve'),
      fixtureChallengePayload(now: stamp)..remove('NeedTFA'),
      fixtureChallengePayload(now: stamp)
        ..['ticket'] = 'PVE:!tfa!invalid:12345678::signature',
      fixtureChallengePayload(now: stamp, factors: {'totp': 'true'}),
      fixtureChallengePayload(
        now: stamp,
        factors: {
          'recovery': ['secret'],
        },
      ),
      fixtureChallengePayload(now: stamp)
        ..['ticket'] =
            '${fixtureChallengePayload(now: stamp)['ticket']}\r\ninjected: header',
      fixtureChallengePayload(now: stamp.subtract(const Duration(minutes: 5))),
    ]) {
      expect(
        () => SecondFactorChallenge.fromLogin(payload, 'fixture@pve', stamp),
        throwsA(isA<ConnectionFailure>()),
      );
    }
  });

  test(
    'only offered factors submit, codes normalize without becoming sessions',
    () {
      final challenge = fixtureChallenge(now: stamp);
      final totp = challenge.responseForm(SecondFactor.totp, ' 123456 ', stamp);
      expect(totp.keys.toSet(), {'username', 'tfa-challenge', 'password'});
      expect(totp['password'], 'totp:123456');
      expect(
        challenge.responseForm(
          SecondFactor.recovery,
          'ABCD-1234-ABCD-1234',
          stamp,
        )['password'],
        'recovery:abcd-1234-abcd-1234',
      );
      for (final pair in [
        (SecondFactor.totp, '123'),
        (SecondFactor.recovery, '123456'),
        (SecondFactor.yubico, 'c' * 44),
      ]) {
        expect(
          () => challenge.responseForm(pair.$1, pair.$2, stamp),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      expect(
        () => challenge.responseForm(
          SecondFactor.totp,
          '123456',
          stamp.add(const Duration(minutes: 5)),
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        () => TicketAuthentication.parse(
          fixtureChallengePayload(now: stamp),
          'fixture@pve',
          stamp,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );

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
  Future<void> tick() => Future<void>.delayed(Duration.zero);
  Future<bool> start() async {
    container.read(liveConnectionProvider);
    await tick();
    return container
        .read(liveConnectionProvider.notifier)
        .connectAndSave(
          name: 'Test',
          primary: fixtureConnection().primary,
          kind: fixtureConnection().kind,
          localBackup: fixtureConnection().localBackup,
          credential: fixturePassword(),
          approvedFingerprint: fixturePin,
        );
  }

  SecondFactorPrompt prompt() =>
      container.read(liveConnectionProvider).secondFactor!;
  LiveConnectionController controller() =>
      container.read(liveConnectionProvider.notifier);

  test(
    'restored password never fails over after an uncertain factor or post-factor read',
    () async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      transport.challenge = fixtureChallenge();
      container.read(liveConnectionProvider);
      await tick();
      await tick();
      transport.factorFailure = const ConnectionFailure(
        ConnectionProblem.unreachable,
        'Synthetic uncertain response.',
      );
      await controller().submitSecondFactor(
        prompt(),
        SecondFactor.recovery,
        'abcd-1234-abcd-1234',
      );
      await tick();
      expect(transport.logins, 1);
      expect(transport.loginAddresses, [store.saved!.primary.url]);
      expect(
        container.read(liveConnectionProvider).failure!.problem,
        ConnectionProblem.response,
      );
      transport.factorFailure = null;
      transport.readFailure = const ConnectionFailure(
        ConnectionProblem.unreachable,
        'Synthetic read timeout.',
      );
      final reconnect = controller().reconnect();
      await tick();
      await controller().submitSecondFactor(
        prompt(),
        SecondFactor.totp,
        '123456',
      );
      await reconnect;
      expect(transport.logins, 2);
      expect(transport.loginAddresses.toSet(), {store.saved!.primary.url});
      expect(store.metadataWrites, 0);
      expect(
        container.read(liveConnectionProvider).failure!.problem,
        ConnectionProblem.response,
      );
    },
  );
  test(
    'account without 2FA and API-token sign-in never create a prompt',
    () async {
      expect(await start(), true);
      expect(container.read(liveConnectionProvider).secondFactor, isNull);
      expect(transport.factorSubmissions, 0);
      transport.challenge = fixtureChallenge();
      expect(
        await controller().connectAndSave(
          name: 'Test',
          primary: fixtureConnection().primary,
          kind: fixtureConnection().kind,
          credential: fixtureToken(),
        ),
        true,
      );
      expect(transport.logins, 1);
      expect(container.read(liveConnectionProvider).secondFactor, isNull);
    },
  );
  test(
    'challenge delays persistence and resource reads until full session',
    () async {
      transport.challenge = fixtureChallenge();
      final connecting = start();
      await tick();
      await tick();
      expect(store.saved, isNull);
      expect(transport.reads, isEmpty);
      expect(container.read(liveConnectionProvider).connected, false);
      expect(container.read(liveConnectionProvider).label, 'Verify sign-in');
      await controller().submitSecondFactor(
        prompt(),
        SecondFactor.totp,
        '123456',
      );
      expect(await connecting, true);
      expect(store.token!.secretForStorage, fixturePassword().secretForStorage);
      expect(transport.factorAddresses, [fixtureConnection().primary.url]);
      expect(transport.logins, 1);
      expect(transport.reads, [fixtureConnection().primary.url]);
      expect(container.read(liveConnectionProvider).secondFactor, isNull);
    },
  );
  test(
    'wrong code waits for manual retry, without saving or changing route',
    () async {
      transport.challenge = fixtureChallenge();
      final connecting = start();
      await tick();
      await tick();
      final samePrompt = prompt();
      transport.factorFailure = const ConnectionFailure(
        ConnectionProblem.authentication,
        'Synthetic rejection.',
      );
      await controller().submitSecondFactor(
        samePrompt,
        SecondFactor.totp,
        '123456',
      );
      expect(prompt(), same(samePrompt));
      expect(
        container.read(liveConnectionProvider).factorError,
        contains('not accepted'),
      );
      expect(store.saved, isNull);
      expect(transport.factorSubmissions, 1);
      transport.factorFailure = null;
      await controller().submitSecondFactor(
        samePrompt,
        SecondFactor.recovery,
        'abcd-1234-abcd-1234',
      );
      expect(await connecting, true);
      expect(transport.factorSubmissions, 2);
      expect(transport.factorAddresses.toSet(), {
        fixtureConnection().primary.url,
      });
    },
  );
  test(
    'uncertain recovery response is not retried or sent to backup',
    () async {
      transport.challenge = fixtureChallenge();
      transport.factorFailure = const ConnectionFailure(
        ConnectionProblem.unreachable,
        'Synthetic timeout.',
      );
      final connecting = start();
      await tick();
      await tick();
      await controller().submitSecondFactor(
        prompt(),
        SecondFactor.recovery,
        'abcd-1234-abcd-1234',
      );
      expect(await connecting, false);
      expect(transport.factorSubmissions, 1);
      expect(transport.logins, 1);
      expect(transport.factorAddresses, [fixtureConnection().primary.url]);
      expect(store.saved, isNull);
      expect(container.read(liveConnectionProvider).secondFactor, isNull);
    },
  );
  test('cancel and late verification cannot save or lend a session', () async {
    transport.challenge = fixtureChallenge();
    transport.pendingFactor = Completer<TicketAuthentication>();
    final connecting = start();
    await tick();
    await tick();
    final stale = prompt();
    final submission = controller().submitSecondFactor(
      stale,
      SecondFactor.totp,
      '123456',
    );
    controller().cancelSecondFactor(stale);
    expect(await connecting, false);
    transport.pendingFactor!.complete(fixtureTicket());
    await submission;
    expect(store.saved, isNull);
    expect(
      container.read(liveConnectionProvider).phase,
      LivePhase.disconnected,
    );
    await controller().submitSecondFactor(stale, SecondFactor.totp, '123456');
    expect(transport.factorSubmissions, 1);
  });
  test(
    'new sign-in cancels challenge and invalidates its late response',
    () async {
      transport.challenge = fixtureChallenge();
      final old = start();
      await tick();
      await tick();
      final stale = prompt();
      expect(
        await controller().connectAndSave(
          name: 'Token',
          primary: fixtureConnection().primary,
          kind: fixtureConnection().kind,
          credential: fixtureToken(),
        ),
        true,
      );
      expect(await old, false);
      await controller().submitSecondFactor(stale, SecondFactor.totp, '123456');
      expect(transport.factorSubmissions, 0);
      expect(store.saved!.authenticationMethod, AuthenticationMethod.apiToken);
    },
  );
  test('expired prompt rejects before sending any factor request', () async {
    transport.challenge = fixtureChallenge(now: now);
    final connecting = start();
    await tick();
    await tick();
    now = now.add(const Duration(minutes: 5));
    await controller().submitSecondFactor(
      prompt(),
      SecondFactor.totp,
      '123456',
    );
    expect(await connecting, false);
    expect(transport.factorSubmissions, 0);
  });
  test('restoring a saved password prompts for configured 2FA', () async {
    store.saved = fixturePasswordConnection();
    store.token = fixturePassword();
    transport.challenge = fixtureChallenge();
    container.read(liveConnectionProvider);
    await tick();
    await tick();
    expect(prompt().username, fixturePassword().id);
    await controller().submitSecondFactor(
      prompt(),
      SecondFactor.totp,
      '123456',
    );
    await tick();
    expect(container.read(liveConnectionProvider).connected, true);
    expect(store.metadataWrites, 1);
  });
  test(
    'valid full ticket renews once without password or second factor',
    () async {
      expect(await start(), true);
      final verification = container.read(liveConnectionProvider).verification!;
      transport.challenge =
          fixtureChallenge(); // Password login would require 2FA.
      now = now.add(const Duration(minutes: 115));
      transport.pendingLogin = Completer<TicketAuthentication>();
      final first = controller().authenticationForRead(verification);
      final second = controller().authenticationForRequest(verification);
      await tick();
      expect(transport.renewals, 1);
      expect(transport.logins, 1);
      transport.pendingLogin!.complete(
        fixtureTicket(fixturePassword().id, now),
      );
      expect(await first, same(await second));
      expect(container.read(liveConnectionProvider).secondFactor, isNull);
      expect(transport.factorSubmissions, 0);
    },
  );
  test(
    'expired session requires explicit reconnect for a new 2FA challenge',
    () async {
      expect(await start(), true);
      final verification = container.read(liveConnectionProvider).verification!;
      now = now.add(const Duration(hours: 2));
      transport.challenge = fixtureChallenge(now: now);
      await expectLater(
        controller().authenticationForRequest(verification),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(container.read(liveConnectionProvider).connected, false);
      expect(container.read(liveConnectionProvider).secondFactor, isNull);
      final reconnect = controller().reconnect();
      await tick();
      controller().cancelSecondFactor(prompt());
      await reconnect;
      expect(transport.factorSubmissions, 0);
    },
  );
}
