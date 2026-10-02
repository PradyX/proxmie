import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/shared/widgets/proxmie_logo.dart';

Future<ProviderContainer> start(
  WidgetTester tester, {
  bool sample = false,
  Size size = const Size(1200, 900),
  double textScale = 1,
}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  tester.platformDispatcher.textScaleFactorTestValue = textScale;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final container = ProviderContainer();
  addTearDown(container.dispose);
  if (sample) container.read(companionProvider.notifier).openSample();
  await tester.pumpWidget(
    UncontrolledProviderScope(container: container, child: const ProxmieApp()),
  );
  if (sample) {
    container.read(appRouterProvider).go('/home');
  } else {
    container.read(appRouterProvider).go('/?demo=1');
  }
  await tester.pumpAndSettle();
  return container;
}

Future<void> tapLabel(WidgetTester tester, String text) async {
  final target = find.text(text).last;
  await tester.ensureVisible(target);
  await tester.tap(target);
  await tester.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (call) async => null,
        );
  });

  testWidgets(
    'welcome validates and offers skippable Tailscale backup without hosted sign-in',
    (tester) async {
      final container = await start(tester);
      await tapLabel(tester, 'Continue');
      expect(
        find.text('Enter your server address to continue.'),
        findsOneWidget,
      );
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'pve.lab.ts.net:8006',
      );
      await tester.testTextInput.receiveAction(TextInputAction.next);
      await tester.pumpAndSettle();
      expect(find.text('This looks like a Tailscale address.'), findsOneWidget);
      await tapLabel(tester, 'Skip for now');
      expect(find.text('Skipped · you can add it later'), findsOneWidget);
      await tapLabel(tester, 'Open my demo companion');
      expect(find.text('Hey, welcome home.'), findsOneWidget);
      final session = container.read(companionProvider);
      expect(session.profiles, hasLength(1));
      expect(session.activeProfile!.localBackup, isNull);
      expect(session.activeProfile!.primary.url, 'https://pve.lab.ts.net:8006');
      expect(find.text('Logout'), findsNothing);
    },
  );

  testWidgets(
    'adding and editing a backup retains one server profile; removal clears inventory',
    (tester) async {
      final container = await start(tester);
      await tester.enterText(
        find.byKey(const Key('server-address')),
        '100.88.1.2:8006',
      );
      await tapLabel(tester, 'Continue');
      await tapLabel(tester, 'Add local address');
      await tester.enterText(
        find.byKey(const Key('local-backup')),
        '192.168.1.10:8006',
      );
      await tapLabel(tester, 'Continue');
      await tapLabel(tester, 'Open my demo companion');
      final id = container.read(companionProvider).activeId!;
      expect(
        container.read(companionProvider).activeProfile!.localBackup!.hint,
        AddressKind.local,
      );
      container.read(appRouterProvider).go('/connections/edit/$id');
      await tester.pumpAndSettle();
      await tapLabel(tester, 'Continue');
      await tapLabel(tester, 'Remove backup address');
      await tapLabel(tester, 'Skip for now');
      await tapLabel(tester, 'Save demo changes');
      expect(container.read(companionProvider).profiles, hasLength(1));
      expect(container.read(companionProvider).activeId, id);
      expect(
        container.read(companionProvider).activeProfile!.localBackup,
        isNull,
      );
      container.read(appRouterProvider).go('/connections');
      await tester.pumpAndSettle();
      await tapLabel(tester, 'Remove');
      await tapLabel(tester, 'Remove profile');
      expect(container.read(inventoryProvider), isNull);
      container.read(appRouterProvider).go('/home');
      await tester.pumpAndSettle();
      expect(find.text('Let’s find your way home'), findsOneWidget);
      expect(find.text('Immich'), findsNothing);
    },
  );

  testWidgets('guest search, type filter and detail navigation work together', (
    tester,
  ) async {
    final container = await start(tester, sample: true);
    container.read(appRouterProvider).go('/guests');
    await tester.pumpAndSettle();
    await tapLabel(tester, 'LXCs');
    await tester.enterText(find.byKey(const Key('guest-search')), 'imm');
    await tester.pumpAndSettle();
    expect(find.text('1 result'), findsOneWidget);
    expect(find.text('AdGuard Home'), findsNothing);
    await tapLabel(tester, 'LXC details');
    expect(find.text('Immich'), findsOneWidget);
    await tapLabel(tester, 'Node · pve-02');
    expect(find.text('About this node'), findsOneWidget);
    expect(find.text('pve-02'), findsOneWidget);
  });

  testWidgets(
    'toolbar shows the wordmark and the selected route in its popup',
    (tester) async {
      final container = await start(tester, sample: true);
      expect(
        tester.widget<ProxmieLogo>(find.byType(ProxmieLogo)).compact,
        isFalse,
      );
      expect(find.text('Connected'), findsOneWidget);
      final status = find.byKey(const Key('connection-status'));
      await tester.tap(status);
      await tester.pumpAndSettle();
      expect(find.text('Active · primary'), findsOneWidget);
      expect(find.text('https://pve.homelab.ts.net:8006'), findsWidgets);
      expect(
        find.text('Demo connection · no server requests.'),
        findsOneWidget,
      );
      await tester.tap(status);
      await tester.pumpAndSettle();
      container
          .read(companionProvider.notifier)
          .preview(DemoScenario.localConnected);
      await tester.pumpAndSettle();
      await tester.tap(status);
      await tester.pumpAndSettle();
      expect(find.text('Active · local backup'), findsOneWidget);
      expect(find.text('https://192.168.1.10:8006'), findsWidgets);
      await tester.tap(status);
      container.read(companionProvider.notifier).preview(DemoScenario.offline);
      await tester.pumpAndSettle();
      expect(find.text('Connected'), findsNothing);
      expect(find.text('Disconnected'), findsOneWidget);
    },
  );

  testWidgets(
    'VMs & LXCs is second and changing pages removes the previous page immediately',
    (tester) async {
      await start(tester, sample: true, size: const Size(390, 844));
      final bar = tester.widget<NavigationBar>(find.byType(NavigationBar));
      expect(
        bar.destinations.cast<NavigationDestination>().map(
          (item) => item.label,
        ),
        ['Home', 'VMs & LXCs', 'Nodes', 'Servers', 'Settings'],
      );
      bar.onDestinationSelected!(1);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 16));
      expect(find.text('Hey, welcome home.'), findsNothing);
      expect(find.text('Your VMs & LXCs.'), findsOneWidget);
      expect(
        tester.widget<NavigationBar>(find.byType(NavigationBar)).selectedIndex,
        1,
      );
      bar.onDestinationSelected!(2);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 16));
      expect(find.text('Your VMs & LXCs.'), findsNothing);
      expect(find.text('The heart of your lab.'), findsOneWidget);
      expect(
        tester.widget<NavigationBar>(find.byType(NavigationBar)).selectedIndex,
        2,
      );
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('connection popup fits a small phone with large text', (
    tester,
  ) async {
    await start(tester, sample: true, size: const Size(320, 640), textScale: 2);
    await tester.tap(find.byKey(const Key('connection-status')));
    await tester.pumpAndSettle();
    expect(find.text('Active · primary'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'demo failure and fallback states are truthful and expose recovery',
    (tester) async {
      final container = await start(tester, sample: true);
      final controller = container.read(companionProvider.notifier);
      for (final scenario in DemoScenario.values) {
        controller.preview(scenario);
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 100));
        expect(tester.takeException(), isNull, reason: scenario.name);
        if (!scenario.showsInventory) {
          expect(
            find.text('The little overview'),
            findsNothing,
            reason: scenario.name,
          );
        }
        if (scenario == DemoScenario.stale) {
          expect(
            find.text('Offline · last-known demo snapshot'),
            findsOneWidget,
          );
          expect(find.text('Connected preview'), findsNothing);
        }
      }
      controller.preview(DemoScenario.primaryUnavailable);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('Try local backup'));
      await tester.tap(find.text('Try local backup'));
      await tester.pump();
      expect(
        container.read(companionProvider).scenario,
        DemoScenario.tryingLocal,
      );
      await tester.pump(const Duration(seconds: 1));
      await tester.pumpAndSettle();
      expect(find.text('Using local backup'), findsOneWidget);
      expect(find.text('https://192.168.1.10:8006'), findsOneWidget);
      expect(container.read(companionProvider).profiles, hasLength(1));
    },
  );

  testWidgets(
    'core routes fit small phones and desktop at large text in light and dark',
    (tester) async {
      final container = await start(
        tester,
        sample: true,
        size: const Size(320, 640),
        textScale: 2,
      );
      final routes = [
        '/',
        '/home',
        '/nodes',
        '/nodes/pve-01',
        '/guests',
        '/guests/container-200',
        '/connections',
        '/connections/edit/demo-1',
        '/settings',
      ];
      for (final size in [const Size(320, 640), const Size(1280, 900)]) {
        tester.view.physicalSize = size;
        for (final brightness in [Brightness.light, Brightness.dark]) {
          tester.platformDispatcher.platformBrightnessTestValue = brightness;
          for (final route in routes) {
            container.read(appRouterProvider).go(route);
            await tester.pumpAndSettle();
            expect(
              tester.takeException(),
              isNull,
              reason: '$route $size $brightness',
            );
          }
        }
      }
      tester.platformDispatcher.clearPlatformBrightnessTestValue();
    },
  );

  testWidgets('address hints can be corrected and reviewed at large text', (
    tester,
  ) async {
    final container = await start(
      tester,
      size: const Size(320, 640),
      textScale: 2,
    );
    await tester.enterText(
      find.byKey(const Key('server-address')),
      '100.88.1.2:8006',
    );
    await tapLabel(tester, 'Continue');
    final dropdown = find.byType(DropdownButtonFormField<AddressKind>);
    await tester.ensureVisible(dropdown);
    await tester.tap(dropdown);
    await tester.pumpAndSettle();
    await tapLabel(tester, 'Local network');
    expect(find.text('This looks like a Tailscale address.'), findsNothing);
    await tapLabel(tester, 'Skip for now');
    await tapLabel(tester, 'Open my demo companion');
    expect(
      container.read(companionProvider).activeProfile!.kind,
      AddressKind.local,
    );
    expect(tester.takeException(), isNull);
    final semantics = tester.ensureSemantics();
    try {
      await tester.ensureVisible(find.text('https://100.88.1.2:8006'));
      await tester.pump();
      expect(
        find.bySemanticsLabel(RegExp(RegExp.escape('https://100.88.1.2:8006'))),
        findsWidgets,
      );
    } finally {
      semantics.dispose();
    }
  });

  testWidgets(
    'status filter and clear filters restore the complete inventory',
    (tester) async {
      final container = await start(tester, sample: true);
      container.read(appRouterProvider).go('/guests');
      await tester.pumpAndSettle();
      await tapLabel(tester, 'Any status');
      await tapLabel(tester, 'Stopped');
      expect(find.text('1 result'), findsOneWidget);
      expect(find.text('Ubuntu workspace'), findsOneWidget);
      await tester.enterText(
        find.byKey(const Key('guest-search')),
        'not-a-guest',
      );
      await tester.pumpAndSettle();
      await tapLabel(tester, 'Clear filters');
      expect(find.text('4 results'), findsOneWidget);
      expect(find.text('Any status'), findsOneWidget);
      expect(
        find.text('Stopped'),
        findsOneWidget,
      ); // Guest badge, not the filter.
    },
  );

  testWidgets('keyboard can move focus through the first-run controls', (
    tester,
  ) async {
    await start(tester);
    await tester.sendKeyEvent(LogicalKeyboardKey.tab);
    await tester.pump();
    expect(FocusManager.instance.primaryFocus?.context?.widget, isA<Focus>());
    await tester.enterText(
      find.byKey(const Key('server-address')),
      '192.168.1.10:8006',
    );
    await tester.testTextInput.receiveAction(TextInputAction.next);
    await tester.pumpAndSettle();
    expect(find.text('Want an optional backup address?'), findsOneWidget);
  });
}
