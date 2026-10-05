import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../shared/widgets/companion_widgets.dart';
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
    return CompanionPanel(
      title: 'Your services',
      action: IconButton(
        key: const Key('service-links-edit'),
        tooltip: 'Edit services',
        icon: const Icon(Icons.edit_outlined),
        onPressed: () => context.go('/home/services'),
      ),
      child: links.isEmpty
          ? const Text(
              'No services yet. Use the pencil to add your own — a dashboard, '
              'Jellyfin, the Proxmox web UI. Each tile opens the exact address '
              'you configure; Proxmie never guesses ports or paths.',
            )
          : TileGrid(
              maxColumns: 8,
              // Tiles only as wide as a launcher needs, so the space between
              // them stays small: the grid packs more per row instead of
              // spreading a few items across the panel.
              minTileWidth: 72,
              columnGap: 8,
              children: [
                for (final link in links)
                  _ServiceTile(
                    link: link,
                    icon: library.bytesFor(link.icon, link.iconVariant),
                    onOpen: () => _open(context, ref, link),
                  ),
              ],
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

const _tileRadius = BorderRadius.all(Radius.circular(16));

/// One service as a launcher tile: its artwork (or first letter) stacked over
/// its name, so a row of them reads like a dashboard rather than a list. The
/// tile carries no card chrome — the icon and the name are the whole item —
/// while the ink response keeps the tap target obvious.
class _ServiceTile extends StatelessWidget {
  const _ServiceTile({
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
    return InkWell(
      key: Key('service-tile-${link.id}'),
      onTap: onOpen,
      borderRadius: _tileRadius,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 14),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            ServiceIconBadge(
              bytes: icon,
              label: link.label,
              variant: link.iconVariant,
              size: 40,
            ),
            const SizedBox(height: 10),
            Text(
              link.label,
              style: theme.textTheme.titleSmall,
              textAlign: TextAlign.center,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
            ),
          ],
        ),
      ),
    );
  }
}
