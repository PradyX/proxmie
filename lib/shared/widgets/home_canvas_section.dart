import 'package:flutter/material.dart';

import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'bento_layout.dart';
import 'home_style_scope.dart';
import 'rack_layout.dart';

/// A titled Home section. Its content is identical in both Home styles; only
/// the chrome changes — a bento tile, or a thin-framed rack band.
class HomeCanvasSection extends StatelessWidget {
  const HomeCanvasSection({
    super.key,
    required this.title,
    required this.child,
    this.action,
    this.meta,
    this.span = 1,
  });

  final String title;
  final Widget child;
  final Widget? action;

  /// Optional trailing text in the section's heading row.
  final String? meta;

  /// Columns the section asks for in a [BentoGrid].
  final int span;

  @override
  Widget build(BuildContext context) => switch (HomeStyleScope.of(context)) {
    HomeStyle.rack => RackBand(
      title: title,
      meta: meta,
      action: action,
      child: child,
    ),
    HomeStyle.bento => BentoTile(
      title: title,
      meta: meta,
      action: action,
      span: span,
      child: child,
    ),
  };
}
