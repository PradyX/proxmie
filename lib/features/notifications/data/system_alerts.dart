import 'package:flutter/services.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import '../domain/local_delivery.dart';
import '../domain/notification_history.dart';

abstract interface class SystemAlerts {
  bool get supported;
  Future<LocalAlertLink?> initialize(void Function(LocalAlertLink) onOpen);
  Future<bool> permission({bool request = false});
  Future<void> enable(bool enabled, int generation);
  Future<void> configure(
    LocalDeliveryPreferences preferences, {
    required bool headless,
  });
  Future<void> openSettings();
  Future<void> show(NoticeEvent event, int generation);
  Future<void> preview();
  void dispose();
}

/// A narrow native bridge: closed categories, generic content and opaque IDs.
/// There is no network, credential, polling or power-action API in this bridge.
class NativeSystemAlerts implements SystemAlerts {
  NativeSystemAlerts({PlatformCapabilities? capabilities})
    : _capabilities = capabilities ?? PlatformCapabilities.current;
  final PlatformCapabilities _capabilities;
  static const channel = MethodChannel('proxmie/system_alerts');
  @override
  bool get supported => _capabilities.systemAlerts;
  @override
  Future<LocalAlertLink?> initialize(
    void Function(LocalAlertLink) onOpen,
  ) async {
    if (!supported) return null;
    channel.setMethodCallHandler((call) async {
      if (call.method == 'open') {
        final link = LocalAlertLink.parse(call.arguments);
        if (link != null) onOpen(link);
      }
    });
    return LocalAlertLink.parse(await channel.invokeMethod<Object?>('launch'));
  }

  @override
  Future<bool> permission({bool request = false}) async {
    if (!supported) return false;
    return await channel.invokeMethod<bool>(
          request ? 'requestPermission' : 'permission',
        ) ??
        false;
  }

  @override
  Future<void> enable(bool enabled, int generation) async {
    if (!supported) return;
    await channel.invokeMethod('enable', {
      'enabled': enabled,
      'generation': generation,
    });
  }

  @override
  Future<void> configure(
    LocalDeliveryPreferences preferences, {
    required bool headless,
  }) async {
    if (!_capabilities.periodicWorker) return;
    await channel.invokeMethod<void>('configure', {
      'headless': headless,
      'connectionId': preferences.connectionId,
      'enabled': preferences.enabled,
      'backgroundEnabled': preferences.backgroundEnabled,
      'backgroundGeneration': preferences.backgroundGeneration,
    });
  }

  @override
  Future<void> openSettings() async {
    if (_capabilities.periodicWorker) {
      await channel.invokeMethod<void>('openSettings');
    }
  }

  @override
  Future<void> show(NoticeEvent event, int generation) async {
    if (!supported) return;
    await channel.invokeMethod('show', {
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
  }

  @override
  Future<void> preview() async {
    if (supported) await channel.invokeMethod<void>('preview');
  }

  @override
  void dispose() {
    if (supported) channel.setMethodCallHandler(null);
  }
}
