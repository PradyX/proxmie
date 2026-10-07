import 'dart:async';
import 'package:flutter/widgets.dart';
import 'package:workmanager_platform_interface/workmanager_platform_interface.dart';

/// The Android backend uses the shared Pigeon protocol. Install the headless
/// handlers before advertising readiness to avoid an isolate startup race.
void installAndroidTaskHandler(Future<bool> Function(String) handler) {
  WidgetsFlutterBinding.ensureInitialized();
  WorkmanagerFlutterApi.setUp(_AndroidTaskApi(handler));
  unawaited(
    WorkmanagerHostApi().notifyBackgroundChannelInitialized().catchError(
      (Object _) {},
    ),
  );
}

class _AndroidTaskApi extends WorkmanagerFlutterApi {
  _AndroidTaskApi(this.handler);
  final Future<bool> Function(String) handler;
  @override
  Future<void> backgroundChannelInitialized() async {}
  @override
  Future<bool> executeTask(String taskName, Map<String?, Object?>? inputData) =>
      handler(taskName);
  @override
  Future<void> onTaskStopped(String taskName, int stopReason) async {}
  @override
  Future<void> onProgressUpdate(
    String uniqueName,
    Map<String?, Object?>? progress,
  ) async {}
}
