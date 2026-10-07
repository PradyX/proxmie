import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/local_delivery_controller.dart';

class LocalDeliveryPanel extends ConsumerWidget {
  const LocalDeliveryPanel({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final delivery = ref.watch(localDeliveryProvider);
    final capabilities = ref.watch(platformCapabilitiesProvider);
    final liveState = ref.watch(liveConnectionProvider);
    final saved = liveState.saved;
    final controller = ref.read(localDeliveryProvider.notifier);
    return CompanionPanel(
      title: 'System notifications',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'Choose whether new events from this server appear as system alerts while Proxmie is visible. Existing history is never replayed. Server names, addresses and resource details stay inside the app.',
          ),
          const SizedBox(height: 12),
          Text(
            saved == null
                ? 'Connect and save a server to enable alerts.'
                : 'Server: ${saved.name}',
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              const Expanded(
                child: Text('System alerts while the app is visible'),
              ),
              Switch(
                key: const Key('system-alerts-switch'),
                value: delivery.preferences.enabled,
                onChanged:
                    delivery.ready &&
                        delivery.supported &&
                        (delivery.preferences.enabled ||
                            (!delivery.busy && saved?.autoConnect == true))
                    ? controller.setEnabled
                    : null,
              ),
            ],
          ),
          Text(
            !delivery.supported
                ? 'Unavailable on this platform.'
                : !delivery.ready
                ? 'System alert settings are unavailable.'
                : delivery.busy
                ? 'Saving your choice…'
                : !delivery.preferences.enabled
                ? 'Off. Your inbox still works.'
                : !delivery.permission
                ? 'Permission denied or disabled by the OS. Events stay in your inbox.'
                : 'On for new foreground events. Quiet hours, severity and category rules below still apply.',
          ),
          if (delivery.problem != null) ...[
            const SizedBox(height: 8),
            Text(delivery.problem!),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 12,
            runSpacing: 8,
            children: [
              if (!delivery.ready && delivery.problem != null)
                OutlinedButton(
                  onPressed: delivery.busy ? null : controller.retryRestore,
                  child: const Text('Retry system alert settings'),
                ),
              if (delivery.ready && delivery.problem != null)
                OutlinedButton(
                  onPressed: delivery.busy
                      ? null
                      : () => controller.setEnabled(false),
                  child: const Text('Save Off'),
                ),
              OutlinedButton.icon(
                onPressed:
                    delivery.ready && delivery.supported && !delivery.busy
                    ? controller.preview
                    : null,
                icon: const Icon(Icons.notifications_outlined),
                label: const Text('Send local preview'),
              ),
              TextButton(
                onPressed: delivery.ready && delivery.supported
                    ? controller.refreshPermission
                    : null,
                child: const Text('Check OS permission'),
              ),
            ],
          ),
          const Text(
            'The preview asks for notification permission when needed. It sends a local test only and does not contact Proxmox or turn monitoring on.',
          ),
          const SizedBox(height: 24),
          Row(
            children: [
              Expanded(
                child: Text(
                  capabilities.whileRunningMonitor
                      ? 'Monitoring while Proxmie is running'
                      : 'Background monitoring',
                ),
              ),
              Switch(
                key: const Key('background-monitoring-switch'),
                value: delivery.preferences.backgroundEnabled,
                onChanged:
                    delivery.ready &&
                        capabilities.backgroundReads &&
                        !delivery.busy &&
                        (delivery.preferences.backgroundEnabled ||
                            saved?.autoConnect == true)
                    ? controller.setBackgroundEnabled
                    : null,
              ),
            ],
          ),
          if (capabilities.backgroundReads &&
              delivery.preferences.backgroundEnabled) ...[
            const SizedBox(height: 12),
            const Text('Check interval:'),
            Wrap(
              spacing: 8,
              children: [15, 30, 60].map((minutes) {
                final selected =
                    delivery.preferences.backgroundIntervalMinutes == minutes;
                return ChoiceChip(
                  label: Text('$minutes min'),
                  selected: selected,
                  onSelected: delivery.busy || !capabilities.backgroundReads
                      ? null
                      : (s) {
                          if (s) controller.setBackgroundInterval(minutes);
                        },
                );
              }).toList(),
            ),
          ],
          const SizedBox(height: 8),
          Text(_getBackgroundStatus(delivery, liveState, capabilities)),
          const SizedBox(height: 8),
          Text(
            !capabilities.backgroundReads
                ? 'Background monitoring is unavailable on this platform. Foreground monitoring and your inbox remain available.'
                : capabilities.periodicWorker
                ? 'Android schedules checks through WorkManager; battery limits affect timing. Open the app if sign-in needs a second factor.'
                : 'Checks run only while Proxmie is running. Quitting the app stops checks. Open the app if sign-in needs a second factor.',
          ),
        ],
      ),
    );
  }

  String _getBackgroundStatus(
    LocalDeliveryState delivery,
    LiveConnectionState liveState,
    PlatformCapabilities capabilities,
  ) {
    if (!capabilities.backgroundReads) return 'Status: Unavailable';
    if (!delivery.preferences.backgroundEnabled) return 'Status: Off';
    if (liveState.saved == null || !liveState.saved!.autoConnect) {
      return 'Status: Sign-in needed';
    }
    if (liveState.failure?.problem == ConnectionProblem.authentication) {
      return 'Status: Sign-in needed';
    }
    return capabilities.periodicWorker
        ? 'Status: Scheduled by Android'
        : 'Status: While Proxmie is running';
  }
}
