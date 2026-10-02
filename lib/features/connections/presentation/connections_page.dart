import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';

class ConnectionsPage extends ConsumerWidget {
  const ConnectionsPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final controller = ref.read(companionProvider.notifier);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        PageHeading(
          title: 'Your ways home.',
          subtitle:
              'One profile per server. An optional local address gives you another route.',
          action: FilledButton.icon(
            onPressed: () => context.go('/connections/new'),
            icon: const Icon(Icons.add),
            label: const Text('Add a server'),
          ),
        ),
        const Text(
          'Demo profiles are kept for this app session. Nothing connects to these addresses.',
        ),
        const SizedBox(height: 20),
        if (session.profiles.isEmpty)
          const MessagePanel(
            title: 'A home for your first server',
            message:
                'Add an address, or start with a sample server from the welcome screen.',
            icon: Icons.hub_outlined,
          )
        else
          for (final profile in session.profiles) ...[
            CompanionPanel(
              title: profile.name,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Align(
                    alignment: Alignment.centerLeft,
                    child: StatusTag(
                      label: profile.id == session.activeId
                          ? 'Selected · demo'
                          : 'Saved · demo',
                      icon: profile.id == session.activeId
                          ? Icons.check_circle_outline
                          : Icons.hub_outlined,
                    ),
                  ),
                  const SizedBox(height: 12),
                  DetailLine(
                    'Primary · ${profile.kind.label}',
                    profile.primary.url,
                  ),
                  DetailLine(
                    'Local backup',
                    profile.localBackup?.url ?? 'Not added',
                  ),
                  if (profile.localBackup != null) ...[
                    const SizedBox(height: 8),
                    const Text(
                      'The local route only helps when this device can reach that network.',
                    ),
                  ],
                  const SizedBox(height: 18),
                  Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    children: [
                      FilledButton(
                        onPressed: () {
                          controller.select(profile.id);
                          context.go('/home');
                        },
                        child: Text(
                          profile.id == session.activeId
                              ? 'Open companion'
                              : 'Use this server',
                        ),
                      ),
                      OutlinedButton.icon(
                        onPressed: () =>
                            context.go('/connections/edit/${profile.id}'),
                        icon: const Icon(Icons.edit_outlined),
                        label: const Text('Edit'),
                      ),
                      TextButton.icon(
                        onPressed: () async {
                          final remove = await showDialog<bool>(
                            context: context,
                            builder: (context) => AlertDialog(
                              title: Text('Remove ${profile.name}?'),
                              content: const Text(
                                'This removes the demo profile and its addresses from this session. Your server is unaffected.',
                              ),
                              actions: [
                                TextButton(
                                  onPressed: () =>
                                      Navigator.pop(context, false),
                                  child: const Text('Keep server'),
                                ),
                                FilledButton(
                                  onPressed: () => Navigator.pop(context, true),
                                  child: const Text('Remove profile'),
                                ),
                              ],
                            ),
                          );
                          if (remove == true) controller.remove(profile.id);
                        },
                        icon: const Icon(Icons.delete_outline),
                        label: const Text('Remove'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 20),
          ],
      ],
    );
  }
}
