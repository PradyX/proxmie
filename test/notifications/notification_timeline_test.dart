import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/notifications/presentation/notification_labels.dart';
import 'package:proxmie/features/notifications/presentation/notification_timeline.dart';

NoticeEvent event(
  String id,
  EventCode code,
  DateTime observed, {
  DateTime? task,
}) => NoticeEvent(
  id: id,
  connectionId: 'synthetic-connection',
  source: 'synthetic-$id',
  code: code,
  observedAt: observed,
  occurredAt: task,
  evidence: task == null
      ? EventEvidence.inventoryObservation
      : EventEvidence.backupTask,
  decision: AlertDecision.belowSeverity,
  gap: true,
  scope: const EventScope(node: 'synthetic-node', guestId: 200),
);

void main() {
  final now = DateTime(2026, 10, 15, 12);
  final task = DateTime(2026, 10, 9, 2, 33);
  final backup = event(
    'backup',
    EventCode.backupSucceeded,
    DateTime(2026, 10, 15, 0, 5),
    task: task,
  );
  final yesterday = event(
    'connection',
    EventCode.connected,
    DateTime(2026, 10, 14, 23, 55),
  );
  final recent = event(
    'resources',
    EventCode.memoryNormal,
    DateTime(2026, 10, 15, 11),
  );
  final events = [yesterday, backup, recent];

  Future<void> pump(
    WidgetTester tester, {
    Brightness brightness = Brightness.light,
    SurfaceStyle surface = SurfaceStyle.solid,
    double textScale = 1,
  }) async {
    final material = MaterialTheme(
      ThemeData.light().textTheme,
      surfaceStyle: surface,
    );
    await tester.pumpWidget(
      ProviderScope(
        child: MaterialApp(
          theme: brightness == Brightness.light
              ? material.light()
              : material.dark(),
          home: Scaffold(
            body: MediaQuery(
              data: MediaQueryData(textScaler: TextScaler.linear(textScale)),
              child: SingleChildScrollView(
                padding: const EdgeInsets.all(16),
                child: NotificationTimeline(
                  events: events,
                  now: now,
                  enabled: false,
                ),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> tap(WidgetTester tester, Finder finder) async {
    await tester.ensureVisible(finder);
    await tester.pumpAndSettle();
    await tester.tap(finder);
    await tester.pumpAndSettle();
  }

  testWidgets(
    'groups and orders by local observation time, keeping old task time in details',
    (tester) async {
      tester.view.physicalSize = const Size(900, 1400);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await pump(tester);
      expect(find.text('Today · Oct 15'), findsOneWidget);
      expect(find.text('Yesterday · Oct 14'), findsOneWidget);
      expect(find.text('Oct 9, 2026'), findsNothing);
      expect(
        tester.getTopLeft(find.text(recent.code.title)).dy,
        lessThan(tester.getTopLeft(find.text(backup.code.title)).dy),
      );
      expect(
        tester.getTopLeft(find.text(backup.code.title)).dy,
        lessThan(tester.getTopLeft(find.text(yesterday.code.title)).dy),
      );
      expect(find.text(backup.code.message), findsNothing);
      await tap(tester, find.text(backup.code.title));
      expect(find.text(backup.code.message), findsOneWidget);
      expect(find.text('Task state recorded ${localTime(task)}'), findsNothing);
      await tap(tester, find.text('Task & observation details'));
      expect(
        find.text('Observed ${localTime(backup.observedAt)}'),
        findsOneWidget,
      );
      expect(
        find.text('Task state recorded ${localTime(task)}'),
        findsOneWidget,
      );
      expect(find.text('Below selected alert severity'), findsOneWidget);
      expect(
        find.text(
          'Monitoring gap: changes between observations may have been missed.',
        ),
        findsOneWidget,
      );
      final removal = tester.widget<TextButton>(
        find.widgetWithText(TextButton, 'Remove from history'),
      );
      expect(removal.onPressed, isNull);
      await tap(tester, find.text(backup.code.title));
      expect(find.text(backup.code.message), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'expanded timeline fits a 320px phone at 200% text in both themes and surface styles',
    (tester) async {
      tester.view.physicalSize = const Size(320, 1000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      for (final brightness in Brightness.values) {
        for (final surface in SurfaceStyle.values) {
          await tester.pumpWidget(const SizedBox());
          await pump(
            tester,
            brightness: brightness,
            surface: surface,
            textScale: 2,
          );
          await tap(tester, find.text(backup.code.title));
          await tap(tester, find.text('Task & observation details'));
          await tester.ensureVisible(
            find.text('Below selected alert severity'),
          );
          await tester.pumpAndSettle();
          expect(
            tester.takeException(),
            isNull,
            reason: '$brightness / $surface',
          );
        }
      }
    },
  );
}
