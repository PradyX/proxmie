import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/console/domain/rfb.dart';
import 'package:proxmie/features/console/presentation/console_key_tile.dart';
import 'package:proxmie/features/console/presentation/console_controls.dart';
import 'package:proxmie/features/console/presentation/rfb_surface.dart';
import 'package:proxmie/features/console/presentation/terminal_zoom.dart';
import 'package:xterm2/xterm.dart';

class RecordingController extends ConsoleController {
  RecordingController(super.ref, super.target);

  final sent = <String>[];

  /// Every RFB key event the surface or the keyboard emitted, in order.
  final keys = <(int, bool)>[];

  /// Every reviewed chunk of text sent as key presses.
  final typed = <String>[];

  @override
  void sendText(String text) => sent.add(text);

  @override
  void sendKey({required int keysym, required bool down}) =>
      keys.add((keysym, down));

  @override
  void sendCharacterKeys(String text) => typed.add(text);

  /// Drives the phases the full-screen view branches on.
  void phase(ConsolePhase phase) => state = ConsoleState(phase: phase);
}

void main() {
  const target = ConsoleTarget(
    'connection',
    'alpha',
    GuestKind.container,
    101,
    ConsoleMode.terminal,
  );

  group('sticky modifiers', () {
    test('an unarmed modifier never changes what is typed', () {
      final modifiers = ConsoleModifiers();
      expect(modifiers.apply('ls'), 'ls');
      expect(modifiers.armed, false);
      modifiers.dispose();
    });

    test('Ctrl turns the next letter into its control character', () {
      final modifiers = ConsoleModifiers()..toggleCtrl();
      expect(modifiers.armed, true);
      expect(modifiers.apply('c'), '\x03');
      // The arm releases exactly once, like a real chord.
      expect(modifiers.armed, false);
      expect(modifiers.apply('c'), 'c');
      modifiers.dispose();
    });

    test('Ctrl and Alt are mutually exclusive and Alt sends Meta', () {
      final modifiers = ConsoleModifiers()..toggleCtrl();
      modifiers.toggleAlt();
      expect(modifiers.ctrl, false);
      expect(modifiers.apply('x'), '\x1bx');
      modifiers.dispose();
    });

    test('Ctrl reaches space, @ and ?', () {
      final modifiers = ConsoleModifiers()..toggleCtrl();
      expect(modifiers.apply(' '), '\x00');
      modifiers.toggleCtrl();
      expect(modifiers.apply('@'), '\x00');
      modifiers.toggleCtrl();
      expect(modifiers.apply('?'), '\x7f');
      modifiers.dispose();
    });

    test('release clears both arms and only notifies when armed', () {
      final modifiers = ConsoleModifiers();
      var notifications = 0;
      modifiers.addListener(() => notifications++);
      modifiers.release();
      expect(notifications, 0);
      modifiers.toggleCtrl();
      modifiers.release();
      expect(modifiers.armed, false);
      expect(notifications, 2);
      modifiers.dispose();
    });
  });

  Future<(RecordingController, ConsoleModifiers)> pumpKeyBar(
    WidgetTester tester, {
    bool enabled = true,
  }) async {
    late RecordingController controller;
    final modifiers = ConsoleModifiers();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          consoleSessionProvider(target).overrideWith((ref) {
            controller = RecordingController(ref, target);
            return controller;
          }),
        ],
        child: MaterialApp(
          home: Scaffold(
            body: TerminalKeyBar(
              target: target,
              enabled: enabled,
              modifiers: modifiers,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    return (controller, modifiers);
  }

  /// Taps a row key that may be scrolled out of the test viewport.
  Future<void> tapKey(WidgetTester tester, String id) async {
    final finder = find.byKey(Key('console-key-$id'));
    await tester.ensureVisible(finder);
    await tester.pumpAndSettle();
    await tester.tap(finder);
    await tester.pumpAndSettle();
  }

  testWidgets('the navigation row sends the documented sequences', (
    tester,
  ) async {
    final (controller, modifiers) = await pumpKeyBar(tester);
    for (final (id, expected) in <(String, String)>[
      ('Enter', '\r'),
      ('Space', ' '),
      ('Esc', '\x1b'),
      ('Tab', '\t'),
      ('Up', '\x1b[A'),
      ('Down', '\x1b[B'),
      ('Left', '\x1b[D'),
      ('Right', '\x1b[C'),
      ('Home', '\x1b[H'),
      ('End', '\x1b[F'),
      ('PgUp', '\x1b[5~'),
      ('PgDn', '\x1b[6~'),
      ('CtrlC', '\x03'),
      ('CtrlD', '\x04'),
      ('CtrlZ', '\x1a'),
      ('Pipe', '|'),
      ('Minus', '-'),
      ('Slash', '/'),
    ]) {
      await tapKey(tester, id);
      expect(controller.sent.last, expected, reason: id);
      // No sequence ever leaves a modifier armed behind it.
      expect(modifiers.armed, false, reason: id);
    }
    modifiers.dispose();
  });

  testWidgets('Ctrl arms the row, takes a printable key and clears on a '
      'control sequence', (tester) async {
    final (controller, modifiers) = await pumpKeyBar(tester);
    await tapKey(tester, 'Ctrl');
    expect(modifiers.ctrl, true);
    await tapKey(tester, 'Minus');
    // Ctrl + a hyphen is not a control character, so the plain key survives.
    expect(controller.sent.single, '-');
    expect(modifiers.armed, false);

    await tapKey(tester, 'Ctrl');
    expect(modifiers.ctrl, true);
    await tapKey(tester, 'Left');
    // A control sequence is complete on its own, so the arm clears instead of
    // corrupting the sequence.
    expect(controller.sent.last, '\x1b[D');
    expect(modifiers.armed, false);
    modifiers.dispose();
  });

  testWidgets('a disabled row sends nothing at all', (tester) async {
    final (controller, modifiers) = await pumpKeyBar(tester, enabled: false);
    await tapKey(tester, 'Esc');
    expect(controller.sent, isEmpty);
    modifiers.dispose();
  });

  group('the VM keyboard', () {
    const graphical = ConsoleTarget(
      'connection',
      'alpha',
      GuestKind.vm,
      200,
      ConsoleMode.graphical,
    );

    Future<RecordingController> pumpKeyboard(
      WidgetTester tester, {
      required FocusNode focus,
      bool enabled = true,
    }) async {
      late RecordingController controller;
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            consoleSessionProvider(graphical).overrideWith((ref) {
              controller = RecordingController(ref, graphical)
                ..phase(
                  enabled ? ConsolePhase.connected : ConsolePhase.connecting,
                );
              return controller;
            }),
          ],
          child: MaterialApp(
            home: Scaffold(
              // The console page is what holds the session open in the app; the
              // input itself only reads the controller when a key arrives.
              body: Consumer(
                builder: (context, ref, _) {
                  ref.watch(consoleSessionProvider(graphical));
                  return RfbKeyboardInput(
                    target: graphical,
                    enabled: enabled,
                    focusNode: focus,
                  );
                },
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      return controller;
    }

    testWidgets('a VM display with no keyboard offers one on its key row', (
      tester,
    ) async {
      var toggles = 0;
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            consoleSessionProvider(graphical).overrideWith(
              (ref) =>
                  RecordingController(ref, graphical)
                    ..phase(ConsolePhase.connected),
            ),
          ],
          child: MaterialApp(
            home: Scaffold(
              body: RfbKeyBar(
                target: graphical,
                enabled: true,
                onToggleKeyboard: () => toggles++,
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      final vmKey = tester.getSize(find.byKey(const Key('console-key-Esc')));
      // The VM row is the terminal row: the same flat tile rather than a themed
      // outline button.
      expect(find.byType(ConsoleKeyTile), findsWidgets);
      expect(find.byType(OutlinedButton), findsNothing);
      await tapKey(tester, 'Keyboard');
      expect(toggles, 1);
      // Offering the keyboard never types anything by itself.
      expect(find.byType(RfbSurface), findsNothing);

      // Swapping an override inside a live ProviderScope is unsupported, so the
      // tree is cleared before the terminal row gets its own scope.
      await tester.pumpWidget(const SizedBox());
      await tester.pumpAndSettle();
      final (_, terminalModifiers) = await pumpKeyBar(tester);
      expect(
        tester.getSize(find.byKey(const Key('console-key-Esc'))),
        vmKey,
        reason: 'a VM key and a terminal key are the same key',
      );
      terminalModifiers.dispose();
    });

    testWidgets('the soft keyboard types into the VM and keeps nothing', (
      tester,
    ) async {
      final focus = FocusNode(debugLabel: 'test-vm-keyboard');
      final controller = await pumpKeyboard(tester, focus: focus);
      final field = find.byKey(const Key('rfb-keyboard-input'));

      await tester.enterText(field, 'hi');
      await tester.pumpAndSettle();
      expect(controller.typed, ['hi']);
      // A stream, never a buffer: nothing the user typed is left behind.
      final editable = tester.widget<EditableText>(field);
      expect(editable.controller.text.replaceAll('\u200b', ''), isEmpty);

      // A later keystroke can never re-send an earlier one.
      await tester.enterText(field, '!');
      await tester.pumpAndSettle();
      expect(controller.typed, ['hi', '!']);

      // The keyboard's own backspace arrives as the Backspace key.
      await tester.enterText(field, '');
      await tester.pumpAndSettle();
      expect(controller.keys, [
        (RfbKeys.backspace, true),
        (RfbKeys.backspace, false),
      ]);
      focus.dispose();
    });

    testWidgets('a VM that is not live yet receives no keystrokes', (
      tester,
    ) async {
      final focus = FocusNode(debugLabel: 'test-vm-keyboard');
      final controller = await pumpKeyboard(
        tester,
        focus: focus,
        enabled: false,
      );
      await tester.enterText(
        find.byKey(const Key('rfb-keyboard-input')),
        'hello',
      );
      await tester.pumpAndSettle();
      expect(controller.typed, isEmpty);
      expect(controller.keys, isEmpty);
      focus.dispose();
    });
  });

  group('the zoomable terminal', () {
    /// The font size the terminal is actually painting at, read from the view
    /// rather than from the widget's own state.
    double scaleOf(WidgetTester tester) => tester
        .widget<TerminalView>(find.byType(TerminalView))
        .textScaler!
        .scale(100);

    Future<void> pumpTerminal(WidgetTester tester) async {
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: SizedBox(
              width: 400,
              height: 300,
              child: ZoomableTerminal(terminal: Terminal()),
            ),
          ),
        ),
      );
      await tester.pump();
      await tester.pump();
    }

    testWidgets('an unzoomed terminal paints at its normal size', (
      tester,
    ) async {
      await pumpTerminal(tester);
      expect(scaleOf(tester), 100);
      // Nothing is offered until there is something to reset.
      expect(find.byKey(const Key('terminal-fit')), findsNothing);
    });

    testWidgets('two fingers zoom the font, and Fit restores it', (
      tester,
    ) async {
      await pumpTerminal(tester);
      final first = await tester.startGesture(const Offset(150, 150));
      final second = await tester.startGesture(const Offset(250, 150));
      await tester.pump();
      // 100 px apart becomes 200 px apart: a real font size, not a lens.
      await first.moveTo(const Offset(100, 150));
      await second.moveTo(const Offset(300, 150));
      await tester.pump();
      expect(scaleOf(tester), closeTo(200, 0.01));
      expect(find.byKey(const Key('terminal-fit')), findsOneWidget);
      await first.up();
      await second.up();
      await tester.pump();
      // Lifting the fingers changes nothing on its own.
      expect(scaleOf(tester), closeTo(200, 0.01));
      await tester.tap(find.byKey(const Key('terminal-fit')));
      await tester.pump();
      expect(scaleOf(tester), 100);
      expect(find.byKey(const Key('terminal-fit')), findsNothing);
    });

    testWidgets('a pinch back in shrinks, and stops at the limit', (
      tester,
    ) async {
      await pumpTerminal(tester);
      final first = await tester.startGesture(const Offset(150, 150));
      final second = await tester.startGesture(const Offset(250, 150));
      await tester.pump();
      // Far past the maximum: the scale stops where the widget says it does.
      await second.moveTo(const Offset(750, 150));
      await tester.pump();
      expect(scaleOf(tester), closeTo(260, 0.01));
      // A third finger re-bases the measurement instead of jumping.
      final third = await tester.startGesture(const Offset(400, 260));
      await tester.pump();
      await first.moveTo(const Offset(155, 150));
      await tester.pump();
      expect(scaleOf(tester), closeTo(260, 0.01));
      await third.up();
      await first.up();
      await second.up();
      await tester.pump();
      // Pinching in from the maximum reaches the minimum and stays there.
      final lower = await tester.startGesture(const Offset(300, 150));
      final upper = await tester.startGesture(const Offset(320, 150));
      await tester.pump();
      await lower.moveTo(const Offset(100, 150));
      await tester.pump();
      await upper.moveTo(const Offset(101, 150));
      await tester.pump();
      expect(scaleOf(tester), closeTo(60, 0.01));
      await lower.up();
      await upper.up();
      await tester.pump();
    });

    testWidgets('one finger scrolls the terminal and never zooms', (
      tester,
    ) async {
      await pumpTerminal(tester);
      final finger = await tester.startGesture(const Offset(200, 150));
      await finger.moveBy(const Offset(0, -80));
      await tester.pump();
      await finger.moveBy(const Offset(0, 60));
      await tester.pump();
      expect(scaleOf(tester), 100);
      expect(find.byKey(const Key('terminal-fit')), findsNothing);
      await finger.up();
      await tester.pump();
    });
  });

  group('full screen', () {
    const graphical = ConsoleTarget(
      'connection',
      'alpha',
      GuestKind.vm,
      100,
      ConsoleMode.graphical,
    );

    Future<RecordingController> pumpFullscreen(
      WidgetTester tester, {
      required ConsolePhase phase,
      required List<int> exits,
      FocusNode? rfbFocusNode,
      VoidCallback? onToggleKeyboard,
    }) async {
      late RecordingController controller;
      final modifiers = ConsoleModifiers();
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            consoleSessionProvider(graphical).overrideWith((ref) {
              controller = RecordingController(ref, graphical)..phase(phase);
              return controller;
            }),
          ],
          child: MaterialApp(
            home: ConsoleFullscreen(
              target: graphical,
              mode: ConsoleMode.graphical,
              modifiers: modifiers,
              rfbFocusNode: rfbFocusNode,
              onToggleKeyboard: onToggleKeyboard,
              onExit: () => exits.add(1),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      return controller;
    }

    testWidgets('a live session fills the screen with its key row', (
      tester,
    ) async {
      final exits = <int>[];
      final keyboardFocus = FocusNode(debugLabel: 'test-vm-keyboard');
      var keyboards = 0;
      final controller = await pumpFullscreen(
        tester,
        phase: ConsolePhase.connected,
        exits: exits,
        rfbFocusNode: keyboardFocus,
        onToggleKeyboard: () => keyboards++,
      );
      expect(find.byType(RfbSurface), findsOneWidget);
      expect(find.byType(RfbKeyBar), findsOneWidget);
      expect(find.byKey(const Key('console-key-Esc')), findsOneWidget);
      // A VM display has nothing to focus by itself, so the full-screen view
      // carries the keyboard's attachment point and a key to open it.
      final field = find.byKey(const Key('rfb-keyboard-input'));
      expect(field, findsOneWidget);
      expect(tester.widget<EditableText>(field).focusNode, same(keyboardFocus));
      await tapKey(tester, 'Keyboard');
      expect(keyboards, 1);
      keyboardFocus.dispose();
      // Opening the view never invents input of its own.
      expect(controller.sent, isEmpty);
      expect(controller.typed, isEmpty);
      expect(exits, isEmpty);
      await tester.tap(find.byKey(const Key('console-exit-fullscreen')));
      await tester.pumpAndSettle();
      // Exit hands control back to the page that owns the session.
      expect(exits, [1]);
    });

    testWidgets('an ended session says so instead of showing a stale frame', (
      tester,
    ) async {
      final exits = <int>[];
      await pumpFullscreen(tester, phase: ConsolePhase.ended, exits: exits);
      expect(find.byType(RfbSurface), findsNothing);
      expect(find.text('This session has ended.'), findsOneWidget);
      await tester.tap(find.byKey(const Key('console-fullscreen-ended-back')));
      await tester.pumpAndSettle();
      expect(exits, [1]);
    });

    testWidgets('a terminal takes the whole screen with its navigation row', (
      tester,
    ) async {
      final modifiers = ConsoleModifiers();
      final focus = FocusNode(debugLabel: 'test-console');
      var pastes = 0;
      var keyboards = 0;
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            consoleSessionProvider(target).overrideWith((ref) {
              return RecordingController(ref, target)
                ..phase(ConsolePhase.connected);
            }),
          ],
          child: MaterialApp(
            home: ConsoleFullscreen(
              target: target,
              mode: ConsoleMode.terminal,
              terminal: Terminal(),
              focusNode: focus,
              modifiers: modifiers,
              onPaste: () => pastes++,
              onToggleKeyboard: () => keyboards++,
              onExit: () {},
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      final view = tester.widget<TerminalView>(find.byType(TerminalView));
      expect(view.focusNode, focus);
      // The Termux row is there, and it never offers a second full-screen key.
      expect(find.byType(TerminalKeyBar), findsOneWidget);
      expect(find.byKey(const Key('console-key-Esc')), findsOneWidget);
      expect(find.byKey(const Key('console-key-Ctrl')), findsOneWidget);
      expect(find.byKey(const Key('console-key-Fullscreen')), findsNothing);
      await tapKey(tester, 'Keyboard');
      expect(keyboards, 1);
      expect(pastes, 0);
      focus.dispose();
      modifiers.dispose();
    });
  });
}
