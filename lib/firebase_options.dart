import 'package:firebase_core/firebase_core.dart';

/// Configuration placeholder. `flutterfire configure` replaces this file.
class DefaultFirebaseOptions {
  static FirebaseOptions get currentPlatform => throw StateError(
    'Firebase is not configured for Proxmie. Run flutterfire configure before '
    'using --dart-define=ENABLE_FIREBASE=true.',
  );
}
