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
                Expanded(
                  child: RfbSurface(target: target, enabled: true),
                ),
              ],
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    return controller;
  }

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
