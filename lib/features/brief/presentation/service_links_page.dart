import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../../connections/application/live_connection_controller.dart';
import '../application/service_links.dart';
import '../application/service_icons.dart';
import 'service_icon_badge.dart';
import 'service_link_dialog.dart';
import 'service_discovery_section.dart';

/// Managing a connection's services: ordering, editing and removing.
///
/// Home shows only each service's icon and name so the dashboard stays a
/// launcher; the address and port are shown here, where there is room to read
/// them and to change them.
class ServiceLinksPage extends ConsumerWidget {
  const ServiceLinksPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final links = ref.watch(serviceLinksProvider);
    final library = ref.watch(serviceIconLibraryProvider);
    final saved = ref.watch(liveConnectionProvider).saved;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const PageHeading(
          title: 'Your services.',
          subtitle:
              'Open a service to change its name, icon, address or port, or '
              'drag it to change the order Home shows.',
        ),
        if (saved == null)
          const CompanionPanel(
            child: Text('Connect a server to manage its services.'),
          )
        else
          CompanionPanel(
            title: saved.name,
            action: IconButton(
              key: const Key('service-links-add'),
              tooltip: 'Add service',
              icon: const Icon(Icons.add),
              onPressed: () => _edit(context, null),
            ),
            child: links.isEmpty
                ? const Text(
                    'No services yet. Add one with the plus button, or discover '
                    'web services on your running VMs and LXCs below.',
                  )
                : ReorderableListView.builder(
                    shrinkWrap: true,
                    physics: const NeverScrollableScrollPhysics(),
                    buildDefaultDragHandles: false,
                    itemCount: links.length,
                    // onReorderItem already reports the target position with
                    // the dragged row taken out of the list.
                    onReorderItem: (oldIndex, newIndex) => ref
                        .read(serviceLinksProvider.notifier)
                        .move(links[oldIndex].id, newIndex),
                    itemBuilder: (context, index) {
                      final link = links[index];
                      return _ServiceRow(
                        key: ValueKey(link.id),
                        index: index,
                        link: link,
                        icon: library.bytesFor(link.icon, link.iconVariant),
                        onEdit: () => _edit(context, link),
                      );
                    },
                  ),
          ),
        if (saved != null) ...[
          const SizedBox(height: 16),
          const ServiceDiscoverySection(),
        ],
      ],
    );
  }

  void _edit(BuildContext context, ServiceLink? link) => showDialog<void>(
    context: context,
    builder: (_) => ServiceLinkDialog(link: link),
  );
}

class _ServiceRow extends StatelessWidget {
  const _ServiceRow({
    super.key,
    required this.index,
    required this.link,
    required this.icon,
    required this.onEdit,
  });

  final int index;
  final ServiceLink link;
  final Uint8List? icon;
  final VoidCallback onEdit;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final uri = Uri.tryParse(link.url);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        children: [
          ServiceIconBadge(
            bytes: icon,
            label: link.label,
            variant: link.iconVariant,
            size: 40,
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(link.label, style: theme.textTheme.titleSmall),
                const SizedBox(height: 2),
                Text(
                  uri == null ? link.url : _addressLabel(uri),
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
          IconButton(
            tooltip: 'Edit ${link.label}',
            icon: const Icon(Icons.edit_outlined),
            onPressed: onEdit,
          ),
          ReorderableDragStartListener(
            index: index,
            child: Tooltip(
              message: 'Drag to reorder ${link.label}',
              child: const Padding(
                padding: EdgeInsets.all(12),
                child: Icon(Icons.drag_handle),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// `host[:port][/path]` — the honest, compact form of the stored URL.
String _addressLabel(Uri uri) {
  final host = uri.host.contains(':') ? '[${uri.host}]' : uri.host;
  final port = uri.hasPort ? ':${uri.port}' : '';
  final path = uri.path == '/' ? '' : uri.path;
  return '$host$port$path';
}
