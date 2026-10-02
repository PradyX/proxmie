import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/companion_models.dart';
import 'companion_controller.dart';

class InventoryGate extends ConsumerWidget {
  const InventoryGate({super.key, required this.child});
  final Widget child;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final profile = session.activeProfile;
    if (profile == null) {
      return MessagePanel(
        title: 'Let’s find your way home',
        message: 'Add a server to start exploring your companion.',
        icon: Icons.cottage_outlined,
        action: FilledButton(
          onPressed: () => context.go('/connections/new'),
          child: const Text('Add a server'),
        ),
      );
    }
    final scenario = session.scenario;
    if (!profile.isDemo) {
      return const MessagePanel(
        title: 'A place for your live resources',
        message:
            'Your saved connection is available from Home and Servers. Live node, VM and LXC views are coming next; no sample values are shown for this server.',
        icon: Icons.inventory_2_outlined,
      );
    }
    final controller = ref.read(companionProvider.notifier);
    if (scenario.showsInventory) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (scenario == DemoScenario.stale) ...[
            MessagePanel(
              title: 'Offline · last-known demo snapshot',
              message:
                  '${scenario.message} ${ref.watch(inventoryProvider)?.sampleTime ?? 'Sample timestamp unavailable'}.',
              icon: Icons.history,
              action: OutlinedButton(
                onPressed: () => controller.preview(DemoScenario.connected),
                child: const Text('Try connected preview'),
              ),
            ),
            const SizedBox(height: 20),
          ],
          child,
        ],
      );
    }
    final busy =
        scenario == DemoScenario.loading ||
        scenario == DemoScenario.tryingLocal;
    return MessagePanel(
      title: scenario.label,
      message: scenario.message,
      busy: busy,
      icon: switch (scenario) {
        DemoScenario.empty => Icons.inventory_2_outlined,
        DemoScenario.authenticationFailed => Icons.lock_outline,
        DemoScenario.permissionDenied => Icons.admin_panel_settings_outlined,
        DemoScenario.trustFailed => Icons.verified_user_outlined,
        DemoScenario.offline ||
        DemoScenario.primaryUnavailable => Icons.wifi_off,
        _ => Icons.refresh,
      },
      action: busy
          ? TextButton(
              onPressed: () => controller.preview(DemoScenario.connected),
              child: const Text('Back to connected preview'),
            )
          : Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                if (scenario == DemoScenario.primaryUnavailable &&
                    profile.localBackup != null)
                  FilledButton.icon(
                    onPressed: () => controller.tryLocalBackup(),
                    icon: const Icon(Icons.router_outlined),
                    label: const Text('Try local backup'),
                  )
                else
                  FilledButton(
                    onPressed: () => controller.preview(DemoScenario.connected),
                    child: Text(
                      scenario == DemoScenario.failed
                          ? 'Retry demo refresh'
                          : 'Try connected preview',
                    ),
                  ),
                if (scenario != DemoScenario.empty)
                  TextButton(
                    onPressed: () =>
                        context.go('/connections/edit/${profile.id}'),
                    child: const Text('Review addresses'),
                  ),
              ],
            ),
    );
  }
}
