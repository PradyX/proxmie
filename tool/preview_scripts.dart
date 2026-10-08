// flutter test tool/preview_scripts.dart --dart-define=FLUTTER_SDK=/path/to/flutter
// --dart-define=CATALOG_HTML=/path/to/a/captured/public/category-page.html
// Export the real Flutter widgets using a captured current public catalog.
import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_icons.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_cache.dart';
import 'package:proxmie/features/scripts/data/catalog_icon_repository.dart';
import 'package:proxmie/features/scripts/data/catalog_parser.dart';
import 'package:proxmie/features/scripts/presentation/scripts_page.dart';

import '../test/connections/helpers.dart';
import '../test/notifications/fixtures.dart';
import '../test/scripts/fixtures.dart';

void main() {
  testWidgets('export current catalog Flutter previews', (tester) async {
    const sdk = String.fromEnvironment('FLUTTER_SDK');
    const htmlPath = String.fromEnvironment('CATALOG_HTML');
    const variant = String.fromEnvironment('PREVIEW_VARIANT');
    const iconDirectory = String.fromEnvironment('ICON_FIXTURE_DIRECTORY');
    if (sdk.isEmpty || htmlPath.isEmpty) {
      throw StateError('Supply FLUTTER_SDK and CATALOG_HTML.');
    }
    if (!RegExp(r'^[a-z0-9-]{0,40}$').hasMatch(variant)) {
      throw StateError('PREVIEW_VARIANT must be a short filename suffix.');
    }
    await tester.runAsync(() async {
      final font = FontLoader('Roboto');
      for (final weight in ['Regular', 'Medium', 'Bold']) {
        font.addFont(
          Future.value(
            ByteData.sublistView(
              await File(
                '$sdk/bin/cache/artifacts/material_fonts/Roboto-$weight.ttf',
              ).readAsBytes(),
            ),
          ),
        );
      }
      await font.load();
      await (FontLoader('MaterialIcons')..addFont(
            Future.value(
              ByteData.sublistView(
                await File(
                  '$sdk/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf',
                ).readAsBytes(),
              ),
            ),
          ))
          .load();
    });
    final catalog = CatalogParser.fromPage(
      File(htmlPath).readAsStringSync(),
      DateTime.now(),
    );
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (_) async => null,
        );
    final directory = Directory(
      '/Users/prady/Vault/Projects/proxmie/Attachments/proxmie-previews/roadmap6${variant.isEmpty ? '' : '-$variant'}',
    );
    directory.createSync(recursive: true);
    final key = GlobalKey();
    for (final (name, size, brightness, scale, route) in [
      (
        'desktop-light',
        const Size(1440, 1000),
        Brightness.light,
        1.0,
        '/scripts',
      ),
      ('phone-dark', const Size(390, 900), Brightness.dark, 1.0, '/scripts'),
      (
        'phone-large-text',
        const Size(390, 1000),
        Brightness.light,
        2.0,
        '/scripts',
      ),
      (
        'details-dark',
        const Size(390, 1000),
        Brightness.dark,
        1.0,
        '/scripts/adguard',
      ),
      (
        'support-desktop',
        const Size(1440, 1100),
        Brightness.light,
        1.0,
        '/scripts/support',
      ),
      (
        'support-phone-large-text',
        const Size(390, 1000),
        Brightness.dark,
        2.0,
        '/scripts/support',
      ),
      (
        'haos-details-phone',
        const Size(390, 1000),
        Brightness.light,
        1.0,
        '/scripts/haos-vm',
      ),
      (
        'glances-details-phone',
        const Size(390, 1000),
        Brightness.dark,
        1.0,
        '/scripts/glances',
      ),
      (
        'governor-details-desktop',
        const Size(1440, 1000),
        Brightness.dark,
        1.0,
        '/scripts/scaling-governor',
      ),
    ]) {
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.platformBrightnessTestValue = brightness;
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      final container = ProviderContainer(
        overrides: [
          connectionStoreProvider.overrideWithValue(MemoryConnectionStore()),
          notificationStoreProvider.overrideWithValue(
            MemoryNotificationStore(),
          ),
          catalogRepositoryProvider.overrideWithValue(
            FixtureCatalogRepository(),
          ),
          catalogIconRepositoryProvider.overrideWithValue(
            _PreviewIcons(iconDirectory),
          ),
          catalogStoreProvider.overrideWithValue(
            MemoryCatalogStore()..raw = jsonEncode(catalog.toJson()),
          ),
          companionPrefProvider.overrideWithValue(CatalogPrefStore()),
        ],
      );
      await tester.pumpWidget(
        RepaintBoundary(
          key: key,
          child: UncontrolledProviderScope(
            container: container,
            child: const ProxmieApp(),
          ),
        ),
      );
      container.read(appRouterProvider).go(route);
      await tester.pumpAndSettle();
      // Raster decoding completes on the engine outside the test's fake clock.
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 100)),
      );
      await tester.pump();
      expect(tester.takeException(), isNull);
      Future<void> capture(String filename) => tester.runAsync(() async {
        final boundary =
            key.currentContext!.findRenderObject() as RenderRepaintBoundary;
        final frame = await boundary.toImage(pixelRatio: 1.5);
        final bytes = await frame.toByteData(format: ui.ImageByteFormat.png);
        await File(
          '${directory.path}/$filename.png',
        ).writeAsBytes(bytes!.buffer.asUint8List());
        frame.dispose();
      });
      await capture(name);
      if (route == '/scripts') {
        await tester.ensureVisible(find.byType(ScriptCatalogCard).first);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await capture('$name-cards');
      }
      await tester.pumpWidget(const SizedBox());
      await tester.pump();
      container.dispose();
    }
    tester.view.resetPhysicalSize();
    tester.view.resetDevicePixelRatio();
    tester.platformDispatcher.clearPlatformBrightnessTestValue();
    tester.platformDispatcher.clearTextScaleFactorTestValue();
  });
}

class _PreviewIcons implements CatalogIconRepository {
  const _PreviewIcons(this.directory);
  final String directory;

  @override
  Future<Uint8List?> load(Uri uri) async {
    if (directory.isEmpty) return null;
    final file = File('$directory/${CatalogIconCache.key(uri)}.icon');
    if (!file.existsSync()) return null;
    final bytes = file.readAsBytesSync();
    return PublicCatalogIconRepository.validRaster(bytes) ? bytes : null;
  }
}
