import 'package:flutter/material.dart';
import 'package:flutter_svg/flutter_svg.dart';

/// The corrected Proxmie wordmark, or its compact P-and-dot launcher variant.
class ProxmieLogo extends StatelessWidget {
  const ProxmieLogo({super.key, this.width = 220, this.compact = false});

  final double width;
  final bool compact;

  @override
  Widget build(BuildContext context) => SvgPicture.asset(
    compact ? 'assets/branding/mark.svg' : 'assets/branding/wordmark.svg',
    width: width,
    fit: BoxFit.contain,
    semanticsLabel: 'Proxmie logo',
  );
}
