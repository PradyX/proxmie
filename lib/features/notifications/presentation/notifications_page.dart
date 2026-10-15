import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/notification_feed.dart';
import '../domain/companion_notice.dart';
import '../application/notification_history_controller.dart';
import '../application/notification_observations.dart';
import '../domain/notification_history.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'notification_labels.dart';
import 'notification_timeline.dart';

class NotificationsPage extends ConsumerStatefulWidget {
  const NotificationsPage({super.key, this.showHistory = false});
  final bool showHistory;
  @override
  ConsumerState<NotificationsPage> createState() => _NotificationsPageState();
}

class _NotificationsPageState extends ConsumerState<NotificationsPage> {
  bool get history => widget.showHistory;

  bool showFilters = false;
  NoticeCategory? category;
  NoticeSeverity? severity;
  @override
  Widget build(BuildContext context) {
    final feed = ref.watch(notificationFeedProvider);
    final saved = ref.watch(liveConnectionProvider).saved;
    final store = ref.watch(notificationHistoryProvider);
    final events = store.ledger.events
        .where((e) => e.connectionId == saved?.id)
        .toList();
    final filteredEvents = events
        .where(
          (event) =>
              (category == null || event.code.category == category) &&
              (severity == null || event.code.severity == severity),
        )
        .toList();
    final backup = ref.watch(backupObserverProvider);
    final unread = events.where((e) => !e.read).length;
    bool matches(CompanionNotice n) =>
        (category == null || n.category == category) &&
        (severity == null || n.severity == severity);
    final attention = feed.attention.where(matches).toList();
    final updates = feed.updates.where(matches).toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/home'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('Home'),
          ),
        ),
        Padding(
          padding: const EdgeInsets.only(bottom: 20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(
                      'Notifications',
                      style:
                          MediaQuery.sizeOf(context).width < 400 &&
                              MediaQuery.textScalerOf(context).scale(16) > 24
                          ? Theme.of(context).textTheme.titleMedium
                          : Theme.of(context).textTheme.headlineMedium,
                    ),
                  ),
                  if (saved != null) ...[
                    const SizedBox(width: 12),
                    IconButton(
                      tooltip: 'Alert preferences',
                      onPressed: () => context.go('/settings/notifications'),
                      icon: const Icon(Icons.tune),
                    ),
                  ],
                ],
              ),
              const SizedBox(height: 8),
              Text(
                feed.serverName == null
                    ? 'A place for updates from your lab.'
                    : 'Updates from ${feed.serverName}.',
                style: Theme.of(context).textTheme.bodyLarge?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
        if (saved != null) ...[
          Wrap(
            spacing: 20,
            children: [
              _ViewTab(
                key: const Key('notification-view-current'),
                label: 'Current attention',
                count: feed.attention.length,
                selected: !history,
                onPressed: () => context.go('/home/notifications'),
              ),
              _ViewTab(
                key: const Key('notification-view-history'),
                label: 'History${unread == 0 ? '' : ' · $unread'}',
                tooltip: '$unread unread history events',
                selected: history,
                onPressed: () => context.go('/home/notifications?view=history'),
              ),
            ],
          ),
          const Divider(height: 1),
          const SizedBox(height: 12),
          LayoutBuilder(
            builder: (context, constraints) {
              final compact =
                  constraints.maxWidth < 500 ||
                  MediaQuery.textScalerOf(context).scale(14) > 21;
              final markRead = store.ready && unread > 0
                  ? () => ref
                        .read(notificationHistoryProvider.notifier)
                        .markRead(saved.id)
                  : null;
              return Wrap(
                spacing: 12,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  if (history)
                    Text(
                      '$unread unread',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  Semantics(
                    expanded: showFilters,
                    child: TextButton.icon(
                      key: const Key('notification-filters'),
                      onPressed: () =>
                          setState(() => showFilters = !showFilters),
                      icon: const Icon(Icons.filter_list, size: 18),
                      label: Text(
                        category != null || severity != null
                            ? 'Filters · active'
                            : 'Filters',
                      ),
                    ),
                  ),
                  if (history)
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        if (compact)
                          IconButton(
                            tooltip: 'Mark all read',
                            onPressed: markRead,
                            icon: const Icon(Icons.done_all),
                          )
                        else
                          Tooltip(
                            message: 'Mark all read',
                            child: TextButton.icon(
                              onPressed: markRead,
                              icon: const Icon(Icons.done_all, size: 18),
                              label: const Text('Mark all read'),
                            ),
                          ),
                        IconButton(
                          tooltip: 'Clear history',
                          onPressed: store.ready && events.isNotEmpty
                              ? () => _clear(context, saved.id, saved.name)
                              : null,
                          icon: const Icon(Icons.delete_outline),
                        ),
                      ],
                    ),
                ],
              );
            },
          ),
          if (showFilters) ...[
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                ChoiceChip(
                  label: const Text('All categories'),
                  selected: category == null,
                  onSelected: (_) => setState(() => category = null),
                ),
                for (final value in NoticeCategory.values)
                  ChoiceChip(
                    label: Text(categoryLabel(value)),
                    selected: category == value,
                    onSelected: (_) => setState(() => category = value),
                  ),
              ],
            ),
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                ChoiceChip(
                  label: const Text('All severities'),
                  selected: severity == null,
                  onSelected: (_) => setState(() => severity = null),
                ),
                for (final value in NoticeSeverity.values)
                  ChoiceChip(
                    label: Text(severityLabel(value)),
                    selected: severity == value,
                    onSelected: (_) => setState(() => severity = value),
                  ),
              ],
            ),
          ],
          const SizedBox(height: 16),
        ],
        if (saved != null && !history) ...[
          MessagePanel(
            title: 'Backup observation',
            message: backup.connectionId != saved.id || backup.checkedAt == null
                ? 'Waiting for a visible, verified resource read. Backup history coverage is unknown.'
                : backup.failure != null
                ? backup.failure!.message
                : !backup.fresh
                ? 'Backup reads are paused or last-known. Coverage is unknown until monitoring resumes.'
                : '${backup.tasks.length} visible tasks · ${backup.coverage.where((c) => c.complete).length} nodes with fully read audited task windows. Other coverage is unknown. Multi-VM jobs do not verify every guest.',
            icon: Icons.backup_outlined,
          ),
          const SizedBox(height: 16),
        ],
        if (history && saved != null && store.failure)
          MessagePanel(
            title: 'History is unavailable.',
            message: store.failureMessage,
            icon: Icons.lock_outline,
            action: OutlinedButton(
              onPressed: ref.read(notificationHistoryProvider.notifier).restore,
              child: const Text('Retry history'),
            ),
          ),
        if (history && saved != null) ...[
          if (!store.ready && !store.failure)
            const Text('Loading saved notification history…')
          else if (!store.failure && filteredEvents.isEmpty)
            MessagePanel(
              title: events.isEmpty
                  ? 'A fresh start for your lab’s story.'
                  : 'No events match these filters.',
              message: events.isEmpty
                  ? 'New changes will appear here. Initial resource reads establish a quiet baseline; existing power actions are imported as read history.'
                  : 'Try another category or severity.',
              icon: Icons.history,
            )
          else if (!store.failure)
            NotificationTimeline(
              events: filteredEvents,
              now: ref.read(notificationClockProvider)(),
              enabled: store.ready,
            ),
        ] else if (feed.serverName == null && feed.attention.isEmpty)
          MessagePanel(
            title: 'Your lab’s updates will appear here.',
            message:
                'Connect your server to follow its connection, resources and Proxmie power actions.',
            icon: Icons.notifications_none,
            action: OutlinedButton(
              onPressed: () => context.go('/connections/new'),
              child: const Text('Connect your server'),
            ),
          )
        else ...[
          if (attention.isEmpty)
            MessagePanel(
              title: feed.attention.isEmpty
                  ? 'Nothing needs your attention right now.'
                  : 'No current issues match these filters.',
              message: feed.attention.isEmpty
                  ? 'No current warnings in the information available to Proxmie.'
                  : '${feed.attention.length} current issues still need attention. Choose All categories and All severities to see them.',
              icon: Icons.check_circle_outline,
            )
          else ...[
            Text(
              'Needs attention',
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 16),
            for (final notice in attention) _NoticeCard(notice),
          ],
          if (updates.isNotEmpty) ...[
            const SizedBox(height: 28),
            Text(
              'Updates & activity',
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 8),
            const Text(
              'Current connection updates and saved Proxmie power actions. This is not the server’s complete event history.',
            ),
            const SizedBox(height: 16),
            for (final notice in updates) _NoticeCard(notice),
          ],
          if (feed.loadingJournal) ...[
            const SizedBox(height: 20),
            const Text('Loading saved power-action history…'),
          ],
        ],
        if (saved != null) ...[
          const SizedBox(height: 16),
          ExpansionTile(
            tilePadding: EdgeInsets.zero,
            shape: const Border(),
            collapsedShape: const Border(),
            title: Text(
              history
                  ? 'Observed on this device · history can have gaps'
                  : 'About notifications',
              style: Theme.of(context).textTheme.bodySmall,
            ),
            childrenPadding: const EdgeInsets.only(bottom: 16),
            children: [
              Text(t.notifications.bellExplanation),
              const SizedBox(height: 12),
              Text(t.notifications.historyExplanation),
            ],
          ),
        ],
      ],
    );
  }

  Future<void> _clear(BuildContext context, String id, String name) async {
    final approved = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('Clear history for $name?'),
        content: const Text(
          'Remove local notification events. Current issues, alert preferences and power-operation records remain. Old events will not be imported again.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Keep history'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Clear history'),
          ),
        ],
      ),
    );
    if (approved == true && mounted) {
      await ref.read(notificationHistoryProvider.notifier).clearHistory(id);
    }
  }
}

