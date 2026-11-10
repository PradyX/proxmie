// Run with: flutter test tool/generate_brand_assets.dart
// Uses Flutter's SVG renderer to export native PNGs from the vector sources.
import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter_svg/flutter_svg.dart';
import 'package:flutter_test/flutter_test.dart';

Future<void> exportSvg(
  String asset,
  String output,
  int width,
  int height, {
  ui.Color? background,
  double inset = 0,
  bool roundedBackground = false,
}) async {
  final source = File(asset).readAsStringSync();
  final info = await vg.loadPicture(SvgStringLoader(source), null);
  final recorder = ui.PictureRecorder();
  final canvas = ui.Canvas(recorder);
  if (background != null) {
    final paint = ui.Paint()..color = background;
    if (roundedBackground) {
      canvas.drawRRect(
        ui.RRect.fromRectAndRadius(
          ui.Rect.fromLTWH(
            width * inset,
            height * inset,
            width * (1 - 2 * inset),
            height * (1 - 2 * inset),
          ),
          ui.Radius.circular(width * 0.18),
        ),
        paint,
      );
    } else {
      canvas.drawRect(
        ui.Rect.fromLTWH(0, 0, width.toDouble(), height.toDouble()),
        paint,
      );
    }
  }
  canvas.translate(width * inset, height * inset);
  canvas.scale(
    width * (1 - 2 * inset) / info.size.width,
    height * (1 - 2 * inset) / info.size.height,
  );
  canvas.drawPicture(info.picture);
  final picture = recorder.endRecording();
  final image = await picture.toImage(width, height);
  final png = await image.toByteData(format: ui.ImageByteFormat.png);
  File(output).writeAsBytesSync(png!.buffer.asUint8List());
  image.dispose();
  picture.dispose();
  info.picture.dispose();
}

/// Android small icons use the mark's alpha silhouette, without a colored tile.
/// Keep the exact P outline/hole and dot tied to the production vector source.
void exportNotificationVector() {
  final svg = File('assets/branding/mark.svg').readAsStringSync();
  String attribute(String element, String name) =>
      RegExp('$name="([^"]+)"').firstMatch(element)!.group(1)!;
  final viewport = attribute(
    svg,
    'viewBox',
  ).split(RegExp(r'\s+')).map(double.parse).toList();
  final outline = attribute(
    RegExp(r'<path\b[^>]+>').firstMatch(svg)!.group(0)!,
    'd',
  );
  final circle = RegExp(r'<circle\b[^>]+>').firstMatch(svg)!.group(0)!;
  final cx = double.parse(attribute(circle, 'cx'));
  final cy = double.parse(attribute(circle, 'cy'));
  final r = double.parse(attribute(circle, 'r'));
  File(
    'android/app/src/main/res/drawable/ic_notification.xml',
  ).writeAsStringSync(
    '''<!-- Generated from assets/branding/mark.svg by tool/generate_brand_assets.dart. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="${viewport[2]}" android:viewportHeight="${viewport[3]}">
    <group android:translateX="${-viewport[0]}" android:translateY="${-viewport[1]}">
        <path android:fillColor="#FFFFFFFF" android:pathData="$outline" />
        <path android:fillColor="#FFFFFFFF" android:pathData="M${cx - r},$cy A$r,$r 0,1 0,${cx + r},$cy A$r,$r 0,1 0,${cx - r},$cy Z" />
    </group>
</vector>
''',
  );
}

void main() {
  test('export native branding assets from the SVG sources', () async {
    const dir = 'assets/branding';
    // Preserve the corrected seven-letter wordmark's proportions.
    await exportSvg('$dir/wordmark.svg', '$dir/wordmark.png', 932, 189);
    await exportSvg('$dir/mark.svg', '$dir/mark.png', 1024, 1024);
    await exportSvg(
      '$dir/mark-on-blue.svg',
      '$dir/mark-on-blue.png',
      1024,
      1024,
    );
    await exportSvg(
      '$dir/mark-on-blue.svg',
      '$dir/app-icon.png',
      1024,
      1024,
      background: const ui.Color(0xFF3568C0),
    );
    // macOS does not mask legacy AppIcon PNGs; include the tile shape/margins.
    await exportSvg(
      '$dir/mark-on-blue.svg',
      '$dir/app-icon-macos.png',
      1024,
      1024,
      background: const ui.Color(0xFF3568C0),
      inset: 0.1,
      roundedBackground: true,
    );
    exportNotificationVector();
    // Web maskable icons need more clearance than ordinary launcher icons.
    await exportSvg(
      '$dir/mark-on-blue.svg',
      '$dir/app-icon-web.png',
      1024,
      1024,
      background: const ui.Color(0xFF3568C0),
      inset: 0.12,
    );
    // Keep all visible artwork inside Android 12's circular splash mask.
    await exportSvg(
      '$dir/mark.svg',
      '$dir/splash-mark.png',
      1152,
      1152,
      inset: 0.2,
    );
  });
}
