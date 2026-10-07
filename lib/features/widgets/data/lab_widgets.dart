import 'package:flutter/services.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';

/// The native side receives display JSON and instance IDs only. It owns no
/// network client, authentication or power-operation capability.
class NativeLabWidgets {
  NativeLabWidgets({PlatformCapabilities? capabilities})
    : _capabilities = capabilities ?? PlatformCapabilities.current;
  final PlatformCapabilities _capabilities;
  static const _channel = MethodChannel('proxmie/lab_widget');
  bool get supported => _capabilities.widgets;

  Future<Object?> initialize(void Function(Object?) onOpen) async {
    if (!supported) return null;
    _channel.setMethodCallHandler((call) async {
      if (call.method == 'open') onOpen(call.arguments);
    });
    return _channel.invokeMethod<Object?>('launch');
  }

  Future<void> publish(String encoded) async {
    if (supported) await _channel.invokeMethod<void>('publish', encoded);
  }

  void dispose() {
    if (supported) _channel.setMethodCallHandler(null);
  }
}