class _ViewTab extends StatelessWidget {
  const _ViewTab({
    super.key,
    required this.label,
    required this.selected,
    required this.onPressed,
    this.count,
    this.tooltip,
  });
  final String label;
  final int? count;
  final String? tooltip;
  final bool selected;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final button = Semantics(
      selected: selected,
      child: DecoratedBox(
        decoration: BoxDecoration(
          border: Border(
            bottom: BorderSide(
              color: selected ? colors.primary : Colors.transparent,
              width: 2,
            ),
          ),
        ),
        child: TextButton(
          onPressed: onPressed,
          style: TextButton.styleFrom(
            foregroundColor: selected
                ? colors.primary
                : colors.onSurfaceVariant,
            shape: const RoundedRectangleBorder(),
          ),
          child: Text(
            '$label${count == null || count == 0 ? '' : ' · $count'}',
          ),
        ),
      ),
    );
    return tooltip == null ? button : Tooltip(message: tooltip!, child: button);
  }
}

class _NoticeCard extends StatelessWidget {
  const _NoticeCard(this.notice);
  final CompanionNotice notice;
  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final icon = switch (notice.tone) {
      NoticeTone.attention => Icons.warning_amber_rounded,
      NoticeTone.success => Icons.check_circle_outline,
      NoticeTone.information => Icons.info_outline,
    };
    return Padding(
      key: ValueKey('notice-${notice.id}'),
      padding: const EdgeInsets.only(bottom: 16),
      child: CompanionPanel(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(
                  icon,
                  color: notice.tone == NoticeTone.attention
                      ? colors.error
                      : colors.primary,
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Text(
                    notice.title,
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                ),
              ],
            ),
            if (notice.detail != null) ...[
              const SizedBox(height: 12),
              Text(notice.detail!),
            ],
            const SizedBox(height: 12),
            Text(notice.message),
            if (notice.checkedAt != null) ...[
              const SizedBox(height: 12),
              Text(
                'Recorded ${notice.checkedAt!.toLocal().toString().split('.').first}',
                style: Theme.of(
                  context,
                ).textTheme.bodySmall?.copyWith(color: colors.onSurfaceVariant),
              ),
            ],
            const SizedBox(height: 16),
            OutlinedButton(
              onPressed: () => context.go(notice.route),
              child: Text(notice.actionLabel),
            ),
          ],
        ),
      ),
    );
  }
}
