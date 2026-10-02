import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/theme/theme_provider.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/companion_models.dart';
import 'companion_controller.dart';

class CompanionSettingsPage extends ConsumerWidget {
  const CompanionSettingsPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final mode = ref.watch(themeModeNotifierProvider);
    final session = ref.watch(companionProvider);
    final profile = session.activeProfile;
    final scenarios = DemoScenario.values.where(
      (scenario) =>
          profile?.localBackup != null ||
          !{
            DemoScenario.tryingLocal,
            DemoScenario.localConnected,
            DemoScenario.offline,
          }.contains(scenario),
    );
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
          title: 'Explore your companion',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                profile?.isDemo == false
                    ? 'Explore with a sample server to try simulated situations. Your saved connection remains separate.'
                    : 'You’re in demo mode. Try a different situation to see how Proxmie helps. No requests are sent to a server.',
              ),
              const SizedBox(height: 18),
              if (profile != null && profile.isDemo) ...[
                Text(
                  'Preview for ${profile.name}',
                  style: Theme.of(context).textTheme.labelLarge,
                ),
                const SizedBox(height: 12),
                DropdownButtonFormField<DemoScenario>(
                  itemHeight: null,
                  key: ValueKey('${profile.id}-${session.scenario.name}'),
                  initialValue: session.scenario,
                  isExpanded: true,
                  decoration: const InputDecoration(
                    labelText: 'Demo situation',
                  ),
                  items: scenarios
                      .map(
                        (scenario) => DropdownMenuItem(
                          value: scenario,
                          child: Text(scenario.label),
                        ),
                      )
                      .toList(),
                  onChanged: (scenario) =>
                      ref.read(companionProvider.notifier).preview(scenario!),
                ),
                const SizedBox(height: 16),
                Text(session.scenario.message),
                if (profile.localBackup == null) ...[
                  const SizedBox(height: 12),
                  const Text(
                    'Add a local backup in Servers to explore the fallback situations.',
                  ),
                ],
              ] else if (profile?.isDemo == false)
                OutlinedButton(
                  onPressed: () =>
                      ref.read(companionProvider.notifier).openSample(),
                  child: const Text('Explore sample mode'),
                )
              else
                const Text('Add a server to try the connection previews.'),
            ],
          ),
        ),
        const SizedBox(height: 24),
        const CompanionPanel(
          title: 'About Proxmie',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              DemoBadge(),
              SizedBox(height: 14),
              Text(
                'Your Proxmox companion. A calmer way to stay close to your lab.',
              ),
              SizedBox(height: 12),
              Text(
                'Saved connections use secure storage. Sample resources and outcomes remain available in demo mode.',
              ),
            ],
          ),
        ),
      ],
    );
  }
}
