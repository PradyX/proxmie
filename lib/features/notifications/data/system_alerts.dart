import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import '../domain/local_delivery.dart';
import '../domain/notification_history.dart';

abstract interface class SystemAlerts {
  bool get supported;
  Future<LocalAlertLink?> initialize(void Function(LocalAlertLink) onOpen);
  Future<bool> permission({bool request = false});
  Future<void> enable(bool enabled, int generation);
  Future<void> show(NoticeEvent event, int generation);
  Future<void> preview();
  void dispose();
}

/// A narrow native bridge: closed categories, generic content and opaque IDs.
/// There is no network, credential, polling or power-action API in this bridge.
class NativeSystemAlerts implements SystemAlerts {
  static const channel = MethodChannel('proxmie/system_alerts');
  @override
  bool get supported =>
      !kIsWeb &&
      (defaultTargetPlatform == TargetPlatform.android ||
          defaultTargetPlatform == TargetPlatform.macOS);
  @override
  Future<LocalAlertLink?> initialize(
    void Function(LocalAlertLink) onOpen,
  ) async {
    channel.setMethodCallHandler((call) async {
      if (call.method == 'open') {
        final link = LocalAlertLink.parse(call.arguments);
        if (link != null) onOpen(link);
      }
    });
    return LocalAlertLink.parse(await channel.invokeMethod<Object?>('launch'));
  }

  @override
  Future<bool> permission({bool request = false}) async =>
      await channel.invokeMethod<bool>(
        request ? 'requestPermission' : 'permission',
      ) ??
      false;
  @override
  Future<void> enable(bool enabled, int generation) => channel.invokeMethod(
    'enable',
    {'enabled': enabled, 'generation': generation},
  );
  @override
  Future<void> show(NoticeEvent event, int generation) =>
      channel.invokeMethod('show', {
        'connectionId': event.connectionId,
        'eventId': event.id,
        'category': switch (event.code.category) {
          NoticeCategory.backups => 'backups',
          NoticeCategory.resources => 'health',
          NoticeCategory.connection => 'connection',
          NoticeCategory.operations => 'diagnostics',
        },
        'generation': generation,
      });
  @override
  Future<void> preview() => channel.invokeMethod('preview');
  @override
  void dispose() => channel.setMethodCallHandler(null);
}
