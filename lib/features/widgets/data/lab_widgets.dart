import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// The native side receives display JSON and instance IDs only. It owns no
/// network client, authentication or power-operation capability.
class NativeLabWidgets {
  static const _channel = MethodChannel('proxmie/lab_widget');
  bool get supported =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  Future<Object?> initialize(void Function(Object?) onOpen) {
    _channel.setMethodCallHandler((call) async {
      if (call.method == 'open') onOpen(call.arguments);
    });
    return _channel.invokeMethod<Object?>('launch');
  }

  Future<void> publish(String encoded) =>
      _channel.invokeMethod<void>('publish', encoded);

  void dispose() => _channel.setMethodCallHandler(null);
}
