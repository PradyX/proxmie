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
}) async {
  final source = File(asset).readAsStringSync();
  final info = await vg.loadPicture(SvgStringLoader(source), null);
  final recorder = ui.PictureRecorder();
  final canvas = ui.Canvas(recorder);
  if (background != null) {
    canvas.drawRect(
      ui.Rect.fromLTWH(0, 0, width.toDouble(), height.toDouble()),
      ui.Paint()..color = background,
    );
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

void main() {
  test('export native branding assets from the SVG sources', () async {
    const dir = 'assets/branding';
    // Preserve the corrected seven-letter wordmark's proportions.
    await exportSvg('$dir/wordmark.svg', '$dir/wordmark.png', 932, 189);
    await exportSvg('$dir/mark.svg', '$dir/mark.png', 1024, 1024);
    await exportSvg(
      '$dir/mark.svg',
      '$dir/app-icon.png',
      1024,
      1024,
      background: const ui.Color(0xFFCC768F),
    );
    // Web maskable icons need more clearance than ordinary launcher icons.
    await exportSvg(
      '$dir/mark.svg',
      '$dir/app-icon-web.png',
      1024,
      1024,
      background: const ui.Color(0xFFCC768F),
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
