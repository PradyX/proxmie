import 'package:flutter/material.dart';

import 'package:proxmie/core/theme/appearance_preferences.dart';

/// Which composition Home is using. Sections read this instead of taking a
/// style parameter through every constructor, so a rack-only section and a
/// deep widget (maintenance, for example) stay free of style plumbing.
///
/// The default is Bento, which keeps every existing caller that renders a Home
/// section outside the scope (tests, previews) unchanged.
class HomeStyleScope extends InheritedWidget {
  const HomeStyleScope({super.key, required this.style, required super.child});

  final HomeStyle style;

  static HomeStyle of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<HomeStyleScope>()?.style ??
      HomeStyle.bento;

  @override
  bool updateShouldNotify(HomeStyleScope oldWidget) => oldWidget.style != style;
}
