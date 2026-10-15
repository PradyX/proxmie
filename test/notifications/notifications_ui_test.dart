import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import '../guest_reuse/fixtures.dart' show MemoryReuseStore;
import '../guest_management/fixtures.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import '../scripts/fixtures.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import '../notifications/fixtures.dart';
import 'dart:async';
import 'package:flutter/material.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import '../scripts/installation_fixtures.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/notifications/application/notification_feed.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/presentation/notification_preferences_page.dart';
import 'package:proxmie/features/notifications/presentation/notification_timeline.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import '../provisioning/fixtures.dart';
import '../connections/helpers.dart';
import '../inventory/fixtures.dart';
import '../operations/fixtures.dart';

void main() {
  late ProviderContainer container;
  late OperationFixtureTransport transport;
  Future<void> boot(
    WidgetTester tester, {
    bool saved = true,
    bool healthy = false,
    OperationPhase? phase,
    NotificationLedger? history,
    bool unreadableHistory = false,
    NotificationStorageProblem historyProblem =
        NotificationStorageProblem.access,
  }) async {
    tester.view.physicalSize = const Size(1280, 1000);
    tester.view.devicePixelRatio = 1;
    transport = OperationFixtureTransport();
    if (healthy) {
      transport.data = resourceFixture()
          .where((row) => row['node'] != 'beta')
          .toList();
    }
    final journal = MemoryOperationStore();
    if (phase != null) journal.entries = [fixtureOperation(phase: phase)];
    container = ProviderContainer(
      overrides: [
        guestReuseStoreProvider.overrideWithValue(MemoryReuseStore()),
        companionPrefProvider.overrideWithValue(CatalogPrefStore()),
        installationStoreProvider.overrideWithValue(MemoryInstallationStore()),
        notificationStoreProvider.overrideWithValue(
          MemoryNotificationStore()
            ..ledger = history ?? const NotificationLedger()
            ..failLoad = unreadableHistory
            ..loadProblem = historyProblem,
        ),
        notificationClockProvider.overrideWithValue(
          () => DateTime.utc(2026, 10, 3, 12),
        ),
        if (history != null)
          notificationObservationsProvider.overrideWithValue(null),
        liveConnectionsSupportedProvider.overrideWithValue(true),
        connectionStoreProvider.overrideWithValue(
          MemoryConnectionStore()..saved = saved ? fixtureConnection() : null,
        ),
        proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
        operationStoreProvider.overrideWithValue(journal),
        provisioningStoreProvider.overrideWithValue(MemoryProvisioningStore()),
        guestChangeStoreProvider.overrideWithValue(MemoryChanges()),
        inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
      ],
    );
    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const ProxmieApp(),
      ),
    );
    await tester.pumpAndSettle();
  }

  void expectBadge(WidgetTester tester, int count) {
    final button = find.byKey(const Key('notifications-button'));
    final owner = container.read(liveConnectionProvider).saved?.id;
    final unread = container
        .read(notificationHistoryProvider)
        .ledger
        .events
        .where((e) => e.connectionId == owner && !e.read)
        .length;
    expect(
      tester.widget<IconButton>(button).tooltip,
      count == 0 && unread > 0
          ? 'Notifications · $unread unread events'
          : count == 0
          ? 'Notifications'
          : 'Notifications · $count item needs attention',
    );
    expect(
      tester
          .widget<Badge>(
            find.descendant(of: button, matching: find.byType(Badge)),
          )
          .isLabelVisible,
      count > 0 || unread > 0,
    );
    expect(
      container.read(notificationFeedProvider).attention,
      hasLength(count),
    );
  }

  Future<void> tap(WidgetTester tester, Finder target) async {
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    await tester.tap(target);
    await tester.pumpAndSettle();
  }

  void check(String name, Future<void> Function(WidgetTester) body) {
    testWidgets(name, (tester) async {
      try {
        await body(tester);
      } finally {
        await tester.pumpWidget(const SizedBox());
        await tester.pump();
        container.dispose();
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
        tester.platformDispatcher.clearTextScaleFactorTestValue();
        tester.platformDispatcher.clearPlatformBrightnessTestValue();
      }
    });
  }

  check(
    'bell replaces toolbar refresh and opens current warnings without another request',
    (tester) async {
      await boot(tester);
      expect(find.byKey(const Key('resource-refresh')), findsNothing);
      final reads = transport.resourceReads.length;
      expect(
        container.read(notificationFeedProvider).attention.single.id,
        'offline-nodes',
      );
      expect(
        tester
            .widget<IconButton>(find.byKey(const Key('notifications-button')))
            .tooltip,
        'Notifications · 1 item needs attention',
      );
      await tap(tester, find.byKey(const Key('notifications-button')));
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        AppRoutes.notifications,
      );
      expect(find.text('1 node is offline.'), findsOneWidget);
      expect(transport.resourceReads, hasLength(reads));
      await tap(tester, find.text('View nodes'));
      expect(find.text('The heart of your lab.'), findsOneWidget);
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'unread history appears in the bell and opens History from every main route',
    (tester) async {
      await boot(tester, healthy: true, history: fixtureNotificationHistory());
      final owner = fixtureConnection().id;
      final unread = container
          .read(notificationHistoryProvider)
          .ledger
          .events
          .where((e) => e.connectionId == owner && !e.read)
          .length;
      expect(unread, greaterThan(0));
      for (final route in ['/home', '/settings', '/connections']) {
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        final bell = find.byKey(const Key('notifications-button'));
        expect(
          tester.widget<IconButton>(bell).tooltip,
          'Notifications · $unread unread events',
        );
        expect(
          find.descendant(of: bell, matching: find.text('$unread')),
          findsOneWidget,
        );
        await tap(tester, bell);
        expect(
          container
              .read(appRouterProvider)
              .routeInformationProvider
              .value
              .uri
              .queryParameters['view'],
          'history',
        );
        final historyTab = tester.widget<Semantics>(
          find
              .descendant(
                of: find.byKey(const Key('notification-view-history')),
                matching: find.byWidgetPredicate(
                  (widget) =>
                      widget is Semantics && widget.properties.selected != null,
                ),
              )
              .first,
        );
        expect(historyTab.properties.selected, true);
        expect(find.byTooltip('Mark all read'), findsOneWidget);
        await tap(tester, find.byKey(const Key('notification-view-current')));
        expect(
          container
              .read(appRouterProvider)
              .routeInformationProvider
              .value
              .uri
              .queryParameters['view'],
          isNull,
        );
        await tap(tester, bell);
        expect(find.byTooltip('Mark all read'), findsOneWidget);
      }
      expect(transport.posts, isEmpty);
    },
  );

  check('resuming loads history committed by a background engine', (
    tester,
  ) async {
    await boot(tester, healthy: true, history: const NotificationLedger());
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pumpAndSettle();
    final store =
        container.read(notificationStoreProvider) as MemoryNotificationStore;
    store.ledger = fixtureNotificationHistory();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(
      container.read(notificationHistoryProvider).ledger.events.length,
      store.ledger.events.length,
    );
    expect(
      container.read(notificationHistoryProvider).ledger.events,
      isNotEmpty,
    );
    await tap(tester, find.byKey(const Key('notifications-button')));
    expect(find.byTooltip('Mark all read'), findsOneWidget);
  });

  check(
    'fresh healthy data keeps the bell empty on Home, Settings, Servers and Notifications',
    (tester) async {
      await boot(tester, healthy: true);
      expectBadge(tester, 0);
      for (final route in ['/settings', '/connections']) {
        final reads = transport.resourceReads.length;
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expect(container.read(liveInventoryProvider).monitoring, isFalse);
        expectBadge(tester, 0);
        expect(transport.resourceReads, hasLength(reads));
        await tap(tester, find.byKey(const Key('notifications-button')));
        expectBadge(tester, 0);
        expect(
          find.text('Nothing needs your attention right now.'),
          findsOneWidget,
        );
        expect(transport.resourceReads, hasLength(reads + 1));
      }
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'a genuine offline-node warning stays consistent across paused routes and the inbox',
    (tester) async {
      await boot(tester);
      for (final route in ['/settings', '/connections']) {
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expectBadge(tester, 1);
        expect(
          container.read(notificationFeedProvider).attention.single.id,
          'offline-nodes',
        );
        await tap(tester, find.byKey(const Key('notifications-button')));
        expectBadge(tester, 1);
        expect(find.text('1 node is offline.'), findsOneWidget);
      }
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'paused data expires without fetching and its warning remains until a new read succeeds',
    (tester) async {
      await boot(tester, healthy: true);
      container.read(appRouterProvider).go('/settings');
      await tester.pumpAndSettle();
      final reads = transport.resourceReads.length;
      await tester.pump(const Duration(minutes: 2));
      expectBadge(tester, 0);
      await tester.pump(const Duration(minutes: 1));
      expectBadge(tester, 1);
      expect(
        container.read(notificationFeedProvider).attention.single.id,
        'stale-inventory',
      );
      expect(transport.resourceReads, hasLength(reads));
      final response = Completer<Object?>();
      transport.pendingResources = response;
      await tap(tester, find.byKey(const Key('notifications-button')));
      expect(container.read(liveInventoryProvider).loading, isTrue);
      expectBadge(tester, 1);
      expect(find.text('Your resource data is last-known.'), findsOneWidget);
      response.complete(transport.data);
      await tester.pumpAndSettle();
      expectBadge(tester, 0);
      expect(
        find.text('Nothing needs your attention right now.'),
        findsOneWidget,
      );
      expect(transport.resourceReads, hasLength(reads + 1));
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'refresh lives in the connection popup and resumes Home reads from Settings',
    (tester) async {
      await boot(tester);
      await tap(tester, find.byKey(const Key('connection-status')));
      final refresh = find.byKey(const Key('resource-refresh'));
      expect(
        tester.getTopLeft(refresh).dy,
        greaterThan(tester.getBottomLeft(find.byType(AppBar)).dy),
      );
      expect(find.textContaining('Updated '), findsOneWidget);
      final reads = transport.resourceReads.length;
      await tap(tester, refresh);
      expect(transport.resourceReads, hasLength(reads + 1));
      await tap(tester, find.byKey(const Key('connection-status')));
      container.read(appRouterProvider).go('/settings');
      await tester.pumpAndSettle();
      expect(container.read(liveInventoryProvider).monitoring, isFalse);
      final paused = transport.resourceReads.length;
      await tap(tester, find.byKey(const Key('connection-status')));
      expect(find.text('Open Home and refresh'), findsOneWidget);
      await tap(tester, refresh);
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        '/home',
      );
      expect(transport.resourceReads, hasLength(paused + 1));
      expect(container.read(liveInventoryProvider).monitoring, isTrue);
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'unknown operations link to Activity; page and popup fit a scaled phone in both themes',
    (tester) async {
      await boot(tester, phase: OperationPhase.uncertain);
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        container.read(appRouterProvider).go(AppRoutes.notifications);
        await tester.pumpAndSettle();
        expect(find.text('VM 100 · alpha · Outcome unknown'), findsOneWidget);
        expect(find.textContaining('will not resubmit'), findsOneWidget);
        await tap(tester, find.byKey(const Key('connection-status')));
        await tester.ensureVisible(find.byKey(const Key('resource-refresh')));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await tap(tester, find.byKey(const Key('connection-status')));
        await tap(tester, find.text('View activity'));
        expect(find.text('Following things through.'), findsOneWidget);
      }
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'history read, filters, dismissal and clear leave current attention and the journal intact',
    (tester) async {
      await boot(
        tester,
        history: fixtureNotificationHistory(),
        phase: OperationPhase.succeeded,
      );
      final originalJournal = container.read(operationsProvider).entries;
      container.read(appRouterProvider).go(AppRoutes.notifications);
      await tester.pumpAndSettle();
      expectBadge(tester, 1);
      await tap(tester, find.byKey(const Key('notification-filters')));
      await tap(tester, find.widgetWithText(ChoiceChip, 'Critical'));
      expect(
        find.text('No current issues match these filters.'),
        findsOneWidget,
      );
      expectBadge(tester, 1);
      await tap(tester, find.text('All severities'));
      await tap(tester, find.textContaining('History ·'));
      await tap(tester, find.text('Resources couldn’t refresh'));
      await tap(tester, find.text('Task & observation details'));
      expect(
        find.text(
          'Monitoring gap: changes between observations may have been missed.',
        ),
        findsWidgets,
      );
      expect(find.text('Category muted when observed'), findsOneWidget);
      await tap(tester, find.byTooltip('Mark all read'));
      expect(
        container
            .read(notificationHistoryProvider)
            .ledger
            .events
            .every((e) => e.read),
        isTrue,
      );
      expectBadge(tester, 1);
      await tap(tester, find.widgetWithText(ChoiceChip, 'Resources'));
      expect(find.text('Resources couldn’t refresh'), findsOneWidget);
      expect(find.text('Power task completed successfully'), findsNothing);
      await tap(tester, find.text('All categories'));
      await tap(tester, find.text('Power actions').first);
      await tap(tester, find.text('Power task completed successfully'));
      await tap(tester, find.text('View VM'));
      expect(
        container
            .read(appRouterProvider)
            .routeInformationProvider
            .value
            .uri
            .path,
        '/guests/vm-100',
      );
      container.read(appRouterProvider).go(AppRoutes.notifications);
      await tester.pumpAndSettle();
      await tap(tester, find.text('History'));
      await tap(
        tester,
        find
            .descendant(
              of: find.byType(NotificationTimeline),
              matching: find.byType(ExpansionTile),
            )
            .first,
      );
      await tap(tester, find.text('Remove from history').first);
      expect(
        container.read(notificationHistoryProvider).ledger.events,
        hasLength(4),
      );
      expectBadge(tester, 1);
      await tap(tester, find.byTooltip('Clear history'));
      await tap(
        tester,
        find.descendant(
          of: find.byType(AlertDialog),
          matching: find.text('Clear history'),
        ),
      );
      expect(
        container.read(notificationHistoryProvider).ledger.events,
        isEmpty,
      );
      expect(
        container.read(notificationHistoryProvider).ledger.checkpoints,
        isNotEmpty,
      );
      expect(container.read(operationsProvider).entries, originalJournal);
      expectBadge(tester, 1);
      await tap(tester, find.byKey(const Key('notification-view-current')));
      expect(find.text('1 node is offline.'), findsOneWidget);
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'preferences persist per server, remain separate from attention and fit a scaled phone',
    (tester) async {
      await boot(tester, history: fixtureNotificationHistory());
      container.read(appRouterProvider).go('/settings/notifications');
      await tester.pumpAndSettle();
      expect(find.byType(NotificationPreferencesPage), findsOneWidget);
      await tap(tester, find.widgetWithText(SwitchListTile, 'Connection'));
      var preferences = container
          .read(notificationHistoryProvider)
          .ledger
          .preferences[fixtureConnection().id]!;
      expect(preferences.muted, contains(NoticeCategory.connection));
      expectBadge(tester, 1);
      await tap(tester, find.text('Critical'));
      await tap(tester, find.text('Snooze 15 minutes'));
      await tap(tester, find.text('Maintenance for 1 hour'));
      await tap(tester, find.widgetWithText(SwitchListTile, 'Use quiet hours'));
      await tap(tester, find.text('7 days'));
      preferences = container
          .read(notificationHistoryProvider)
          .ledger
          .preferences[fixtureConnection().id]!;
      expect(preferences.minimum, NoticeSeverity.critical);
      expect(preferences.snoozedUntil, DateTime.utc(2026, 10, 3, 12, 15));
      expect(preferences.maintenanceUntil, DateTime.utc(2026, 10, 3, 13));
      expect(preferences.quietHours, isTrue);
      expect(preferences.criticalBypass, isFalse);
      expect(preferences.retentionDays, 7);
      final persisted =
          (container.read(notificationStoreProvider) as MemoryNotificationStore)
              .ledger;
      expect(persisted.preferences[fixtureConnection().id]!.quietHours, isTrue);
      tester.view.physicalSize = const Size(320, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      for (final brightness in Brightness.values) {
        tester.platformDispatcher.platformBrightnessTestValue = brightness;
        await tester.pumpAndSettle();
        for (final title in [
          'A quieter companion.',
          'Categories and severity',
          'Take a break',
          'Quiet hours',
          'History retention',
        ]) {
          await tester.ensureVisible(find.text(title));
          await tester.pumpAndSettle();
          expect(tester.takeException(), isNull);
        }
      }
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'unreadable history has matching badge and recovery guidance on every route',
    (tester) async {
      await boot(tester, healthy: true, unreadableHistory: true);
      for (final route in [
        '/home',
        '/settings',
        '/connections',
        '/home/notifications',
        '/settings/notifications',
      ]) {
        container.read(appRouterProvider).go(route);
        await tester.pumpAndSettle();
        expectBadge(tester, 1);
        expect(
          container.read(notificationFeedProvider).attention.single.id,
          'notification-store',
        );
      }
      expect(find.text('Retry history'), findsOneWidget);
      await tap(tester, find.text('Retry history'));
      expect(container.read(notificationHistoryProvider).failure, isTrue);
      (container.read(notificationStoreProvider) as MemoryNotificationStore)
              .failLoad =
          false;
      await tap(tester, find.text('Retry history'));
      expectBadge(tester, 0);
      expect(transport.posts, isEmpty);
    },
  );

  for (final problem in [
    NotificationStorageProblem.corrupt,
    NotificationStorageProblem.newer,
  ]) {
    check(
      '${problem.name} history has specific guidance and cannot erase the retained store',
      (tester) async {
        await boot(
          tester,
          healthy: true,
          unreadableHistory: true,
          historyProblem: problem,
        );
        container.read(appRouterProvider).go(AppRoutes.notifications);
        await tester.pumpAndSettle();
        await tap(tester, find.text('History'));
        expect(
          find.text(NotificationStorageFailure(problem).explanation),
          findsOneWidget,
        );
        expectBadge(tester, 1);
        expect(
          (container.read(notificationStoreProvider) as MemoryNotificationStore)
              .writes,
          0,
        );
        expect(container.read(notificationHistoryProvider).problem, problem);
        expect(container.read(notificationHistoryProvider).ready, isFalse);
        expect(transport.posts, isEmpty);
      },
    );
  }

  check(
    'history stops collecting while hidden and survives disconnect until explicit removal',
    (tester) async {
      await boot(tester, history: fixtureNotificationHistory());
      final store =
          container.read(notificationStoreProvider) as MemoryNotificationStore;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
      await tester.pumpAndSettle();
      final writes = store.writes;
      await tester.pump(const Duration(minutes: 4));
      expect(store.writes, writes);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      container.read(appRouterProvider).go('/connections');
      await tester.pumpAndSettle();
      await tap(tester, find.text('Disconnect'));
      expect(store.ledger.events, hasLength(5));
      await tap(tester, find.text('Remove connection'));
      expect(
        find.textContaining(
          'notification preferences and local notification/operation history',
        ),
        findsOneWidget,
      );
      await tap(tester, find.text('Remove saved data'));
      expect(container.read(liveConnectionProvider).saved, isNull);
      expect(store.ledger.events, isEmpty);
      expect(store.ledger.preferences, isEmpty);
      expect(store.ledger.checkpoints, isEmpty);
      expect(transport.posts, isEmpty);
    },
  );

  check(
    'backup history shows original timing, generic scope and a dedicated category',
    (tester) async {
      await boot(tester, healthy: true, history: fixturePhaseEightHistory());
      container.read(appRouterProvider).go('/home/notifications');
      await tester.pumpAndSettle();
      await tap(tester, find.textContaining('History ·'));
      await tap(tester, find.byKey(const Key('notification-filters')));
      await tap(
        tester,
        find
            .ancestor(
              of: find.text('Backups'),
              matching: find.byType(ChoiceChip),
            )
            .first,
      );
      expect(find.text('Backup task finished with warnings'), findsOneWidget);
      expect(
        find.text('Guest ID 100 · alpha · Duration 3 min'),
        findsOneWidget,
      );
      expect(find.text('Backup task outcome is unknown'), findsOneWidget);
      expect(find.text('Power task completed successfully'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );
  check(
    'opt-in health thresholds persist and selected guests survive a reload',
    (tester) async {
      await boot(tester, healthy: true);
      container.read(appRouterProvider).go('/settings/notifications');
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('Alert on storage pressure'));
      final row = find
          .ancestor(
            of: find.text('Alert on storage pressure'),
            matching: find.byType(Row),
          )
          .first;
      await tap(
        tester,
        find.descendant(of: row, matching: find.byType(Switch)),
      );
      expect(
        container
            .read(notificationHistoryProvider)
            .ledger
            .preferences[fixtureConnection().id]!
            .health
            .storagePressure,
        true,
      );
      await tap(tester, find.text('VM/LXC state changes'));
      final guest = find
          .ancestor(of: find.text('VM 100 · Atlas'), matching: find.byType(Row))
          .first;
      await tap(
        tester,
        find.descendant(of: guest, matching: find.byType(Switch)),
      );
      await container.read(notificationHistoryProvider.notifier).restore();
      await tester.pumpAndSettle();
      expect(
        container
            .read(notificationHistoryProvider)
            .ledger
            .preferences[fixtureConnection().id]!
            .health
            .stateGuests,
        {'vm-100'},
      );
      expect(tester.takeException(), isNull);
    },
  );

  check('no saved server uses an honest empty state and setup link', (
    tester,
  ) async {
    await boot(tester, saved: false);
    container.read(appRouterProvider).go(AppRoutes.notifications);
    await tester.pumpAndSettle();
    expect(find.text('Your lab’s updates will appear here.'), findsOneWidget);
    await tap(tester, find.byKey(const Key('connection-status')));
    expect(find.byKey(const Key('resource-refresh')), findsNothing);
    await tap(tester, find.byKey(const Key('connection-status')));
    await tap(tester, find.text('Connect your server'));
    expect(find.byKey(const Key('server-address')), findsOneWidget);
    expect(transport.resourceReads, isEmpty);
  });
}
