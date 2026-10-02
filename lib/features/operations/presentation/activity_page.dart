import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/operation_controller.dart';
import 'guest_actions_panel.dart';

class ActivityPage extends ConsumerWidget {
  const ActivityPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final profile = ref.watch(companionProvider).activeProfile;
    final state = profile?.isDemo == false
        ? ref.watch(operationsProvider)
        : null;
    final entries =
        state?.entries
            .where((e) => e.target.connectionId == profile?.id)
            .toList() ??
        [];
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
                'Request acceptance and task completion are separate. Leaving a page or closing the app does not cancel a server task. The latest 50 local records are stored in Keychain; this is not the server’s complete task history.',
              ),
              if (profile?.isDemo != false)
                const Text(
                  'Open a sample VM or LXC to preview success, rejection, delayed, failed and uncertain outcomes. Demo results stay on that details screen and are not saved.',
                ),
              if (state?.failure != null) Text(state!.failure!.message),
              if (state?.ready == false)
                TextButton(
                  onPressed: () =>
                      ref.read(operationsProvider.notifier).restore(),
                  child: const Text('Reload operation journal'),
                ),
              if (entries.isEmpty && profile?.isDemo == false)
                const Padding(
                  padding: EdgeInsets.only(top: 16),
                  child: Text(
                    'No Proxmie power actions have been recorded for this server.',
                  ),
                ),
              for (final entry in entries) OperationCard(entry: entry),
            ],
          ),
        ),
      ],
    );
  }
}
