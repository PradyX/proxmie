import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'health_preferences_panel.dart';
import 'local_delivery_panel.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/notification_history_controller.dart';
import '../application/notification_observations.dart';
import '../domain/notification_history.dart';
import 'notification_labels.dart';
import 'package:proxmie/i18n/strings.g.dart';

class NotificationPreferencesPage extends ConsumerWidget {
  const NotificationPreferencesPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final saved = ref.watch(liveConnectionProvider).saved;
    final history = ref.watch(notificationHistoryProvider);
    final prefs =
        history.ledger.preferences[saved?.id] ?? const AlertPreferences();
    final controller = ref.read(notificationHistoryProvider.notifier);
    final now = ref.read(notificationClockProvider)();
    final enabled = saved != null && history.ready;
    Future<void> set(AlertPreferences next) async {
      if (saved == null) return;
      if (!await controller.preferences(saved.id, next) && context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'The preference could not be verified in secure storage. Retry loading history.',
            ),
          ),
        );
      }
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/home/notifications'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('Notifications'),
          ),
        ),
        Padding(
          padding: const EdgeInsets.only(bottom: 28),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'A quieter companion.',
                style:
                    MediaQuery.sizeOf(context).width < 400 &&
                        MediaQuery.textScalerOf(context).scale(16) > 24
                    ? Theme.of(context).textTheme.titleLarge
                    : Theme.of(context).textTheme.headlineMedium,
              ),
              const SizedBox(height: 8),
              Text(
                'Keep the history. Choose what deserves an alert.',
                style: Theme.of(context).textTheme.bodyLarge?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
        const LocalDeliveryPanel(),
        const SizedBox(height: 24),
        if (saved == null)
          const MessagePanel(
            title: 'Connect your server first.',
            message:
                'Alert preferences belong to the saved server on this device.',
            icon: Icons.hub_outlined,
          )
        else ...[
          Text(
            'Preferences for ${saved.name}',
            style: Theme.of(context).textTheme.titleMedium,
          ),
          const SizedBox(height: 16),
          if (history.failure)
            MessagePanel(
              title: 'History needs attention.',
              message: history.failureMessage,
              icon: Icons.lock_outline,
              action: OutlinedButton(
                onPressed: controller.restore,
                child: const Text('Retry history'),
              ),
            ),
          MessagePanel(
            title: t.notifications.historyTitle,
            message: t.notifications.historyPreferencesExplanation,
            icon: Icons.notifications_outlined,
          ),
          const SizedBox(height: 24),
          CompanionPanel(
            title: 'Categories and severity',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final c in NoticeCategory.values)
                  _PreferenceSwitch(
                    title: categoryLabel(c),
                    subtitle: 'Keep history even when alerts are muted.',
                    value: !prefs.muted.contains(c),
                    onChanged: enabled
                        ? (on) => set(
                            prefs.copyWith(
                              muted: on
                                  ? ({...prefs.muted}..remove(c))
                                  : {...prefs.muted, c},
                            ),
                          )
                        : null,
                  ),
                const SizedBox(height: 16),
                _PreferenceSwitch(
                  title: t.notifications.backupResults,
                  subtitle: t.notifications.backupResultsHint,
                  value: prefs.backupResults,
                  onChanged: enabled
                      ? (on) => set(prefs.copyWith(backupResults: on))
                      : null,
                ),
                const SizedBox(height: 16),
                const Text('Minimum alert severity'),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (final s in NoticeSeverity.values)
                      ChoiceChip(
                        label: Text(severityLabel(s)),
                        selected: prefs.minimum == s,
                        onSelected: enabled
                            ? (_) => set(prefs.copyWith(minimum: s))
                            : null,
                      ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 24),
          HealthPreferencesPanel(
            policy: prefs.health,
            inventory:
                ref.watch(liveInventoryProvider).snapshot?.connectionId ==
                    saved.id
                ? ref.watch(liveInventoryProvider).snapshot
                : null,
            onChanged: enabled ? (p) => set(prefs.copyWith(health: p)) : null,
          ),
          const SizedBox(height: 24),
          CompanionPanel(
            title: 'Take a break',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  prefs.snoozedUntil?.isAfter(now) == true
                      ? 'Snoozed until ${localTime(prefs.snoozedUntil!)}'
                      : 'Alerts are not snoozed.',
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  children: [
                    OutlinedButton(
                      onPressed: enabled
                          ? () => set(
                              prefs.copyWith(
                                snoozedUntil: ref
                                    .read(notificationClockProvider)()
                                    .add(const Duration(minutes: 15)),
                              ),
                            )
                          : null,
                      child: const Text('Snooze 15 minutes'),
                    ),
                    OutlinedButton(
                      onPressed: enabled
                          ? () => set(
                              prefs.copyWith(
                                snoozedUntil: ref
                                    .read(notificationClockProvider)()
                                    .add(const Duration(hours: 1)),
                              ),
                            )
                          : null,
                      child: const Text('Snooze 1 hour'),
                    ),
                    TextButton(
                      onPressed: enabled && prefs.snoozedUntil != null
                          ? () => set(prefs.copyWith(clearSnooze: true))
                          : null,
                      child: const Text('End snooze'),
                    ),
                  ],
                ),
                const SizedBox(height: 20),
                Text(
                  prefs.maintenanceUntil?.isAfter(now) == true
                      ? 'Maintenance until ${localTime(prefs.maintenanceUntil!)}'
                      : 'No maintenance window.',
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  children: [
                    OutlinedButton(
                      onPressed: enabled
                          ? () => set(
                              prefs.copyWith(
                                maintenanceUntil: ref
                                    .read(notificationClockProvider)()
                                    .add(const Duration(hours: 1)),
                              ),
                            )
                          : null,
                      child: const Text('Maintenance for 1 hour'),
                    ),
                    TextButton(
                      onPressed: enabled && prefs.maintenanceUntil != null
                          ? () => set(prefs.copyWith(clearMaintenance: true))
                          : null,
                      child: const Text('End maintenance'),
                    ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 24),
          CompanionPanel(
            title: 'Quiet hours',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _PreferenceSwitch(
                  title: 'Use quiet hours',
                  subtitle:
                      'Use this device’s local time, including overnight ranges.',
                  value: prefs.quietHours,
                  onChanged: enabled
                      ? (v) => set(prefs.copyWith(quietHours: v))
                      : null,
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  children: [
                    for (final start in [true, false])
                      OutlinedButton(
                        onPressed: enabled
                            ? () async {
                                final minutes = start
                                    ? prefs.quietStart
                                    : prefs.quietEnd;
                                final time = await showTimePicker(
                                  context: context,
                                  initialTime: TimeOfDay(
                                    hour: minutes ~/ 60,
                                    minute: minutes % 60,
                                  ),
                                );
                                if (time == null || !context.mounted) return;
                                final selected = time.hour * 60 + time.minute;
                                if (selected ==
                                    (start
                                        ? prefs.quietEnd
                                        : prefs.quietStart)) {
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    const SnackBar(
                                      content: Text(
                                        'Choose different start and end times.',
                                      ),
                                    ),
                                  );
                                  return;
                                }
                                await set(
                                  prefs.copyWith(
                                    quietStart: start ? selected : null,
                                    quietEnd: start ? null : selected,
                                  ),
                                );
                              }
                            : null,
                        child: Text(
                          '${start ? 'From' : 'Until'} ${TimeOfDay(hour: (start ? prefs.quietStart : prefs.quietEnd) ~/ 60, minute: (start ? prefs.quietStart : prefs.quietEnd) % 60).format(context)}',
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 16),
                _PreferenceSwitch(
                  title: 'Let critical alerts interrupt breaks',
                  subtitle:
                      'Bypass snooze, maintenance and quiet hours. Muted categories still stay muted.',
                  value: prefs.criticalBypass,
                  onChanged: enabled
                      ? (v) => set(prefs.copyWith(criticalBypass: v))
                      : null,
                ),
              ],
            ),
          ),
          const SizedBox(height: 24),
          CompanionPanel(
            title: 'History retention',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Keep up to 200 events on this device. Shortening retention removes older notification events; power-operation records remain separate.',
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (final days in [7, 30, 90])
                      ChoiceChip(
                        label: Text('$days days'),
                        selected: prefs.retentionDays == days,
                        onSelected: enabled
                            ? (_) => set(prefs.copyWith(retentionDays: days))
                            : null,
                      ),
                  ],
                ),
              ],
            ),
          ),
        ],
      ],
    );
  }
}

class _PreferenceSwitch extends StatelessWidget {
  const _PreferenceSwitch({
    required this.title,
    required this.subtitle,
    required this.value,
    required this.onChanged,
  });
  final String title, subtitle;
  final bool value;
  final ValueChanged<bool>? onChanged;
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      if (constraints.maxWidth >= 300 &&
          (constraints.maxWidth >= 480 ||
              MediaQuery.textScalerOf(context).scale(16) <= 24)) {
        return SwitchListTile(
          contentPadding: EdgeInsets.zero,
          title: Text(title),
          subtitle: Text(subtitle),
          value: value,
          onChanged: onChanged,
        );
      }
      return MergeSemantics(
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 8),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(title, style: Theme.of(context).textTheme.titleMedium),
              const SizedBox(height: 8),
              Text(
                subtitle,
                style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              Align(
                alignment: Alignment.centerRight,
                child: Switch(value: value, onChanged: onChanged),
              ),
            ],
          ),
        ),
      );
    },
  );
}
