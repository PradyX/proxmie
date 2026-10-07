import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/notifications/data/system_alerts.dart';
import 'package:proxmie/features/widgets/data/lab_widgets.dart';
import '../notifications/fixtures.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final calls = <String>[];
  const alertsChannel = MethodChannel('proxmie/system_alerts');
  const widgetsChannel = MethodChannel('proxmie/lab_widget');
  setUp(() {
    calls.clear();
    for (final channel in [alertsChannel, widgetsChannel]) {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
            calls.add('${channel.name}/${call.method}');
            if (call.method == 'permission') return true;
            return null;
          });
    }
  });
  tearDown(() {
    for (final channel in [alertsChannel, widgetsChannel]) {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    }
  });

  test(
    'every unsupported bridge entry point stops before the native channel',
    () async {
      for (final os in ['ios', 'linux', 'windows', 'web']) {
        final capabilities = PlatformCapabilities.forOperatingSystem(
          os,
          developmentConnections: true,
          developmentConsoles: true,
        );
        final alerts = NativeSystemAlerts(capabilities: capabilities);
        final widgets = NativeLabWidgets(capabilities: capabilities);
        expect(
          await alerts.initialize((_) => fail('Unexpected native open')),
          isNull,
        );
        expect(await alerts.permission(request: true), isFalse);
        await alerts.enable(true, 1);
        await alerts.show(fixtureNotificationHistory().events.first, 1);
        await alerts.preview();
        alerts.dispose();
        expect(
          await widgets.initialize((_) => fail('Unexpected widget open')),
          isNull,
        );
        await widgets.publish('{}');
        widgets.dispose();
      }
      expect(calls, isEmpty);
    },
  );

  test('supported bridge still sends the native protocol', () async {
    final capabilities = PlatformCapabilities.forOperatingSystem('android');
    final alerts = NativeSystemAlerts(capabilities: capabilities);
    final widgets = NativeLabWidgets(capabilities: capabilities);
    await alerts.initialize((_) {});
    expect(await alerts.permission(), isTrue);
    await alerts.enable(false, 2);
    await widgets.initialize((_) {});
    await widgets.publish('{}');
    expect(
      calls,
      containsAll([
        'proxmie/system_alerts/launch',
        'proxmie/system_alerts/permission',
        'proxmie/system_alerts/enable',
        'proxmie/lab_widget/launch',
        'proxmie/lab_widget/publish',
      ]),
    );
    alerts.dispose();
    widgets.dispose();
  });
}
