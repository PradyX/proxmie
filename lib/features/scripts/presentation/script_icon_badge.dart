import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../brief/domain/service_icon.dart';
import '../../brief/presentation/service_icon_badge.dart';
import '../application/catalog_icons.dart';
import '../domain/script_catalog.dart';

class ScriptIconBadge extends ConsumerWidget {
  const ScriptIconBadge({super.key, required this.entry, this.size = 44});
  final CommunityScript entry;
  final double size;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final uri = entry.icon;
    final bytes = uri == null
        ? null
        : ref.watch(catalogIconProvider(uri)).asData?.value;
    return ServiceIconBadge(
      label: entry.name,
      bytes: bytes,
      size: size,
      // Default upstream artwork includes dark monochrome logos.
      variant: ServiceIconVariant.light,
    );
  }
}
