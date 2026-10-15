// Opt-in native appearance check using the production app, shell,
// settings, themes and native stores. Only isolated cosmetic keys are written.
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_dotenv/flutter_dotenv.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:path_provider/path_provider.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_store.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/core/theme/theme_mode_store.dart';
import 'package:proxmie/core/theme/theme_provider.dart';
import 'package:proxmie/features/companion/presentation/companion_shell.dart';
import 'package:proxmie/features/companion/presentation/settings_page.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/connection_store.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';

const _runId = String.fromEnvironment('APPEARANCE_RUN_ID');
const _automatedPhase = String.fromEnvironment('APPEARANCE_PHASE');
const _outputDirectory = String.fromEnvironment('APPEARANCE_OUTPUT_DIRECTORY');
const _appearanceKey = _runId == ''
    ? 'proxmie.appearance-native.preferences.v1'
    : 'proxmie.appearance-native.$_runId.preferences.v1';
const _modeKey = _runId == ''
    ? 'proxmie.appearance-native.mode.v1'
    : 'proxmie.appearance-native.$_runId.mode.v1';
final _previewKey = GlobalKey();
final _checkPageKey = GlobalKey<_NativeCheckPageState>();

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  await dotenv.load(fileName: '.env');
  final router = GoRouter(
    initialLocation: '/settings',
    routes: [
      GoRoute(
        path: '/settings',
        builder: (_, _) => CompanionShell(
          location: '/settings',
          // Preserve the checker when a tiling WM changes the shell breakpoint.
          child: _NativeCheckPage(key: _checkPageKey),
        ),
      ),
    ],
  );
  runApp(
    ProviderScope(
      overrides: [
        appRouterProvider.overrideWithValue(router),
        connectionStoreProvider.overrideWithValue(_NoConnectionStore()),
        appearanceStoreProvider.overrideWithValue(_ReportedAppearanceStore()),
        themeModeStoreProvider.overrideWithValue(
          SecureThemeModeStore(storageKey: _modeKey, readLegacyMode: false),
        ),
      ],
      child: RepaintBoundary(key: _previewKey, child: const ProxmieApp()),
    ),
  );
}

class _ReportedAppearanceStore implements AppearanceStore {
  final _store = SecureAppearanceStore(storageKey: _appearanceKey);
  @override
  Future<AppearancePreferences> load() => _store.load();
  @override
  Future<void> save(AppearancePreferences preferences) async {
    try {
      await _store.save(preferences);
    } catch (error) {
      // Log only fixed error types/codes, never platform messages or values.
      debugPrint(
        'PROXMIE_APPEARANCE_NATIVE storeError=${error.runtimeType}'
        ' code=${error is PlatformException ? error.code : 'readback'}',
      );
      rethrow;
    }
  }
}

class _NoConnectionStore implements ConnectionStore {
  @override
  Future<SavedConnection?> load() async => null;
  @override
  Future<ConnectionCredential> credentialFor(SavedConnection profile) =>
      throw StateError('No native-check connection');
  @override
  Future<void> save(SavedConnection profile, ConnectionCredential credential) =>
      throw StateError('No native-check connection');
  @override
  Future<void> saveMetadata(SavedConnection profile) =>
      throw StateError('No native-check connection');
  @override
  Future<void> remove(String id) =>
      throw StateError('No native-check connection');
}

class _NativeCheckPage extends ConsumerStatefulWidget {
  const _NativeCheckPage({super.key});
  @override
  ConsumerState<_NativeCheckPage> createState() => _NativeCheckPageState();
}

