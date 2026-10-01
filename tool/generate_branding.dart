import 'dart:io';

/// Run from the repository root with `dart run tool/generate_branding.dart`.
/// Keeps the native generators' known side effects out of project settings.
Future<void> main() async {
  final project = File('ios/Runner.xcodeproj/project.pbxproj');
  final symbolSetting = RegExp(
    r'ASSETCATALOG_COMPILER_GENERATE_SWIFT_ASSET_SYMBOL_EXTENSIONS = (YES|NO);',
  );
  final originalSymbols = symbolSetting
      .allMatches(project.readAsStringSync())
      .map((match) => match.group(1)!)
      .toList();

  Future<void> run(String executable, List<String> arguments) async {
    final process = await Process.start(
      executable,
      arguments,
      mode: ProcessStartMode.inheritStdio,
    );
    final result = await process.exitCode;
    if (result != 0) {
      throw ProcessException(
        executable,
        arguments,
        'Brand generation failed',
        result,
      );
    }
  }

  await run('flutter', ['test', 'tool/generate_brand_assets.dart']);
  try {
    await run('dart', ['run', 'flutter_launcher_icons']);
  } finally {
    // flutter_launcher_icons 0.14.4 also overwrites this unrelated boolean.
    var index = 0;
    final generatedProject = project.readAsStringSync().replaceAllMapped(
      RegExp(
        r'ASSETCATALOG_COMPILER_GENERATE_SWIFT_ASSET_SYMBOL_EXTENSIONS = [^;]+;',
      ),
      (match) {
        final value = index < originalSymbols.length
            ? originalSymbols[index]
            : 'YES';
        index++;
        return 'ASSETCATALOG_COMPILER_GENERATE_SWIFT_ASSET_SYMBOL_EXTENSIONS = $value;';
      },
    );
    project.writeAsStringSync(generatedProject);
  }

  await run('dart', ['run', 'flutter_native_splash:create']);
  // The splash generator's viewport disables browser zoom by default.
  final web = File('web/index.html');
  final html = web
      .readAsStringSync()
      .replaceAll(
        RegExp(r'''<meta\b[^>]*\bname\s*=\s*["']viewport["'][^>]*>\s*'''),
        '',
      )
      .replaceFirst(
        '</head>',
        '  <meta name="viewport" content="width=device-width, initial-scale=1.0">\n</head>',
      )
      .split('\n')
      .map((line) => line.trimRight())
      .join('\n')
      .trimRight();
  web.writeAsStringSync('$html\n');
}
