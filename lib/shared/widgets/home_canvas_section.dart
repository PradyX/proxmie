import 'package:flutter/material.dart';

/// Open sections for Home's service canvas, without dashboard card chrome.
class HomeCanvasSection extends StatelessWidget {
  const HomeCanvasSection({
    super.key,
    required this.title,
    required this.child,
    this.action,
  });

  final String title;
  final Widget child;
  final Widget? action;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      Row(
        children: [
          Expanded(
            child: Text(
              title,
              style: Theme.of(
                context,
              ).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700),
            ),
          ),
          if (action != null) action!,
        ],
      ),
      const SizedBox(height: 16),
      child,
    ],
  );
}