class _NativeCheckPageState extends ConsumerState<_NativeCheckPage> {
  String _status = 'Native appearance check';
  bool _checking = false;
  int _cosmeticRetries = 0;
  @override
  void initState() {
    super.initState();
    Future.microtask(() async {
      await ref.read(appearanceProvider.notifier).ready;
      final saved = await PlatformSecureStorage.appearancePreferences.read(
        key: _appearanceKey,
      );
      if (!mounted) return;
      final state = ref.read(appearanceProvider);
      debugPrint(
        'PROXMIE_APPEARANCE_NATIVE ready=${state.isReady && state.error == null} restored=${saved != null}',
      );
      if (saved != null) {
        final preferences = state.preferences;
        final restored = await ref.read(appearanceStoreProvider).load();
        final mode = await ref.read(themeModeStoreProvider).load();
        debugPrint(
          'PROXMIE_APPEARANCE_NATIVE restoredChoices=${jsonEncode(preferences.toJson()) == jsonEncode(restored.toJson()) && mode == ref.read(themeModeNotifierProvider)}',
        );
      }
      if (_automatedPhase.isNotEmpty) {
        if (_runId.isEmpty || !RegExp(r'^[a-z0-9-]+$').hasMatch(_runId)) {
          throw StateError('Automated checks require an isolated run ID');
        }
        if (_automatedPhase == 'matrix') {
          if (saved != null) throw StateError('Run ID already owns records');
          await _exercise();
        } else if (_automatedPhase == 'restore') {
          final restored = ref.read(appearanceProvider).preferences;
          if (saved == null ||
              restored.accent != AccentColor.omarchyNord ||
              restored.surfaceStyle != SurfaceStyle.frosted ||
              restored.contrast != 1.35 ||
              restored.glassOpacity != .9 ||
              await ref.read(themeModeStoreProvider).load() != ThemeMode.dark) {
            throw StateError('Automated restoration mismatch');
          }
          await Future<void>.delayed(const Duration(milliseconds: 500));
          await _capture('restored');
          await _finish();
        } else if (_automatedPhase == 'cleanup') {
          await _finish();
        } else {
          throw StateError('Unknown automated phase');
        }
      }
    });
  }

  Future<void> _exercise() async {
    setState(() => _checking = true);
    var cases = 0;
    try {
      await ref.read(appearanceProvider.notifier).ready;
      final notifier = ref.read(appearanceProvider.notifier);
      for (final mode in [ThemeMode.light, ThemeMode.dark]) {
        await ref.read(themeModeNotifierProvider.notifier).setThemeMode(mode);
        for (final style in SurfaceStyle.values) {
          await _saveChoice(() => notifier.setSurfaceStyle(style));
          for (final accent
              in _automatedPhase == 'matrix'
                  ? AccentColor.values
                  : [
                      AccentColor.proxmie,
                      AccentColor.pink,
                      AccentColor.blue,
                      AccentColor.grey,
                    ]) {
            await _saveChoice(() => notifier.setAccent(accent));
            if (!mounted) return;
            final preferences = ref.read(appearanceProvider).preferences;
            final expected =
                MaterialTheme(
                  const TextTheme(),
                  accent: accent,
                  contrast: preferences.contrast,
                ).scheme(
                  mode == ThemeMode.light ? Brightness.light : Brightness.dark,
                  contrastLevel: MediaQuery.highContrastOf(context) ? 1 : 0,
                );
            var settled = false;
            for (var attempt = 0; attempt < 40; attempt++) {
              await Future<void>.delayed(const Duration(milliseconds: 100));
              await WidgetsBinding.instance.endOfFrame;
              if (!mounted) return;
              final theme = Theme.of(context);
              settled =
                  theme.colorScheme == expected &&
                  (style == SurfaceStyle.solid
                      ? theme.cardTheme.color!.a == 1
                      : (theme.cardTheme.color!.a - preferences.glassOpacity)
                                .abs() <
                            .005);
              if (settled) break;
            }
            final restored = await ref.read(appearanceStoreProvider).load();
            if (!settled ||
                restored.accent != accent ||
                restored.surfaceStyle != style ||
                restored.contrast != preferences.contrast) {
              throw StateError('Native theme mismatch');
            }
            cases++;
          }
        }
      }
      await _saveChoice(
        () => notifier.setAccent(
          _automatedPhase == 'matrix'
              ? AccentColor.omarchyNord
              : AccentColor.proxmie,
        ),
      );
      await _saveChoice(() => notifier.setContrast(1.35));
      await _saveChoice(() => notifier.setGlassOpacity(.9));
      await Future<void>.delayed(const Duration(milliseconds: 350));
      await WidgetsBinding.instance.endOfFrame;
      if (!mounted) return;
      setState(() => _status = 'PASS: $cases native appearance cases');
      await WidgetsBinding.instance.endOfFrame;
      await _capture('matrix');
      debugPrint(
        'PROXMIE_APPEARANCE_NATIVE matrix=true cases=$cases cosmeticRetries=$_cosmeticRetries',
      );
    } catch (error) {
      if (mounted) setState(() => _status = 'FAIL: native appearance check');
      debugPrint(
        'PROXMIE_APPEARANCE_NATIVE matrix=false cases=$cases error=$error',
      );
    } finally {
      if (mounted) setState(() => _checking = false);
    }
  }

