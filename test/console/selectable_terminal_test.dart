import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/console/presentation/selectable_terminal.dart';
import 'package:proxmie/features/console/presentation/terminal_zoom.dart';
import 'package:xterm2/xterm.dart';

void main() {
  final viewKey = GlobalKey<TerminalViewState>();
  late Terminal terminal;
  late List<String> copied, sent;
  var rejectCopy = false;

  setUp(() {
    copied = [];
    sent = [];
    rejectCopy = false;
    terminal = Terminal(onOutput: sent.add);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (call) async {
          if (call.method == 'Clipboard.setData') {
            if (rejectCopy) throw PlatformException(code: 'unavailable');
            copied.add((call.arguments as Map)['text'] as String);
          }
          return null;
        });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, null);
  });

  Future<void> show(WidgetTester tester, {bool readOnly = false}) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SizedBox(
            width: 400,
            height: 250,
            child: SelectableTerminal(
              terminal: terminal,
              viewKey: viewKey,
              readOnly: readOnly,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Offset cell(int x, int y) {
    final render = viewKey.currentState!.renderTerminal;
    return render.localToGlobal(
      render.getOffset(CellOffset(x, y)) + const Offset(3, 5),
    );
  }

  Future<TestGesture> hold(WidgetTester tester, int x, int y) async {
    final gesture = await tester.startGesture(
      cell(x, y),
      kind: PointerDeviceKind.touch,
    );
    await tester.pump(kLongPressTimeout + const Duration(milliseconds: 10));
    return gesture;
  }

  Future<void> copy(WidgetTester tester) async {
    await tester.tap(find.text('Copy'));
    await tester.pumpAndSettle();
  }

  for (final alternate in [false, true]) {
    testWidgets(
      'long press copies a word locally; tmux alternate screen=$alternate',
      (tester) async {
        await show(tester);
        terminal.write(
          '${alternate ? '\x1b[?1049h' : ''}\x1b[?1000h\x1b[?1002h\x1b[31malpha\x1b[0m beta',
        );
        await tester.pumpAndSettle();
        final gesture = await hold(tester, 2, 0);
        expect(tester.testTextInput.isVisible, isFalse);
        expect(find.text('Copy'), findsNothing);
        await gesture.up();
        await tester.pumpAndSettle();
        expect(find.text('Copy'), findsOneWidget);
        await copy(tester);
        expect(copied, ['alpha']);
        expect(sent, isEmpty);
        expect(find.text('Copy'), findsNothing);
        expect(viewKey.currentState!.widget.controller!.selection, isNull);
      },
    );
  }

  testWidgets('holding and dragging selects words across lines', (
    tester,
  ) async {
    await show(tester);
    terminal.write('alpha beta\r\ngamma delta');
    await tester.pumpAndSettle();
    final gesture = await hold(tester, 1, 0);
    await gesture.moveTo(cell(3, 1));
    await gesture.up();
    await tester.pumpAndSettle();
    await copy(tester);
    expect(copied, ['alpha beta\ngamma']);
    expect(sent, isEmpty);
  });

  testWidgets('a short touch still opens the keyboard', (tester) async {
    await show(tester);
    terminal.write('alpha beta');
    await tester.pumpAndSettle();
    await tester.tapAt(cell(1, 0));
    await tester.pumpAndSettle();
    expect(tester.testTextInput.isVisible, isTrue);
    expect(find.text('Copy'), findsNothing);
    expect(viewKey.currentState!.widget.controller!.selection, isNull);
    expect(sent, isEmpty);
  });

  testWidgets('Select all copies Unicode and joins terminal soft wraps', (
    tester,
  ) async {
    await show(tester, readOnly: true);
    final text = 'hello 世界 ${'wrapped text ' * 8}'.trimRight();
    terminal.write(text);
    await tester.pumpAndSettle();
    final gesture = await hold(tester, 2, 0);
    await gesture.up();
    await tester.pumpAndSettle();
    await tester.tap(find.text('Select all'));
    await tester.pumpAndSettle();
    await copy(tester);
    expect(copied, [text]);
    expect(sent, isEmpty);
  });

  testWidgets('a buffer switch rejects a stale copy and removes its menu', (
    tester,
  ) async {
    await show(tester);
    terminal.write('normal text');
    await tester.pumpAndSettle();
    final gesture = await hold(tester, 1, 0);
    await gesture.up();
    await tester.pumpAndSettle();
    final button = tester.widget<AdaptiveTextSelectionToolbar>(
      find.byType(AdaptiveTextSelectionToolbar),
    );
    terminal.write('\x1b[?1049halterntate screen');
    button.buttonItems!.first.onPressed!();
    await tester.pumpAndSettle();
    expect(copied, isEmpty);
    expect(find.text('Copy'), findsNothing);
  });

  testWidgets('failed clipboard writes retain selection for retry', (
    tester,
  ) async {
    await show(tester);
    terminal.write('alpha beta');
    await tester.pumpAndSettle();
    final gesture = await hold(tester, 1, 0);
    await gesture.up();
    await tester.pumpAndSettle();
    rejectCopy = true;
    await copy(tester);
    expect(copied, isEmpty);
    expect(find.text('Copy'), findsOneWidget);
    rejectCopy = false;
    await copy(tester);
    expect(copied, ['alpha']);
    expect(sent, isEmpty);
  });

  testWidgets('selection menus are removed on backgrounding and disposal', (
    tester,
  ) async {
    await show(tester);
    terminal.write('alpha beta');
    await tester.pumpAndSettle();
    var gesture = await hold(tester, 1, 0);
    await gesture.up();
    await tester.pumpAndSettle();
    expect(find.text('Copy'), findsOneWidget);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    expect(viewKey.currentState!.widget.controller!.selection, isNull);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(find.text('Copy'), findsNothing);
    gesture = await hold(tester, 1, 0);
    await gesture.up();
    await tester.pumpAndSettle();
    expect(find.text('Copy'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
    await tester.pumpAndSettle();
    expect(find.text('Copy'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('two-finger gestures dismiss selection without copying', (
    tester,
  ) async {
    await show(tester);
    terminal.write('alpha beta');
    await tester.pumpAndSettle();
    final first = await hold(tester, 1, 0);
    final second = await tester.startGesture(cell(7, 0), pointer: 2);
    await tester.pump(kLongPressTimeout);
    await second.up();
    await first.up();
    await tester.pumpAndSettle();
    expect(find.text('Copy'), findsNothing);
    expect(viewKey.currentState!.widget.controller!.selection, isNull);
    expect(sent, isEmpty);
    expect(copied, isEmpty);
  });

  testWidgets('zoomable inline and full-screen terminals expose copying', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SizedBox(
            width: 400,
            height: 250,
            child: ZoomableTerminal(terminal: terminal),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    terminal.write('alpha beta');
    await tester.pumpAndSettle();
    final view = tester.state<TerminalViewState>(find.byType(TerminalView));
    final render = view.renderTerminal;
    final gesture = await tester.startGesture(
      render.localToGlobal(const Offset(12, 6)),
    );
    await tester.pump(kLongPressTimeout + const Duration(milliseconds: 10));
    await gesture.up();
    await tester.pumpAndSettle();
    await copy(tester);
    expect(copied, ['alpha']);
    expect(sent, isEmpty);
  });
}
