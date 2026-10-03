import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/live_connection_controller.dart';
import 'live_connection_panel.dart';

class ConnectionsPage extends ConsumerWidget {
  const ConnectionsPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final live = ref.watch(liveConnectionProvider);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        PageHeading(
          title: 'Your ways home.',
          subtitle:
              'One profile per server. An optional local address gives you another route.',
          action: FilledButton.icon(
            onPressed: () => context.go(
              live.saved == null
                  ? '/connections/new'
                  : '/connections/edit/${live.saved!.id}',
            ),
            icon: const Icon(Icons.add),
            label: Text(
              live.saved == null ? 'Add a server' : 'Edit saved server',
            ),
          ),
        ),
        const Text(
          'One server can be saved securely on this device, with an optional local backup address.',
        ),
        const SizedBox(height: 20),
        if (live.failure != null && live.saved == null) ...[
          const LiveConnectionPanel(),
          const SizedBox(height: 20),
        ],
        if (session.profiles.isEmpty)
          const MessagePanel(
            title: 'A home for your first server',
            message:
                'Add your Proxmox server address and sign-in details to get started.',
            icon: Icons.hub_outlined,
          )
        else ...[
          const LiveConnectionPanel(),
          const SizedBox(height: 12),
          OutlinedButton(
            onPressed: () => context.go('/home'),
            child: const Text('Open saved companion'),
          ),
        ],
      ],
    );
  }
}
