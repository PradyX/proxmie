import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/console/domain/rfb.dart';
import 'package:proxmie/features/console/presentation/rfb_surface.dart';

class FakeConsoleController extends ConsoleController {
  FakeConsoleController(super.ref, super.target);

  RfbFramebuffer? fakeFramebuffer;
  final pointers = <(int, int, int)>[];
  final keys = <(int, bool)>[];
  final scrolls = <bool>[];
  String? typed;

  @override
  RfbFramebuffer? get framebuffer => fakeFramebuffer;

  @override
  void sendPointer({required int x, required int y, required int buttons}) =>
      pointers.add((x, y, buttons));

  @override
  void sendKey({required int keysym, required bool down}) =>
      keys.add((keysym, down));

  @override
  void sendScroll({required bool up, int notches = 1}) => scrolls.add(up);

  @override
  void sendCharacterKeys(String text) => typed = text;
}

void main() {
  const target = ConsoleTarget(
    'connection',
    'alpha',
    GuestKind.vm,
    100,
    ConsoleMode.graphical,
  );

  Future<FakeConsoleController> pumpConsole(
    WidgetTester tester, {
    RfbFramebuffer? framebuffer,
  }) async {
    late FakeConsoleController controller;
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          consoleSessionProvider(target).overrideWith((ref) {
            controller = FakeConsoleController(ref, target)
              ..fakeFramebuffer = framebuffer;
            return controller;
          }),
        ],
        child: MaterialApp(
          home: Scaffold(
            body: Column(
              children: [
                RfbKeyBar(target: target, enabled: true),
                Expanded(child: RfbSurface(target: target, enabled: true)),
              ],
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    return controller;
  }

  /// Pinches the surface between two fingers and settles it.
  Future<void> pinch(
    WidgetTester tester, {
    required Offset from,
    required Offset to,
  }) async {
    final focus = tester.getRect(find.byType(RfbSurface)).center;
    final first = await tester.startGesture(from);
    final second = await tester.startGesture(to);
    await tester.pump();
    // Spread (or close) the fingers about the middle of the surface.
    await first.moveTo(focus - (focus - from) * 2);
    await second.moveTo(focus + (focus - from) * 2);
    await tester.pump();
    await first.up();
    await second.up();
    await tester.pumpAndSettle();
  }

  testWidgets('a pinch zooms the view and Fit returns it to the screen', (
    tester,
  ) async {
    final controller = await pumpConsole(
      tester,
      framebuffer: RfbFramebuffer(4, 4),
    );
    final rect = tester.getRect(find.byType(RfbSurface));
    final scale = math.min(rect.width / 4, rect.height / 4);
    final origin = Offset(
      rect.left + (rect.width - 4 * scale) / 2,
      rect.top + (rect.height - 4 * scale) / 2,
    );
    // The 4x4 display is letterboxed, so this point is outside it.
    final margin = Offset(rect.left + 60, rect.center.dy);
    await tester.tapAt(rect.center);
    await tester.pumpAndSettle();
    final middle = controller.pointers.first;
    expect(middle, (2, 2, 1));
    controller.pointers.clear();
    await tester.tapAt(margin);
    await tester.pumpAndSettle();
    expect(controller.pointers, isEmpty);

    // Zooming in is a view gesture: no zoom chip before it, and no pointer
    // button held inside the guest while the fingers are down.
    expect(find.byKey(const Key('rfb-fit')), findsNothing);
    await pinch(
      tester,
      from: rect.center - const Offset(60, 0),
      to: rect.center + const Offset(60, 0),
    );
    // Only the first finger's own press was ever held: the zoom itself never
    // drags anything inside the guest, and it releases what it found pressed.
    final held = controller.pointers.where((p) => p.$3 != 0).toList();
    expect(held, hasLength(1));
    expect(held.single, controller.pointers.first);
    expect(controller.pointers.last.$3, 0);
    expect(find.byKey(const Key('rfb-fit')), findsOneWidget);

    // The guest pixel under the fingers is the same one afterwards: a zoom is
    // a lens on the screen, not a scroll of it.
    controller.pointers.clear();
    await tester.tapAt(rect.center);
    await tester.pumpAndSettle();
    expect(controller.pointers.first, middle);

    // And the letterboxed edge is part of the display once zoomed in.
    controller.pointers.clear();
    await tester.tapAt(margin);
    await tester.pumpAndSettle();
    expect(controller.pointers.first.$1, 0);
    expect(controller.pointers.first.$3, 1);

    // Fit is one tap away and puts the mapping back exactly where it was.
    controller.pointers.clear();
    await tester.tap(find.byKey(const Key('rfb-fit')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('rfb-fit')), findsNothing);
    await tester.tapAt(margin);
    await tester.pumpAndSettle();
    expect(controller.pointers, isEmpty);
    await tester.tapAt(rect.center);
    await tester.pumpAndSettle();
    expect(controller.pointers.first, middle);
    expect(scale, greaterThan(0));
    expect(origin.dx, isNotNull);
  });

  testWidgets('pinching out never shrinks the guest below its own screen', (
    tester,
  ) async {
    final controller = await pumpConsole(
      tester,
      framebuffer: RfbFramebuffer(4, 4),
    );
    final rect = tester.getRect(find.byType(RfbSurface));
    await pinch(
      tester,
      from: rect.center - const Offset(60, 0),
      to: rect.center + const Offset(60, 0),
    );
    expect(find.byKey(const Key('rfb-fit')), findsOneWidget);
    // Bringing the fingers back together returns to fit rather than past it.
    final first = await tester.startGesture(rect.center - const Offset(80, 0));
    final second = await tester.startGesture(rect.center + const Offset(80, 0));
    await tester.pump();
    await first.moveTo(rect.center - const Offset(10, 0));
    await tester.pump();
    await second.moveTo(rect.center + const Offset(10, 0));
    await tester.pump();
    await first.up();
    await second.up();
    await tester.pumpAndSettle();
    // Fit again: the middle of the box is the middle of a 4x4 display.
    controller.pointers.clear();
    await tester.tapAt(rect.center);
    await tester.pumpAndSettle();
    expect(controller.pointers.first, (2, 2, 1));
  });

  testWidgets('a tap maps the surface position onto the framebuffer', (
    tester,
  ) async {
    final controller = await pumpConsole(
      tester,
      framebuffer: RfbFramebuffer(2, 2),
    );
    expect(find.byType(RfbSurface), findsOneWidget);
    final rect = tester.getRect(find.byType(RfbSurface));
    await tester.tapAt(rect.center);
    await tester.pumpAndSettle();
    // The 2x2 display is scaled to fit, so its centre is pixel (1, 1).
    expect(controller.pointers.first, (1, 1, 1));
    expect(controller.pointers.last, (1, 1, 0));
  });

  testWidgets('the key bar sends named keys and reviewed text', (tester) async {
    final controller = await pumpConsole(
      tester,
      framebuffer: RfbFramebuffer(2, 2),
    );
    await tester.tap(find.byKey(const Key('console-key-Esc')));
    await tester.pumpAndSettle();
    expect(controller.keys, [(RfbKeys.escape, true), (RfbKeys.escape, false)]);

    await tester.ensureVisible(find.byKey(const Key('console-key-CtrlAltDel')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('console-key-CtrlAltDel')));
    await tester.pumpAndSettle();
    expect(controller.keys.sublist(2), [
      (RfbKeys.controlLeft, true),
      (RfbKeys.altLeft, true),
      (RfbKeys.delete, true),
      (RfbKeys.delete, false),
      (RfbKeys.altLeft, false),
      (RfbKeys.controlLeft, false),
    ]);

    await tester.ensureVisible(find.byKey(const Key('console-key-Type')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('console-key-Type')));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const Key('rfb-type-text')), 'ls\n');
    await tester.tap(find.byKey(const Key('rfb-type-confirm')));
    await tester.pumpAndSettle();
    expect(controller.typed, 'ls\n');
  });

  testWidgets('a disabled surface sends nothing', (tester) async {
    late FakeConsoleController controller;
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          consoleSessionProvider(target).overrideWith((ref) {
            controller = FakeConsoleController(ref, target)
              ..fakeFramebuffer = RfbFramebuffer(2, 2);
            return controller;
          }),
        ],
        child: const MaterialApp(
          home: Scaffold(
            body: SizedBox(
              width: 400,
              height: 400,
              child: RfbSurface(target: target, enabled: false),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tapAt(const Offset(200, 200));
    await tester.pumpAndSettle();
    expect(controller.pointers, isEmpty);
    expect(find.byKey(const Key('console-key-Esc')), findsNothing);
  });

  testWidgets('no display yet waits instead of inventing a picture', (
    tester,
  ) async {
    final controller = await pumpConsole(tester);
    expect(controller.pointers, isEmpty);
    expect(find.text('Waiting for the VM display…'), findsOneWidget);
    final framebuffer = RfbFramebuffer(2, 2);
    expect(framebuffer.pixels, Uint8List(16));
  });
}
