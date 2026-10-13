import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'theme_mode_store.dart';

final themeModeStoreProvider = Provider<ThemeModeStore>(
  (ref) => SecureThemeModeStore(),
);

final themeModeNotifierProvider =
    AutoDisposeNotifierProvider<ThemeModeNotifier, ThemeMode>(
      ThemeModeNotifier.new,
    );

class ThemeModeNotifier extends AutoDisposeNotifier<ThemeMode> {
  int _choices = 0;
  bool _alive = true;
  Future<void> _tail = Future.value();

  @override
  ThemeMode build() {
    ref.onDispose(() => _alive = false);
    _loadTheme();
    return ThemeMode.system;
  }

  Future<void> _loadTheme() async {
    try {
      final choice = _choices;
      final mode = await ref.read(themeModeStoreProvider).load();
      if (_alive && choice == _choices) state = mode;
    } catch (_) {
      // Fallback to system if read fails
    }
  }

  Future<void> setThemeMode(ThemeMode mode) {
    _choices++;
    state = mode;
    final store = ref.read(themeModeStoreProvider);
    final save = _tail.then((_) => store.save(mode));
    _tail = save.then<void>((_) {}, onError: (Object _) {});
    return save;
  }
}
