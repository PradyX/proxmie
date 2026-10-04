import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import '../notifications/fixtures.dart';
import 'dart:ui' show Tristate;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'helpers.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late MemoryConnectionStore store;
  late FixtureTransport transport;
  late ProviderContainer container;
  setUp(() {
    store = MemoryConnectionStore();
    transport = FixtureTransport();
    container = ProviderContainer(
      overrides: [
        notificationStoreProvider.overrideWithValue(MemoryNotificationStore()),
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(store),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
      ],
    );
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
  });
  void check(String name, Future<void> Function(WidgetTester) body) {
    testWidgets(name, (tester) async {
      try {
        await body(tester);
      } finally {
        await tester.pumpWidget(const SizedBox());
        await tester.pump();
        container.dispose();
      }
    });
  }

  Future<void> pump(WidgetTester tester, {double textScale = 1}) async {
    tester.view.physicalSize = const Size(320, 800);
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const ProxmieApp(),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> tap(WidgetTester tester, String label) async {
    await tester.pumpAndSettle();
    final found = find.text(label).last;
    await tester.ensureVisible(found);
    await tester.pumpAndSettle();
    await tester.tap(found);
    await tester.pumpAndSettle();
  }

  Future<void> fill(WidgetTester tester) async {
    await tester.enterText(
      find.byKey(const Key('server-address')),
      'https://primary.example:8006',
    );
    await tap(tester, 'Continue');
    await tap(tester, 'Skip for now');
    await tester.enterText(
      find.byKey(const Key('api-token-id')),
      fixtureToken().id,
    );
    await tester.enterText(
      find.byKey(const Key('api-token-secret')),
      fixtureToken().secretForStorage,
    );
    await tap(tester, 'Continue');
  }

  check('bare root uses selected PAM realm and preserves password', (
    tester,
  ) async {
    await pump(tester);
    await tester.enterText(
      find.byKey(const Key('server-address')),
      'https://primary.example:8006',
    );
    await tap(tester, 'Continue');
    await tap(tester, 'Skip for now');
    await tap(tester, 'Username & password');
    await tester.enterText(find.byKey(const Key('proxmox-username')), 'root');
    await tester.enterText(
      find.byKey(const Key('proxmox-password')),
      ' synthetic password ',
    );
    await tap(tester, 'Continue');
    expect(find.text('root@pam'), findsOneWidget);
    await tap(tester, 'Back');
    expect(find.text('Enter the password for this user.'), findsNothing);
    expect(store.saved, isNull);
    await tester.enterText(
      find.byKey(const Key('proxmox-username')),
      'root@pam',
    );
    await tap(tester, 'Continue');
    expect(find.text('root@pam'), findsOneWidget);
    expect(find.text('Connect and save'), findsOneWidget);
    await tap(tester, 'Back');
    expect(
      tester
          .widget<TextFormField>(find.byKey(const Key('proxmox-password')))
          .controller!
          .text,
      ' synthetic password ',
    );
    await tester.enterText(find.byKey(const Key('proxmox-password')), '');
    await tap(tester, 'Continue');
    expect(find.text('Enter the password for this user.'), findsOneWidget);
  });

  check(
    'realm selection, pasted identities and generic token hint keep identity explicit',
    (tester) async {
      await pump(tester);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tap(tester, 'Continue');
      await tap(tester, 'Skip for now');
      expect(
        tester
            .widget<TextField>(
              find.descendant(
                of: find.byKey(const Key('api-token-id')),
                matching: find.byType(TextField),
              ),
            )
            .decoration!
            .hintText,
        'example@pam!token-name',
      );
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('api-token-id')))
            .controller!
            .text,
        isEmpty,
      );
      await tap(tester, 'Username & password');
      await tester.enterText(
        find.byKey(const Key('proxmox-username')),
        'example',
      );
      await tester.enterText(
        find.byKey(const Key('proxmox-password')),
        'synthetic-only',
      );
      await tester.ensureVisible(find.byKey(const Key('proxmox-realm-pam')));
      await tester.tap(find.byKey(const Key('proxmox-realm-pam')));
      await tester.pumpAndSettle();
      await tap(tester, 'Proxmox VE');
      await tap(tester, 'Continue');
      expect(find.text('example@pve'), findsOneWidget);
      await tap(tester, 'Back');
      await tester.ensureVisible(find.byKey(const Key('proxmox-realm-pve')));
      await tester.tap(find.byKey(const Key('proxmox-realm-pve')));
      await tester.pumpAndSettle();
      await tap(tester, 'Custom realm');
      await tap(tester, 'Continue');
      expect(
        find.text('Enter the realm ID configured on your server.'),
        findsOneWidget,
      );
      expect(find.text('Enter the password for this user.'), findsNothing);
      await tester.enterText(
        find.byKey(const Key('proxmox-custom-realm')),
        'team',
      );
      await tap(tester, 'Continue');
      expect(find.text('example@team'), findsOneWidget);
      await tap(tester, 'Back');
      await tester.enterText(
        find.byKey(const Key('proxmox-username')),
        'example@pve',
      );
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('proxmox-realm-pve')), findsOneWidget);
      await tap(tester, 'Continue');
      expect(find.text('example@pve'), findsOneWidget);
      await tap(tester, 'Back');
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('proxmox-username')))
            .controller!
            .text,
        'example',
      );
    },
  );

  check(
    'server-required 2FA stays in shared setup, retries explicitly and clears code',
    (tester) async {
      await pump(tester);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tap(tester, 'Continue');
      await tap(tester, 'Skip for now');
      await tap(tester, 'Username & password');
      await tester.enterText(
        find.byKey(const Key('proxmox-username')),
        fixturePassword().id,
      );
      await tester.enterText(
        find.byKey(const Key('proxmox-password')),
        fixturePassword().secretForStorage,
      );
      await tap(tester, 'Continue');
      transport.challenge = fixtureChallenge();
      await tap(tester, 'Connect and save');
      expect(find.byKey(const Key('two-factor-dialog')), findsOneWidget);
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        '/',
      );
      expect(find.byKey(const Key('factor-totp')), findsOneWidget);
      expect(find.byKey(const Key('factor-recovery')), findsOneWidget);
      expect(find.byKey(const Key('factor-yubico')), findsNothing);
      transport.factorFailure = const ConnectionFailure(
        ConnectionProblem.authentication,
        'Synthetic rejection.',
      );
      await tester.enterText(
        find.byKey(const Key('second-factor-code')),
        '123456',
      );
      await tap(tester, 'Verify and connect');
      expect(find.textContaining('The code was not accepted'), findsOneWidget);
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('second-factor-code')))
            .controller!
            .text,
        isEmpty,
      );
      expect(store.saved, isNull);
      transport.factorFailure = null;
      await tap(tester, 'Recovery key');
      await tester.enterText(
        find.byKey(const Key('second-factor-code')),
        'abcd-1234-abcd-1234',
      );
      await tap(tester, 'Verify and connect');
      expect(find.byKey(const Key('two-factor-dialog')), findsNothing);
      expect(container.read(liveConnectionProvider).connected, true);
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        '/home',
      );
      expect(tester.takeException(), isNull);
    },
  );
  check(
    'restored 2FA prompt fits desktop and scaled phone in both themes, cancel is safe',
    (tester) async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      transport.challenge = fixtureChallenge();
      await pump(tester, textScale: 2);
      for (final brightness in [Brightness.light, Brightness.dark]) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('two-factor-dialog')), findsOneWidget);
        await tester.ensureVisible(find.byKey(const Key('second-factor-code')));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
      }
      tester.view.physicalSize = const Size(1440, 1000);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      await tap(tester, 'Cancel sign-in');
      expect(find.byKey(const Key('two-factor-dialog')), findsNothing);
      expect(
        container.read(liveConnectionProvider).phase,
        LivePhase.disconnected,
      );
      expect(transport.factorSubmissions, 0);
      expect(store.metadataWrites, 0);
      tester.platformDispatcher.clearPlatformBrightnessTestValue();
    },
  );
  check(
    'security-key-only accounts get honest guidance without a code submission',
    (tester) async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      transport.challenge = fixtureChallenge(
        factors: {
          'webauthn': {'publicKey': {}},
        },
      );
      await pump(tester);
      expect(
        find.textContaining('Native security-key sign-in is not supported yet'),
        findsOneWidget,
      );
      expect(find.byKey(const Key('second-factor-code')), findsNothing);
      expect(find.byKey(const Key('verify-second-factor')), findsNothing);
      await tap(tester, 'Cancel sign-in');
      expect(transport.factorSubmissions, 0);
    },
  );
  check(
    'auth selector shares the setup step, clears hidden secrets and defaults to recommended token',
    (tester) async {
      await pump(tester);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tap(tester, 'Continue');
      await tap(tester, 'Skip for now');
      expect(
        tester
            .getSemantics(find.byKey(const Key('auth-apiToken')))
            .flagsCollection
            .isSelected,
        Tristate.isTrue,
      );
      await tester.enterText(
        find.byKey(const Key('api-token-id')),
        fixtureToken().id,
      );
      await tester.enterText(
        find.byKey(const Key('api-token-secret')),
        fixtureToken().secretForStorage,
      );
      await tap(tester, 'Username & password');
      expect(find.byKey(const Key('api-token-id')), findsNothing);
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('proxmox-password')))
            .controller!
            .text,
        isEmpty,
      );
      await tap(tester, 'API token · Recommended');
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('api-token-id')))
            .controller!
            .text,
        fixtureToken().id,
      );
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('api-token-secret')))
            .controller!
            .text,
        isEmpty,
      );
      expect(transport.logins, 0);
      expect(transport.reads, isEmpty);
    },
  );
  check(
    'password setup, help and internal routes fit scaled phone in both themes',
    (tester) async {
      await pump(tester, textScale: 2);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tap(tester, 'Continue');
      await tap(tester, 'Skip for now');
      await tap(tester, 'Username & password');
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
      }
      addTearDown(tester.platformDispatcher.clearPlatformBrightnessTestValue);
      await tester.enterText(
        find.byKey(const Key('proxmox-username')),
        fixturePassword().id,
      );
      await tester.enterText(
        find.byKey(const Key('proxmox-password')),
        fixturePassword().secretForStorage,
      );
      await tap(tester, 'Connection help');
      expect(find.text('Password connection help'), findsOneWidget);
      expect(find.text('3. Create the API token'), findsNothing);
      expect(find.textContaining('Username: example'), findsOneWidget);
      await tap(tester, 'Got it');
      expect(transport.logins, 0);
      await tap(tester, 'Continue');
      expect(find.text(fixturePassword().secretForStorage), findsNothing);
      await tap(tester, 'Connect and save');
      expect(store.saved!.authenticationMethod, AuthenticationMethod.password);
      expect(container.read(liveConnectionProvider).connected, true);
      for (final route in [
        '/home',
        '/guests',
        '/nodes',
        '/connections',
        '/settings',
      ]) {
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull, reason: route);
      }
      container.read(appRouterProvider).go('/connections');
      await tester.pumpAndSettle();
      expect(find.text('Username & password'), findsOneWidget);
      expect(find.text(fixturePassword().id), findsOneWidget);
      expect(find.text('API token ID'), findsNothing);
    },
  );
  check(
    'editing retains blank password only for the same identity and method',
    (tester) async {
      store.saved = fixturePasswordConnection();
      store.token = fixturePassword();
      await pump(tester);
      container
          .read(appRouterProvider)
          .go('/connections/edit/${store.saved!.id}');
      await tester.pumpAndSettle();
      await tap(tester, 'Continue');
      await tap(tester, 'Continue');
      expect(
        tester
            .getSemantics(find.byKey(const Key('auth-password')))
            .flagsCollection
            .isSelected,
        Tristate.isTrue,
      );
      await tester.enterText(
        find.byKey(const Key('proxmox-username')),
        'other@pve',
      );
      await tap(tester, 'Continue');
      expect(find.text('Enter the password for this user.'), findsOneWidget);
      await tester.enterText(
        find.byKey(const Key('proxmox-username')),
        fixturePassword().id,
      );
      await tap(tester, 'Continue');
      await tap(tester, 'Connect and save');
      expect(store.token, isA<PasswordCredential>());
      expect(container.read(liveConnectionProvider).connected, true);
    },
  );
  check(
    'API help scrolls at large text, preserves entered credentials and makes no requests',
    (tester) async {
      await pump(tester, textScale: 2);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tap(tester, 'Continue');
      await tap(tester, 'Skip for now');
      await tester.enterText(
        find.byKey(const Key('api-token-id')),
        fixtureToken().id,
      );
      await tester.enterText(
        find.byKey(const Key('api-token-secret')),
        fixtureToken().secretForStorage,
      );
      await tap(tester, 'Connection help');
      expect(
        find.byKey(const Key('api-connection-help-dialog')),
        findsOneWidget,
      );
      expect(find.text('API connection help'), findsOneWidget);
      expect(
        find.text(
          'Path: /\nUser: example@pve\nRole: PVEAuditor\nPropagate: checked',
        ),
        findsOneWidget,
      );
      expect(
        find.text(
          'Path: /\nAPI Token: example@pve!token-name\nRole: PVEAuditor\nPropagate: checked',
        ),
        findsOneWidget,
      );
      await tester.ensureVisible(find.text('5. Enter the token in Proxmie'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      await tap(tester, 'Got it');
      expect(find.byKey(const Key('api-connection-help-dialog')), findsNothing);
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('api-token-id')))
            .controller!
            .text,
        fixtureToken().id,
      );
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('api-token-secret')))
            .controller!
            .text,
        fixtureToken().secretForStorage,
      );
      expect(transport.inspections, isEmpty);
      expect(transport.reads, isEmpty);
      expect(store.saved, isNull);
      await tap(tester, 'Continue');
      await tap(tester, 'Connect and save');
      expect(container.read(liveConnectionProvider).connected, isTrue);
    },
  );
  check('live setup verifies trust before saving; sample values never appear', (
    tester,
  ) async {
    transport.requireTrust = true;
    await pump(tester);
    await fill(tester);
    expect(find.text(fixtureToken().secretForStorage), findsNothing);
    await tap(tester, 'Connect and save');
    expect(find.text('Check your server certificate'), findsOneWidget);
    expect(store.saved, isNull);
    await tap(tester, 'Trust this certificate');
    expect(container.read(liveConnectionProvider).connected, isTrue);
    expect(find.text('Proxmox VE version'), findsNothing);
    expect(
      container.read(liveConnectionProvider).verification?.version,
      '9.1.2',
    );
    expect(find.text('Immich'), findsNothing);
    expect(
      container.read(companionProvider).activeProfile!.id,
      store.saved!.id,
    );
    await tester.tap(find.byKey(const Key('connection-status')));
    await tester.pumpAndSettle();
    expect(find.text('Verified Proxmox VE connection.'), findsOneWidget);
    await tester.tap(find.byKey(const Key('connection-status')));
    await tester.pumpAndSettle();
    container.read(appRouterProvider).go('/connections');
    await tester.pumpAndSettle();
    expect(find.text('Proxmox VE version'), findsOneWidget);
    expect(find.text('9.1.2'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
  check('auth rejection does not save credentials or mark connected', (
    tester,
  ) async {
    transport.primaryFailure = ConnectionProblem.authentication;
    await pump(tester);
    await fill(tester);
    await tap(tester, 'Connect and save');
    expect(store.saved, isNull);
    expect(store.token, isNull);
    expect(find.text('Connected'), findsNothing);
    expect(find.text('Synthetic endpoint failure.'), findsOneWidget);
  });
  check(
    'real authentication form and saved-server pages fit at 200 percent text',
    (tester) async {
      await pump(tester, textScale: 2);
      await fill(tester);
      expect(tester.takeException(), isNull);
      await tap(tester, 'Connect and save');
      for (final route in [
        '/home',
        '/nodes',
        '/guests',
        '/connections',
        '/settings',
        '/connections/edit/${store.saved!.id}',
      ]) {
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull, reason: route);
        expect(find.text('Immich'), findsNothing);
      }
    },
  );
}
