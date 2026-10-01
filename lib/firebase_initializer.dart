import 'package:firebase_core/firebase_core.dart';
import '../firebase_options.dart';

class FirebaseInitializer {
  FirebaseInitializer._();

  static const enabled = bool.fromEnvironment('ENABLE_FIREBASE');
  static bool _initialized = false;

  static bool get isInitialized => _initialized;

  static Future<void> init() async {
    if (!enabled || _initialized) return;

    await Firebase.initializeApp(
      options: DefaultFirebaseOptions.currentPlatform,
    );
    _initialized = true;
  }
}
