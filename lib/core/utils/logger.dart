import 'package:firebase_crashlytics/firebase_crashlytics.dart';
import 'package:flutter/foundation.dart';
import 'package:proxmie/firebase_initializer.dart';
import 'package:talker_flutter/talker_flutter.dart';

/// Global application logger instance.
///
/// Usage:
/// ```dart
/// AppLogger.info('User logged in');
/// AppLogger.error('Something went wrong', error, stackTrace);
/// AppLogger.navigator;    // Use as NavigatorObserver for GoRouter
/// AppLogger.dioLogger;    // Use as Dio Interceptor
/// ```
class AppLogger {
  AppLogger._();

  static final Talker _talker = TalkerFlutter.init(
    settings: TalkerSettings(useConsoleLogs: !kReleaseMode),
  );

  /// Access the raw Talker instance (e.g. for TalkerScreen)
  static Talker get instance => _talker;

  static bool get _canReportCrashes =>
      FirebaseInitializer.isInitialized &&
      !kIsWeb &&
      (defaultTargetPlatform == TargetPlatform.android ||
          defaultTargetPlatform == TargetPlatform.iOS ||
          defaultTargetPlatform == TargetPlatform.macOS);

  /// Log an informational message
  static void info(String message) => _talker.info(message);

  /// Log a debug message (only visible in debug mode)
  static void debug(String message) => _talker.debug(message);

  /// Log a warning
  static void warning(String message) => _talker.warning(message);

  /// Log an error with optional exception and stack trace.
  /// In release mode, also reports when Firebase Crashlytics is configured.
  static void error(String message, [Object? error, StackTrace? stackTrace]) {
    _talker.error(message, error, stackTrace);
    if (kReleaseMode && _canReportCrashes && error != null) {
      FirebaseCrashlytics.instance.recordError(
        error,
        stackTrace,
        reason: message,
      );
    }
  }

  /// Log a critical/fatal error.
  /// Reports to configured Firebase Crashlytics in release mode.
  static void fatal(String message, Object error, StackTrace stackTrace) {
    _talker.critical(message, error, stackTrace);
    if (kReleaseMode && _canReportCrashes) {
      FirebaseCrashlytics.instance.recordError(
        error,
        stackTrace,
        fatal: true,
        reason: message,
      );
    }
  }

  /// Install local error handlers, with optional configured Crashlytics reports.
  /// Call this once in main() after optional Firebase initialization.
  static void initCrashlytics() {
    // Pass all uncaught Flutter errors to Crashlytics
    FlutterError.onError = (details) {
      _talker.error('Flutter Error', details.exception, details.stack);
      if (kReleaseMode && _canReportCrashes) {
        FirebaseCrashlytics.instance.recordFlutterFatalError(details);
      }
    };

    // Pass all uncaught async errors to Crashlytics
    PlatformDispatcher.instance.onError = (error, stack) {
      _talker.error('Async Error', error, stack);
      if (kReleaseMode && _canReportCrashes) {
        FirebaseCrashlytics.instance.recordError(error, stack, fatal: true);
      }
      return true;
    };
  }
}
