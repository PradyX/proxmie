import 'package:proxmie/features/guest_management/presentation/guest_change_widgets.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/provisioning/presentation/create_guest_page.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/operation_controller.dart';
import 'guest_actions_panel.dart';

class ActivityPage extends ConsumerWidget {
  const ActivityPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final profile = ref.watch(companionProvider).activeProfile;
    final state = ref.watch(operationsProvider);
    final entries = state.entries
        .where((e) => e.target.connectionId == profile?.id)
        .toList();
    final creations = ref
        .watch(provisioningProvider)
        .records
        .where((r) => r.connectionId == profile?.id)
        .toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/guests'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('VMs & LXCs'),
          ),
        ),
        const PageHeading(
          title: 'Following things through.',
          subtitle:
              'Power actions requested from Proxmie, and their server task results.',
        ),
        CompanionPanel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'Request acceptance and task completion are separate. Leaving a page or closing the app does not cancel a server task. The latest 50 local records are stored in device secure storage; this is not the server’s complete task history.',
              ),
              if (profile == null)
                const Text('Connect your server to follow its power actions.'),
              if (state.failure != null) Text(state.failure!.message),
              if (!state.ready)
                TextButton(
                  onPressed: () =>
                      ref.read(operationsProvider.notifier).restore(),
                  child: const Text('Reload operation journal'),
                ),
              if (entries.isEmpty && profile != null)
                const Padding(
                  padding: EdgeInsets.only(top: 16),
                  child: Text(
                    'No Proxmie power actions have been recorded for this server.',
                  ),
                ),
              for (final entry in entries) OperationCard(entry: entry),
              const GuestChangeRecords(),
              if (creations.isNotEmpty) ...[
                const SizedBox(height: 24),
                Text(
                  'Guest creations',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                const Text(
                  'A creation task is separate from the guest existing: a completed task still needs a read of the new VM or LXC.',
                ),
                for (final record in creations)
                  ProvisionRecordCard(record: record),
              ],
            ],
          ),
        ),
      ],
    );
  }
}
