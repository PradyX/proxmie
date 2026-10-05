import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/theme_provider.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:go_router/go_router.dart';

class CompanionSettingsPage extends ConsumerWidget {
  const CompanionSettingsPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final mode = ref.watch(themeModeNotifierProvider);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const PageHeading(
          title: 'Make yourself at home.',
          subtitle: 'A few preferences for your companion.',
        ),
        CompanionPanel(
          title: 'Appearance',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text('Follow your device, or pick the mood you like.'),
              const SizedBox(height: 18),
              Wrap(
                spacing: 10,
                runSpacing: 10,
                children: ThemeMode.values
                    .map(
                      (value) => ChoiceChip(
                        label: Text(switch (value) {
                          ThemeMode.system => 'System',
                          ThemeMode.light => 'Light',
                          ThemeMode.dark => 'Dark',
                        }),
                        avatar: Icon(switch (value) {
                          ThemeMode.system => Icons.brightness_auto_outlined,
                          ThemeMode.light => Icons.light_mode_outlined,
                          ThemeMode.dark => Icons.dark_mode_outlined,
                        }, size: 18),
                        selected: mode == value,
                        onSelected: (_) async {
                          try {
                            await ref
                                .read(themeModeNotifierProvider.notifier)
                                .setThemeMode(value);
                          } catch (_) {
                            if (context.mounted) {
                              ScaffoldMessenger.of(context).showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'Appearance changed for this session. I couldn’t save the preference.',
                                  ),
                                ),
                              );
                            }
                          }
                        },
                      ),
                    )
                    .toList(),
              ),
            ],
          ),
        ),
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
        const CompanionPanel(
          title: 'About Proxmie',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Your Proxmox companion. A calmer way to stay close to your lab.',
              ),
              SizedBox(height: 12),
              Text(
                'Your server connection and token stay in secure storage on this device. No hosted account is needed.',
              ),
            ],
          ),
        ),
      ],
    );
  }
}
