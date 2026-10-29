import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'appearance_preferences.dart';
import 'appearance_store.dart';

final appearanceStoreProvider = Provider<AppearanceStore>(
  (ref) => SecureAppearanceStore(),
);

enum AppearanceError { load, save, newerVersion }

class AppearanceState {
  const AppearanceState({
    this.preferences = const AppearancePreferences(),
    this.isReady = false,
    this.isReadOnly = false,
    this.isSaving = false,
    this.error,
  });

  final AppearancePreferences preferences;
  final bool isReady, isReadOnly, isSaving;
  final AppearanceError? error;
}

final appearanceProvider =
    StateNotifierProvider<AppearanceNotifier, AppearanceState>(
      (ref) => AppearanceNotifier(ref.read(appearanceStoreProvider)),
    );

class AppearanceNotifier extends StateNotifier<AppearanceState> {
  AppearanceNotifier(this._store) : super(const AppearanceState()) {
    ready = _load();
  }

  final AppearanceStore _store;
  late final Future<void> ready;
  Future<void> _tail = Future.value();

  Future<void> _load() async {
    try {
      final preferences = await _store.load();
      if (mounted) {
        state = AppearanceState(preferences: preferences, isReady: true);
      }
    } catch (error) {
      if (mounted) {
        state = AppearanceState(
          preferences: state.preferences,
          isReady: true,
          isReadOnly: true,
          error: error is AppearanceStoreFailure && error.newerVersion
              ? AppearanceError.newerVersion
              : AppearanceError.load,
        );
      }
    }
  }

  Future<void> retryLoad() async {
    if (!mounted || state.isSaving || !state.isReady) return;
    state = AppearanceState(preferences: state.preferences);
    await _load();
  }

  Future<bool> setSurfaceStyle(SurfaceStyle style) =>
      _update((preferences) => preferences.copyWith(surfaceStyle: style));
  Future<bool> setHomeStyle(HomeStyle style) =>
      _update((preferences) => preferences.copyWith(homeStyle: style));
  Future<bool> setAccent(AccentColor accent) =>
      _update((preferences) => preferences.copyWith(accent: accent));
  Future<bool> setContrast(double contrast) =>
      _update((preferences) => preferences.copyWith(contrast: contrast));
  Future<bool> setGlassOpacity(double opacity) =>
      _update((preferences) => preferences.copyWith(glassOpacity: opacity));

  Future<bool> _update(
    AppearancePreferences Function(AppearancePreferences) change,
  ) {
    // Async native writes are serialized and each change reads the latest
    // committed state, so quick accent/style/slider choices cannot clobber
    // each other or restore an obsolete save result.
    final result = _tail.then((_) => _save(change));
    _tail = result.then((_) {});
    return result;
  }

  Future<bool> _save(
    AppearancePreferences Function(AppearancePreferences) change,
  ) async {
    if (!mounted || !state.isReady || state.isReadOnly) return false;
    final previous = state.preferences;
    state = AppearanceState(
      preferences: previous,
      isReady: true,
      isSaving: true,
    );
    try {
      final preferences = change(previous);
      await _store.save(preferences);
      if (!mounted) return false;
      state = AppearanceState(preferences: preferences, isReady: true);
      return true;
    } catch (_) {
      if (mounted) {
        state = AppearanceState(
          preferences: previous,
          isReady: true,
          error: AppearanceError.save,
        );
      }
      return false;
    }
  }
}
