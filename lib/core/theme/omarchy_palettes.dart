import 'package:flutter/material.dart';

part 'omarchy_palettes.g.dart';

/// Original stock color tokens, kept separately from Proxmie's Material mapping.
/// No desktop files, network requests, fonts or native services are used.
class OmarchyPalette {
  const OmarchyPalette({
    required this.slug,
    required this.name,
    required this.originalBrightness,
    required this.sourceSha256,
    required this.colors,
  });

  final String slug, name, sourceSha256;
  final Brightness originalBrightness;
  final Map<String, Color> colors;

  Color get accent => colors['accent']!;
  String get sourceUrl =>
      '${OmarchyPalettes.repository}/blob/${OmarchyPalettes.revision}/themes/$slug/colors.toml';
}
