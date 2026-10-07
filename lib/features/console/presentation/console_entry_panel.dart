import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/console_session.dart';

/// Offering the console from the guest's own screen. The console itself
/// re-checks the target, status and grant, so this stays a plain link.
class ConsoleEntryPanel extends ConsumerWidget {
  const ConsoleEntryPanel({
    super.key,
    required this.guest,
    required this.fresh,
  });
  final LiveGuest guest;
  final bool fresh;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (!ref.watch(platformCapabilitiesProvider).internalConsoles) {
      return const CompanionPanel(
        title: 'Consoles',
        child: Text('Internal consoles are unavailable on this platform.'),
      );
    }
    final running = guest.status == GuestStatus.running;
    return CompanionPanel(
      title: 'Consoles',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'A console is interactive control of this guest, not read-only monitoring. It needs VM.Console for this VM or LXC and a running guest.',
          ),
          const SizedBox(height: 8),
          Text(
            running
                ? 'This ${guest.kind.shortLabel} is running.'
                : 'This ${guest.kind.shortLabel} is not running. Start it first; opening a console never starts a guest.',
          ),
          const SizedBox(height: 14),
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              if (guest.kind == GuestKind.container)
                FilledButton.icon(
                  key: const Key('open-terminal'),
                  onPressed: guest.template || !running
                      ? null
                      : () => context.push('/guests/${guest.routeId}/console'),
                  icon: const Icon(Icons.terminal),
                  label: const Text('Open terminal'),
                ),
              if (guest.kind == GuestKind.vm)
                FilledButton.icon(
                  key: const Key('open-graphical-console'),
                  onPressed: guest.template || !running
                      ? null
                      : () =>
                            context.push('/guests/${guest.routeId}/graphical'),
                  icon: const Icon(Icons.desktop_windows_outlined),
                  label: const Text('Graphical console'),
                ),
            ],
          ),
          const SizedBox(height: 10),
          const Text(
            'A VM serial terminal is not offered yet: it needs serial hardware and a guest OS console configured first, and Proxmie has no verified way to detect that.',
          ),
          if (guest.template) ...[
            const SizedBox(height: 10),
            const Text('Templates have no console session.'),
          ],
          if (!fresh) ...[
            const SizedBox(height: 10),
            const Text(
              'Refresh the inventory before opening a console; the target, node and status are rechecked when you open it.',
            ),
          ],
          const SizedBox(height: 10),
          Text(
            ConsoleMode.terminal.blurb,
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
      ),
    );
  }
}
