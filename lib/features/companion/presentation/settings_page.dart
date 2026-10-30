import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'appearance_settings_section.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/presentation/live_connection_panel.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/i18n/strings.g.dart';

class CompanionSettingsPage extends ConsumerWidget {
  const CompanionSettingsPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const PageHeading(
          title: 'Make yourself at home.',
          subtitle: 'A few preferences for your companion.',
        ),
        const _ServerCard(),
        const SizedBox(height: 24),
        const AppearanceSettingsSection(),
        const SizedBox(height: 24),
        CompanionPanel(
          title: 'Notifications',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'History, category preferences and quiet hours for your saved server.',
              ),
              const SizedBox(height: 16),
              OutlinedButton.icon(
                onPressed: () => context.go('/settings/notifications'),
                icon: const Icon(Icons.notifications_outlined),
                label: const Text('Alert preferences'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 24),
        CompanionPanel(
          title: 'Continuous monitoring',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Run your own observer to watch backups while this app is '
                'closed. Events go to your own ntfy or Gotify — nothing '
                'through a Proxmie service.',
              ),
              const SizedBox(height: 16),
              OutlinedButton.icon(
                onPressed: () => context.go('/settings/monitoring'),
                icon: const Icon(Icons.monitor_heart_outlined),
                label: const Text('Observer setup & status'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 24),
        CompanionPanel(
          title: 'About Proxmie',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Your Proxmox companion. A calmer way to stay close to your lab.',
              ),
              const SizedBox(height: 12),
              const Text(
                'Your server connection and token stay in secure storage on this device. No hosted account is needed.',
              ),
              const SizedBox(height: 12),
              TextButton(
                onPressed: () => showLicensePage(context: context),
                child: Text(t.appearance.licenses),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

/// The saved connection lives here rather than behind its own destination:
/// with one server per device there is nothing to browse, only to inspect and
/// edit. Without a saved server the card offers the first-run action instead.
class _ServerCard extends ConsumerWidget {
  const _ServerCard();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = ref.watch(liveConnectionProvider);
    if (live.saved != null || live.failure != null) {
      return const LiveConnectionPanel();
    }
    return CompanionPanel(
      title: 'Server',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'One Proxmox server can be saved on this device, with an optional '
            'local backup address.',
          ),
          const SizedBox(height: 16),
          FilledButton.icon(
            onPressed: () => context.go('/connections/new'),
            icon: const Icon(Icons.add),
            label: const Text('Add a server'),
          ),
        ],
      ),
    );
  }
}
