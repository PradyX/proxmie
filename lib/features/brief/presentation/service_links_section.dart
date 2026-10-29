import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/appearance_surfaces.dart';

import '../../../shared/widgets/home_canvas_section.dart';
import '../../../shared/widgets/home_style_scope.dart';
import '../../../i18n/strings.g.dart';
import '../application/service_links.dart';
import '../application/service_icons.dart';
import 'service_icon_badge.dart';

/// The user's own services as a short dashboard: one compact tile per service
/// showing its icon and name, so more of them fit. Adding, editing, removing
/// and ordering all live on the services page behind the panel's edit button,
/// and every tile opens the exact configured address — no scanning, no assumed
/// ports, no path rewriting.
class ServiceLinksSection extends ConsumerWidget {
  const ServiceLinksSection({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final links = ref.watch(serviceLinksProvider);
    final library = ref.watch(serviceIconLibraryProvider);
    final rack = HomeStyleScope.of(context) == HomeStyle.rack;
    return HomeCanvasSection(
      title: t.serviceCanvas.yourServices,
      action: IconButton(
        key: const Key('service-links-edit'),
        tooltip: t.serviceCanvas.editServices,
        icon: const Icon(Icons.edit_outlined),
        onPressed: () => context.go('/home/services'),
      ),
      child: links.isEmpty
          ? const Text(
              'No services yet. Use the pencil to add or discover services. '
              'Each tile opens the exact address you choose.',
            )
          : rack
          ? _RackPatchBay(
              links: links,
              library: library,
              onOpen: (link) => _open(context, ref, link),
            )
          : LayoutBuilder(
              builder: (context, box) {
                // Content width accounts for the sidebar, split windows and
                // the 16px tile padding Home wraps this section in. Column
                // count is independent of the number of saved services.
                final columns = box.maxWidth >= 928
                    ? 8
                    : box.maxWidth >= 568
                    ? 6
                    : 4;
                final labelHeight =
                    MediaQuery.textScalerOf(context).scale(12) * 1.5 * 2;
                final iconSize =
                    ((box.maxWidth - (columns - 1) * 8) / columns - 8).clamp(
                      0.0,
                      64.0,
                    );
                return GridView.builder(
                  key: const Key('home-service-grid'),
                  shrinkWrap: true,
                  primary: false,
                  physics: const NeverScrollableScrollPhysics(),
                  itemCount: links.length,
                  gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                    crossAxisCount: columns,
                    crossAxisSpacing: 8,
                    mainAxisSpacing: 12,
                    mainAxisExtent: iconSize + 10 + labelHeight + 16,
                  ),
                  itemBuilder: (context, index) {
                    final link = links[index];
                    return _ServiceTile(
                      link: link,
                      icon: library.bytesFor(link.icon, link.iconVariant),
                      iconSize: iconSize,
                      onOpen: () => _open(context, ref, link),
                    );
                  },
                );
              },
            ),
    );
  }

  Future<void> _open(
    BuildContext context,
    WidgetRef ref,
    ServiceLink link,
  ) async {
    final ok = await ref.read(serviceLinksProvider.notifier).open(link);
    if (!context.mounted || ok) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text('No app on this device can open ${link.url}.')),
    );
  }
}

/// Services as a patch bay: one port per service, its host and port printed
/// underneath. Tapping a port opens exactly the stored address, like a tile.
class _RackPatchBay extends StatelessWidget {
  const _RackPatchBay({
    required this.links,
    required this.library,
    required this.onOpen,
  });

  final List<ServiceLink> links;
  final ServiceIconLibrary library;
  final void Function(ServiceLink) onOpen;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final scale = MediaQuery.textScalerOf(context).scale(12) / 12;
      final columns = box.maxWidth >= 820 * scale
          ? 4
          : box.maxWidth >= 520 * scale
          ? 3
          : 2;
      // One name line and one address line; both grow with accessibility text.
      final extent = 80 + (scale - 1) * 44;
      return GridView.builder(
        key: const Key('home-service-grid'),
        shrinkWrap: true,
        primary: false,
        physics: const NeverScrollableScrollPhysics(),
        itemCount: links.length,
        gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
          crossAxisCount: columns,
          crossAxisSpacing: 8,
          mainAxisSpacing: 8,
          mainAxisExtent: extent,
        ),
        itemBuilder: (context, index) {
          final link = links[index];
          return _ServicePort(
            link: link,
            icon: library.bytesFor(link.icon, link.iconVariant),
            onOpen: () => onOpen(link),
          );
        },
      );
    },
  );
}

class _ServicePort extends StatelessWidget {
  const _ServicePort({
    required this.link,
    required this.icon,
    required this.onOpen,
  });

  final ServiceLink link;
  final Uint8List? icon;
  final VoidCallback onOpen;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final radius = BorderRadius.circular(3);
    return Tooltip(
      message: link.url,
      child: Material(
        color: appearanceSurfaceColor(context, colors.surfaceContainerLowest),
        shape: RoundedRectangleBorder(
          borderRadius: radius,
          side: BorderSide(color: colors.outlineVariant.withValues(alpha: .7)),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          key: Key('service-tile-${link.id}'),
          onTap: onOpen,
          child: Padding(
            padding: const EdgeInsets.all(11),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    ServiceIconBadge(
                      bytes: icon,
                      label: link.label,
                      variant: link.iconVariant,
                      size: 26,
                    ),
                    const SizedBox(width: 9),
                    Expanded(
                      child: Text(
                        link.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: theme.textTheme.labelLarge?.copyWith(
                          fontWeight: FontWeight.w600,
                          height: 1.2,
                        ),
                      ),
                    ),
                  ],
                ),
                const Spacer(),
                Text(
                  _rackAddress(link),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.labelSmall?.copyWith(
                    color: colors.onSurfaceVariant,
                    letterSpacing: .3,
                    fontFeatures: const [FontFeature.tabularFigures()],
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  /// Display only: the configured address is still opened verbatim.
  static String _rackAddress(ServiceLink link) {
    final uri = Uri.tryParse(link.url);
    if (uri == null || uri.host.isEmpty) return link.url;
    return uri.hasPort ? '${uri.host}:${uri.port}' : uri.host;
  }
}

const _tileRadius = BorderRadius.all(Radius.circular(16));

/// One service as a launcher tile: its artwork (or first letter) stacked over
/// its name, so a row of them reads like a dashboard rather than a list. The
/// tile carries no card chrome — the icon and the name are the whole item —
/// while the ink response keeps the tap target obvious.
class _ServiceTile extends StatelessWidget {
  const _ServiceTile({
    required this.link,
    required this.icon,
    required this.iconSize,
    required this.onOpen,
  });

  final ServiceLink link;
  final Uint8List? icon;
  final double iconSize;
  final VoidCallback onOpen;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Tooltip(
      message: link.label,
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          key: Key('service-tile-${link.id}'),
          onTap: onOpen,
          borderRadius: _tileRadius,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 8),
            child: Column(
              mainAxisAlignment: MainAxisAlignment.start,
              children: [
                ServiceIconBadge(
                  bytes: icon,
                  label: link.label,
                  variant: link.iconVariant,
                  size: iconSize,
                ),
                const SizedBox(height: 10),
                Text(
                  link.label,
                  style: theme.textTheme.labelMedium?.copyWith(height: 1.5),
                  textAlign: TextAlign.center,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