  Future<void> _saveChoice(Future<bool> Function() save) async {
    if (await save()) return;
    // Reversible isolated cosmetic records only. Exercise the same explicit
    // retry a user can make after the app reports a failed preference write.
    // Count/report every retry rather than treating the first attempt as a pass.
    _cosmeticRetries++;
    debugPrint('PROXMIE_APPEARANCE_NATIVE cosmeticRetry=$_cosmeticRetries');
    await Future<void>.delayed(const Duration(milliseconds: 300));
    if (!mounted || !await save()) {
      throw StateError('Cosmetic save retry failed');
    }
  }

  Future<void> _capture(String phase) async {
    // Scroll only the isolated check's own widgets, never another app window.
    Element? palette;
    void findPalette(Element element) {
      if (element.widget.key == const ValueKey('accent-omarchyNord')) {
        palette = element;
      }
      element.visitChildElements(findPalette);
    }

    _previewKey.currentContext!.visitChildElements(findPalette);
    if (palette != null && _automatedPhase.isNotEmpty) {
      await Scrollable.ensureVisible(palette!, alignment: .2);
      await Future<void>.delayed(const Duration(milliseconds: 300));
      await WidgetsBinding.instance.endOfFrame;
    }
    final directory = _outputDirectory.isEmpty
        ? await getTemporaryDirectory()
        : Directory(_outputDirectory);
    final boundary =
        _previewKey.currentContext!.findRenderObject()!
            as RenderRepaintBoundary;
    final image = await boundary.toImage(pixelRatio: 1.5);
    final data = await image.toByteData(format: ui.ImageByteFormat.png);
    image.dispose();
    final file = File('${directory.path}/proxmie-appearance-native-$phase.png');
    await file.writeAsBytes(data!.buffer.asUint8List());
    debugPrint('PROXMIE_APPEARANCE_NATIVE preview=${file.path}');
  }

  Future<void> _finish() async {
    try {
      final storage = PlatformSecureStorage.appearancePreferences;
      await storage.delete(key: _appearanceKey);
      await storage.delete(key: _modeKey);
      final clean =
          await storage.read(key: _appearanceKey) == null &&
          await storage.read(key: _modeKey) == null;
      if (!clean) throw StateError('Native check cleanup failed');
      if (!mounted) return;
      ref.invalidate(appearanceProvider);
      ref.invalidate(themeModeNotifierProvider);
      setState(() => _status = 'Native check data removed');
      debugPrint('PROXMIE_APPEARANCE_NATIVE cleanup=true');
    } catch (_) {
      if (mounted) setState(() => _status = 'Native check cleanup failed');
      debugPrint('PROXMIE_APPEARANCE_NATIVE cleanup=false');
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(appearanceProvider, (_, state) {
      if (!state.isReady || state.isSaving) return;
      final preferences = state.preferences;
      debugPrint(
        'PROXMIE_APPEARANCE_NATIVE verified=${state.error == null} style=${preferences.surfaceStyle.name} accent=${preferences.accent.name} contrast=${preferences.contrast} opacity=${preferences.glassOpacity}',
      );
    });
    ref.listen(themeModeNotifierProvider, (_, mode) {
      unawaited(() async {
        // Native writes may still be in progress when the mode changes on
        // screen. Check the completed write, without misreporting its latency.
        for (var attempt = 0; attempt < 20; attempt++) {
          await Future<void>.delayed(const Duration(milliseconds: 200));
          if (!mounted || ref.read(themeModeNotifierProvider) != mode) return;
          final saved = await ref.read(themeModeStoreProvider).load();
          if (saved == mode) {
            debugPrint(
              'PROXMIE_APPEARANCE_NATIVE mode=${mode.name} persisted=true',
            );
            return;
          }
        }
        debugPrint(
          'PROXMIE_APPEARANCE_NATIVE mode=${mode.name} persisted=false',
        );
      }());
    });
    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 20),
          child: Row(
            children: [
              Expanded(child: Text(_status)),
              TextButton(
                onPressed: _checking ? null : _exercise,
                child: const Text('Run check'),
              ),
              TextButton(
                onPressed: _checking ? null : _finish,
                child: const Text('Finish check'),
              ),
            ],
          ),
        ),
        const Expanded(
          child: CompanionPageBody(child: CompanionSettingsPage()),
        ),
      ],
    );
  }
}
