import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/local_delivery_controller.dart';
import '../data/background_check_store.dart';
import 'package:proxmie/i18n/strings.g.dart';

class LocalDeliveryPanel extends ConsumerWidget {
  const LocalDeliveryPanel({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final delivery = ref.watch(localDeliveryProvider);
    final capabilities = ref.watch(platformCapabilitiesProvider);
    final liveState = ref.watch(liveConnectionProvider);
    final saved = liveState.saved;
    final controller = ref.read(localDeliveryProvider.notifier);
    final checkStatus = ref.watch(backgroundCheckReportProvider);
    final report = checkStatus.asData?.value;
    return CompanionPanel(
      title: 'System notifications',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(t.notifications.deliveryExplanation),
          const SizedBox(height: 12),
          Text(
            saved == null
                ? 'Connect and save a server to enable alerts.'
                : 'Server: ${saved.name}',
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(child: Text(t.notifications.systemAlerts)),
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
                : t.notifications.alertsOn,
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
              if (capabilities.periodicWorker && !delivery.permission)
                TextButton.icon(
                  onPressed: delivery.ready
                      ? controller.openSystemSettings
                      : null,
                  icon: const Icon(Icons.settings_outlined),
                  label: Text(t.notifications.androidSettings),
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
          if (capabilities.periodicWorker) ...[
            const SizedBox(height: 8),
            Text(
              checkStatus.hasError
                  ? t.notifications.checkStatusUnavailable
                  : report?.connectionId == saved?.id && report != null
                  ? t.notifications.lastCheck(
                      time: report.checkedAt
                          .toLocal()
                          .toString()
                          .split('.')
                          .first,
                      result: _checkResult(report.outcome),
                    )
                  : t.notifications.noChecks,
            ),
            const SizedBox(height: 8),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: [
                OutlinedButton.icon(
                  key: const Key('background-check-now'),
                  onPressed:
                      delivery.ready &&
                          !delivery.busy &&
                          delivery.preferences.backgroundEnabled
                      ? () async {
                          await controller.checkNow();
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              SnackBar(
                                content: Text(
                                  ref.read(localDeliveryProvider).problem ??
                                      t.notifications.checkRequested,
                                ),
                              ),
                            );
                          }
                        }
                      : null,
                  icon: const Icon(Icons.refresh),
                  label: Text(t.notifications.checkNow),
                ),
                TextButton(
                  onPressed: () =>
                      ref.invalidate(backgroundCheckReportProvider),
                  child: Text(t.notifications.refreshStatus),
                ),
              ],
            ),
          ],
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
    if (!delivery.permission && delivery.preferences.enabled) {
      return t.notifications.permissionBlocked;
    }
    if (capabilities.periodicWorker && !delivery.backgroundScheduled) {
      return t.notifications.schedulingUnavailable;
    }
    return capabilities.periodicWorker
        ? 'Status: Scheduled by Android'
        : 'Status: While Proxmie is running';
  }

  String _checkResult(BackgroundCheckOutcome outcome) => switch (outcome) {
    BackgroundCheckOutcome.checked => t.notifications.checkSucceeded,
    BackgroundCheckOutcome.partial => t.notifications.checkPartial,
    BackgroundCheckOutcome.signIn => t.notifications.checkSignIn,
    BackgroundCheckOutcome.unreachable => t.notifications.checkUnreachable,
    BackgroundCheckOutcome.settings => t.notifications.checkSettings,
    BackgroundCheckOutcome.failed => t.notifications.checkFailed,
  };
}
