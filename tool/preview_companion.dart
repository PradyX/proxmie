import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import '../test/notifications/fixtures.dart';
// flutter test tool/preview_companion.dart --dart-define=FLUTTER_SDK=/path/to/flutter
// Exports the actual Flutter UI for visual review, not illustrative mockups.
import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import '../test/connections/helpers.dart';
import '../test/inventory/fixtures.dart';
import '../test/storage/fixtures.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import '../test/operations/fixtures.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('export companion previews', (tester) async {
    const sdk = String.fromEnvironment('FLUTTER_SDK');
    if (sdk.isEmpty) {
      throw StateError('Supply --dart-define=FLUTTER_SDK=/path/to/flutter');
    }
    await tester.runAsync(() async {
      final fonts = FontLoader('Roboto');
      for (final weight in ['Regular', 'Medium', 'Bold']) {
        fonts.addFont(
          Future.value(
            ByteData.sublistView(
              File(
                '$sdk/bin/cache/artifacts/material_fonts/Roboto-$weight.ttf',
              ).readAsBytesSync(),
            ),
          ),
        );
      }
      await fonts.load();
      final icons = FontLoader('MaterialIcons')
        ..addFont(
          Future.value(
            ByteData.sublistView(
              File(
                '$sdk/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf',
              ).readAsBytesSync(),
            ),
          ),
        );
      await icons.load();
    });
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('proxmie/system_alerts'),
          (call) async =>
              call.method == 'permission' || call.method == 'requestPermission'
              ? true
              : null,
        );
    tester.view.devicePixelRatio = 1;
    const authPreview = bool.fromEnvironment('AUTH_PREVIEW');
    const factorPreview = bool.fromEnvironment('SECOND_FACTOR_PREVIEW');
    const phaseTwo = bool.fromEnvironment('PHASE_TWO_PREVIEW');
    const phaseThree = bool.fromEnvironment('PHASE_THREE_PREVIEW');
    const storagePreview = bool.fromEnvironment('STORAGE_PREVIEW');
    const phaseFive = bool.fromEnvironment('PHASE_FIVE_PREVIEW');
    const phaseTen = bool.fromEnvironment('PHASE_TEN_PREVIEW');
    const phaseEight = bool.fromEnvironment('PHASE_EIGHT_PREVIEW');
    const phaseSeven =
        bool.fromEnvironment('PHASE_SEVEN_PREVIEW') || phaseEight || phaseTen;
    const notificationsPreview =
        bool.fromEnvironment('NOTIFICATIONS_PREVIEW') || phaseSeven;
    final notificationStore = MemoryNotificationStore();
    if (phaseSeven) {
      notificationStore.ledger = phaseEight
          ? fixturePhaseEightHistory()
          : fixtureNotificationHistory();
    }
    final transport = phaseFive || notificationsPreview
        ? OperationFixtureTransport()
        : storagePreview
        ? StorageFixtureTransport()
        : phaseThree
        ? InventoryFixtureTransport()
        : FixtureTransport();
    if (factorPreview) transport.challenge = fixtureChallenge();
    final container = ProviderContainer(
      overrides: [
        notificationStoreProvider.overrideWithValue(notificationStore),
        if (phaseEight)
          backupObserverProvider.overrideWith(PreviewBackupObserver.new),
        if (phaseSeven) ...[
          notificationObservationsProvider.overrideWithValue(null),
          notificationClockProvider.overrideWithValue(
            () => DateTime.utc(2026, 10, 3, 12),
          ),
        ],
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()
            ..saved = factorPreview
                ? fixturePasswordConnection()
                : phaseThree ||
                      storagePreview ||
                      phaseFive ||
                      notificationsPreview
                ? fixtureConnection()
                : null,
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        if (phaseFive || notificationsPreview)
          operationStoreProvider.overrideWithValue(
            MemoryOperationStore()
              ..entries = notificationsPreview
                  ? [fixtureOperation(phase: OperationPhase.succeeded)]
                  : [],
          ),
      ],
    );
    if (factorPreview) {
      // Preview-only synthetic credential; never a production secret.
      (container.read(connectionStoreProvider) as MemoryConnectionStore).token =
          fixturePassword();
    }
    final boundaryKey = GlobalKey();
    await tester.pumpWidget(
      RepaintBoundary(
        key: boundaryKey,
        child: UncontrolledProviderScope(
          container: container,
          child: const ProxmieApp(),
        ),
      ),
    );
    final router = container.read(appRouterProvider);
    const previewOutput = String.fromEnvironment('PROXMIE_PREVIEW_DIRECTORY');
    final previewDirectory = Directory(
      previewOutput.isEmpty
          ? '${Directory.systemTemp.path}/proxmie-previews'
          : previewOutput,
    )..createSync(recursive: true);
    Future<void> capture(
      String name,
      String route,
      Size size, {
      Brightness brightness = Brightness.light,
      bool navigate = true,
      Finder? reveal,
    }) async {
      tester.view.physicalSize = size;
      tester.platformDispatcher.platformBrightnessTestValue = brightness;
      if (navigate) router.go(route);
      await tester.pumpAndSettle();
      if (reveal != null) {
        await tester.ensureVisible(reveal);
        await tester.pumpAndSettle();
      }
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 150)),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      await tester.runAsync(() async {
        final boundary =
            boundaryKey.currentContext!.findRenderObject()!
                as RenderRepaintBoundary;
        final output = await boundary.toImage(pixelRatio: 1.5);
        final bytes = await output.toByteData(format: ui.ImageByteFormat.png);
        File(
          '${previewDirectory.path}/$name.png',
        ).writeAsBytesSync(bytes!.buffer.asUint8List());
        output.dispose();
      });
    }

    if (phaseTen) {
      for (final dark in [false, true]) {
        await capture(
          'phase-ten-${dark ? 'dark' : 'light'}',
          '/settings/notifications',
          const Size(1440, 1100),
          brightness: dark ? Brightness.dark : Brightness.light,
        );
        await capture(
          'phase-ten-phone-${dark ? 'dark' : 'light'}',
          '/settings/notifications',
          const Size(390, 1400),
          brightness: dark ? Brightness.dark : Brightness.light,
        );
      }
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'phase-ten-scaled',
        '/settings/notifications',
        const Size(320, 1600),
        reveal: find.text('Send local preview'),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    } else if (factorPreview) {
      await capture('auth-2fa', '/', const Size(1440, 1000), navigate: false);
      await capture(
        'auth-2fa-dark',
        '/',
        const Size(1440, 1000),
        brightness: Brightness.dark,
        navigate: false,
      );
      await capture(
        'auth-2fa-phone',
        '/',
        const Size(390, 1000),
        navigate: false,
      );
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'auth-2fa-scaled',
        '/',
        const Size(320, 1200),
        navigate: false,
        reveal: find.byKey(const Key('second-factor-code')),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
      await tester.tap(find.text('Cancel sign-in'));
      await tester.pumpAndSettle();
    } else if (authPreview) {
      tester.view.physicalSize = const Size(1440, 1100);
      await tester.pumpAndSettle();
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tester.testTextInput.receiveAction(TextInputAction.next);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('Skip for now'));
      await tester.tap(find.text('Skip for now'));
      await capture('auth-token', '/', const Size(1440, 1100), navigate: false);
      await tester.ensureVisible(find.byKey(const Key('auth-password')));
      await tester.tap(find.byKey(const Key('auth-password')));
      await capture(
        'auth-password',
        '/',
        const Size(1440, 1100),
        navigate: false,
      );
      await capture(
        'auth-password-dark',
        '/',
        const Size(1440, 1100),
        brightness: Brightness.dark,
        navigate: false,
      );
      await capture(
        'auth-password-phone',
        '/',
        const Size(390, 1300),
        navigate: false,
      );
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'auth-password-scaled',
        '/',
        const Size(320, 1800),
        navigate: false,
        reveal: find.byKey(const Key('proxmox-password')),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    } else if (phaseEight) {
      await capture(
        'phase-eight-attention',
        AppRoutes.notifications,
        const Size(1440, 1300),
      );
      await tester.tap(find.textContaining('History ·'));
      await tester.pumpAndSettle();
      await tester.tap(
        find
            .ancestor(
              of: find.text('Backups'),
              matching: find.byType(ChoiceChip),
            )
            .first,
      );
      await capture(
        'phase-eight-history',
        AppRoutes.notifications,
        const Size(1440, 1500),
        navigate: false,
      );
      await capture(
        'phase-eight-history-dark',
        AppRoutes.notifications,
        const Size(1440, 1500),
        brightness: Brightness.dark,
        navigate: false,
      );
      await capture(
        'phase-eight-history-phone',
        AppRoutes.notifications,
        const Size(390, 1500),
        navigate: false,
      );
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'phase-eight-history-scaled',
        AppRoutes.notifications,
        const Size(320, 1700),
        navigate: false,
      );
      await capture(
        'phase-eight-history-scaled-evidence',
        AppRoutes.notifications,
        const Size(320, 1800),
        navigate: false,
        reveal: find.text('Backup task finished with warnings'),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
      await capture(
        'phase-eight-preferences',
        '/settings/notifications',
        const Size(1440, 1500),
        reveal: find.text('Backup and health monitoring'),
      );
      await capture(
        'phase-eight-preferences-dark',
        '/settings/notifications',
        const Size(1440, 1500),
        brightness: Brightness.dark,
        reveal: find.text('Backup and health monitoring'),
      );
      await capture(
        'phase-eight-preferences-phone',
        '/settings/notifications',
        const Size(390, 1600),
        reveal: find.text('Backup and health monitoring'),
      );
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'phase-eight-preferences-scaled',
        '/settings/notifications',
        const Size(320, 1600),
        reveal: find.text('Backup and health monitoring'),
      );
      await tester.ensureVisible(find.text('Backup-age expectations'));
      await tester.tap(find.text('Backup-age expectations'));
      await capture(
        'phase-eight-preferences-scaled-expectations',
        '/settings/notifications',
        const Size(320, 1600),
        reveal: find.text('Backup-age expectations'),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    } else if (phaseSeven) {
      await capture(
        'phase-seven-attention',
        AppRoutes.notifications,
        const Size(1440, 1400),
      );
      await tester.tap(find.textContaining('History ·'));
      await tester.pumpAndSettle();
      await capture(
        'phase-seven-history',
        AppRoutes.notifications,
        const Size(1440, 1500),
        navigate: false,
      );
      await capture(
        'phase-seven-history-dark',
        AppRoutes.notifications,
        const Size(1440, 1500),
        brightness: Brightness.dark,
        navigate: false,
      );
      await capture(
        'phase-seven-history-phone',
        AppRoutes.notifications,
        const Size(390, 1500),
        navigate: false,
      );
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'phase-seven-history-scaled',
        AppRoutes.notifications,
        const Size(320, 1600),
        navigate: false,
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
      await capture(
        'phase-seven-preferences',
        '/settings/notifications',
        const Size(1440, 1500),
      );
      await capture(
        'phase-seven-preferences-dark',
        '/settings/notifications',
        const Size(1440, 1500),
        brightness: Brightness.dark,
      );
      await capture(
        'phase-seven-preferences-phone',
        '/settings/notifications',
        const Size(390, 1600),
      );
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'phase-seven-preferences-scaled',
        '/settings/notifications',
        const Size(320, 1600),
      );
      await capture(
        'phase-seven-preferences-scaled-retention',
        '/settings/notifications',
        const Size(320, 1600),
        navigate: false,
        reveal: find.text('History retention'),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
      transport.response = fixtureResponse()
        ..['permissions'] = <String, dynamic>{};
      await container.read(liveConnectionProvider.notifier).reconnect();
      await capture(
        'phase-seven-limited-access',
        AppRoutes.notifications,
        const Size(1440, 1400),
      );
      notificationStore.failLoad = true;
      await container.read(notificationHistoryProvider.notifier).restore();
      await capture(
        'phase-seven-history-unavailable',
        AppRoutes.notifications,
        const Size(1440, 1400),
      );
      for (final problem in [
        NotificationStorageProblem.corrupt,
        NotificationStorageProblem.newer,
      ]) {
        notificationStore.loadProblem = problem;
        await container.read(notificationHistoryProvider.notifier).restore();
        await capture(
          'phase-seven-history-${problem.name}',
          AppRoutes.notifications,
          const Size(1440, 1400),
        );
      }
    } else if (notificationsPreview) {
      await capture(
        'notifications',
        AppRoutes.notifications,
        const Size(1440, 1400),
      );
      await capture(
        'notifications-dark',
        AppRoutes.notifications,
        const Size(1440, 1400),
        brightness: Brightness.dark,
      );
      await capture(
        'notifications-phone',
        AppRoutes.notifications,
        const Size(390, 1400),
      );
      await tester.tap(find.byKey(const Key('connection-status')));
      await tester.pumpAndSettle();
      await capture(
        'connection-refresh-popup',
        AppRoutes.notifications,
        const Size(390, 1400),
        navigate: false,
      );
      await tester.tap(find.byKey(const Key('connection-status')));
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      await capture(
        'notifications-scaled',
        AppRoutes.notifications,
        const Size(320, 1400),
      );
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    } else if (phaseFive) {
      await capture('guest-actions', '/guests/vm-100', const Size(1440, 1600));
      await tester.ensureVisible(find.byKey(const Key('guest-shutdown')));
      await tester.tap(find.byKey(const Key('guest-shutdown')));
      await tester.pumpAndSettle();
      await capture(
        'guest-confirmation',
        '/guests/vm-100',
        const Size(1440, 1000),
        navigate: false,
      );
      await tester.tap(find.byKey(const Key('confirm-guest-action')));
      await tester.pumpAndSettle();
      await capture(
        'guest-activity',
        '/guests/activity',
        const Size(1440, 1000),
      );
      await capture(
        'guest-activity-dark',
        '/guests/activity',
        const Size(1440, 1000),
        brightness: Brightness.dark,
      );
      await capture(
        'guest-actions-phone',
        '/guests/vm-100',
        const Size(390, 1400),
        reveal: find.byKey(const Key('guest-shutdown')),
      );
    } else if (storagePreview) {
      await capture(
        'storage-overview',
        '/home/storage',
        const Size(1440, 1200),
      );
      await capture(
        'storage-backups',
        '/home/storage/alpha/local',
        const Size(1440, 1600),
      );
      await capture(
        'storage-dark',
        '/home/storage/alpha/local',
        const Size(1440, 1600),
        brightness: Brightness.dark,
      );
      await capture(
        'storage-phone',
        '/home/storage/alpha/local',
        const Size(390, 1400),
      );
    } else if (phaseThree) {
      await capture('phase-three-home', '/home', const Size(1440, 1200));
      await capture('phase-three-nodes', '/nodes', const Size(1440, 1200));
      await capture('phase-three-guests', '/guests', const Size(1440, 1900));
      await capture(
        'phase-three-guests-dark',
        '/guests',
        const Size(1440, 1900),
        brightness: Brightness.dark,
      );
      await capture(
        'phase-three-guests-phone',
        '/guests',
        const Size(390, 1200),
        reveal: find.byKey(ValueKey('${fixtureConnection().id}/vm-100')),
      );
      await capture(
        'phase-three-details',
        '/guests/vm-100',
        const Size(1440, 1800),
      );
      await capture(
        'phase-three-dark',
        '/home',
        const Size(1440, 1200),
        brightness: Brightness.dark,
      );
      await capture('phase-three-phone', '/home', const Size(390, 844));
      (transport as InventoryFixtureTransport).resourceFailure =
          ConnectionProblem.unreachable;
      await container.read(liveInventoryProvider.notifier).refresh();
      await capture('phase-three-stale', '/guests', const Size(1440, 1400));
    } else if (phaseTwo) {
      await capture('phase-two-welcome', '/', const Size(1440, 1000));
      await tester.enterText(
        find.byKey(const Key('server-address')),
        'https://primary.example:8006',
      );
      await tester.testTextInput.receiveAction(TextInputAction.next);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('Skip for now'));
      await tester.tap(find.text('Skip for now'));
      await tester.pumpAndSettle();
      await capture('phase-two-token', '/', const Size(1440, 1000));
      final fixture = fixtureConnection();
      await container
          .read(liveConnectionProvider.notifier)
          .connectAndSave(
            name: fixture.name,
            primary: fixture.primary,
            kind: fixture.kind,
            localBackup: fixture.localBackup,
            credential: fixtureToken(),
          );
      await capture('phase-two-connected', '/home', const Size(1440, 1000));
      await capture('phase-two-phone', '/home', const Size(390, 844));
    } else {
      await capture('onboarding-welcome', '/', const Size(1440, 1000));
      await capture('onboarding-phone', '/', const Size(390, 1000));
      await capture(
        'onboarding-dark',
        '/',
        const Size(1440, 1000),
        brightness: Brightness.dark,
      );
      await capture('onboarding-settings', '/settings', const Size(1440, 1000));
    }
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
    container.dispose();
    tester.view.resetPhysicalSize();
    tester.view.resetDevicePixelRatio();
    tester.platformDispatcher.clearPlatformBrightnessTestValue();
  });
}
