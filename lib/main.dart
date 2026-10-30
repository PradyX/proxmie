import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/utils/logger.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:flutter_dotenv/flutter_dotenv.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'firebase_initializer.dart';
import 'package:proxmie/features/notifications/application/background_worker.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  LicenseRegistry.addLicense(() async* {
    yield LicenseEntryWithLineBreaks([
      'Community Scripts',
    ], await rootBundle.loadString('assets/licenses/community_scripts.txt'));
    yield LicenseEntryWithLineBreaks([
      'Omarchy color palettes',
    ], await rootBundle.loadString('assets/licenses/omarchy.txt'));
    yield LicenseEntryWithLineBreaks([
      'Lucide icons',
    ], await rootBundle.loadString('assets/licenses/lucide.txt'));
  });

  // Load environment variables
  await dotenv.load(fileName: ".env");

  // Enable Edge-to-Edge UI for Android 15+
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
  SystemChrome.setSystemUIOverlayStyle(
    const SystemUiOverlayStyle(
      systemNavigationBarColor: Colors.transparent,
      systemNavigationBarDividerColor: Colors.transparent,
      statusBarColor: Colors.transparent,
    ),
  );

  await FirebaseInitializer.init();

  // Install local error handlers; Crashlytics reports only when Firebase is enabled.
  AppLogger.initCrashlytics();

  // Initialize i18n
  LocaleSettings.useDeviceLocale();

  await BackgroundWorker.initialize();

  AppLogger.info('App started successfully');
  runApp(TranslationProvider(child: const ProviderScope(child: ProxmieApp())));
}
