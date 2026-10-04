import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/notification_feed.dart';
import '../domain/companion_notice.dart';
import '../application/notification_history_controller.dart';
import '../domain/notification_history.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';

class NotificationsPage extends ConsumerStatefulWidget {
  const NotificationsPage({super.key});
  @override
  ConsumerState<NotificationsPage> createState() => _NotificationsPageState();
}

class _NotificationsPageState extends ConsumerState<NotificationsPage> {
  bool history = false;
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
          padding: const EdgeInsets.only(bottom: 28),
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
                    : 'Connection, resource, backup and power-action updates for ${feed.serverName}.',
                style: Theme.of(context).textTheme.bodyLarge?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
        if (saved != null) ...[
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              ChoiceChip(
                label: const Text('Current attention'),
                selected: !history,
                onSelected: (_) => setState(() => history = false),
              ),
              ChoiceChip(
                label: Text('History${unread == 0 ? '' : ' · $unread'}'),
                tooltip: '$unread unread history events',
                selected: history,
                onSelected: (_) => setState(() => history = true),
              ),
            ],
          ),
          if (unread > 0) ...[
            const SizedBox(height: 12),
            Text('$unread unread history ${unread == 1 ? 'event' : 'events'}'),
          ],
          const SizedBox(height: 20),
          const Text(
            'The bell counts current issues. Reading or removing history does not resolve a current issue. Filters only change this list.',
          ),
          const SizedBox(height: 20),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              ChoiceChip(
                label: const Text('All categories'),
                selected: category == null,
                onSelected: (_) => setState(() => category = null),
              ),
              for (final c in NoticeCategory.values)
                ChoiceChip(
                  label: Text(categoryLabel(c)),
                  selected: category == c,
                  onSelected: (_) => setState(() => category = c),
                ),
            ],
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              ChoiceChip(
                label: const Text('All severities'),
                selected: severity == null,
                onSelected: (_) => setState(() => severity = null),
              ),
              for (final s in NoticeSeverity.values)
                ChoiceChip(
                  label: Text(severityLabel(s)),
                  selected: severity == s,
                  onSelected: (_) => setState(() => severity = s),
                ),
            ],
          ),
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
          const Text(
            'Events observed by this device while Proxmie is open. This is not a complete server event log.',
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              OutlinedButton(
                onPressed: store.ready && unread > 0
                    ? () => ref
                          .read(notificationHistoryProvider.notifier)
                          .markRead(saved.id)
                    : null,
                child: const Text('Mark history read'),
              ),
              TextButton(
                onPressed: store.ready && events.isNotEmpty
                    ? () => _clear(context, saved.id, saved.name)
                    : null,
                child: const Text('Clear history'),
              ),
            ],
          ),
          const SizedBox(height: 16),
          if (!store.ready && !store.failure)
            const Text('Loading saved notification history…')
          else if (events
              .where(
                (e) =>
                    (category == null || e.code.category == category) &&
                    (severity == null || e.code.severity == severity),
              )
              .isEmpty)
            MessagePanel(
              title: events.isEmpty
                  ? 'A fresh start for your lab’s story.'
                  : 'No events match these filters.',
              message: events.isEmpty
                  ? 'New changes will appear here. Initial resource reads establish a quiet baseline; existing power actions are imported as read history.'
                  : 'Try another category or severity.',
              icon: Icons.history,
            )
          else
            for (final e in events.where(
              (e) =>
                  (category == null || e.code.category == category) &&
                  (severity == null || e.code.severity == severity),
            ))
              _HistoryCard(e, enabled: store.ready),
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

String categoryLabel(NoticeCategory c) => switch (c) {
  NoticeCategory.connection => 'Connection',
  NoticeCategory.resources => 'Resources',
  NoticeCategory.operations => 'Power actions',
  NoticeCategory.backups => 'Backups',
};
String severityLabel(NoticeSeverity s) => switch (s) {
  NoticeSeverity.information => 'Information',
  NoticeSeverity.warning => 'Warning',
  NoticeSeverity.critical => 'Critical',
};
String localTime(DateTime d) => d.toLocal().toString().split('.').first;

class _HistoryCard extends ConsumerWidget {
  const _HistoryCard(this.event, {required this.enabled});
  final NoticeEvent event;
  final bool enabled;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Padding(
    key: ValueKey('event-${event.id}'),
    padding: const EdgeInsets.only(bottom: 16),
    child: CompanionPanel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            event.code.title,
            style: Theme.of(context).textTheme.titleMedium,
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 12,
            runSpacing: 8,
            children: [
              Text(categoryLabel(event.code.category)),
              Text(severityLabel(event.code.severity)),
              if (!event.read) const Text('Unread'),
            ],
          ),
          if (event.scope.detail != null) ...[
            const SizedBox(height: 10),
            Text(event.scope.detail!),
          ],
          const SizedBox(height: 12),
          Text(event.code.message),
          const SizedBox(height: 12),
          Text(switch (event.evidence) {
            EventEvidence.appObservation => 'Change between app observations',
            EventEvidence.inventoryObservation =>
              'Change between server inventory reads',
            EventEvidence.taskResult => 'Confirmed task result',
            EventEvidence.userReview => 'Explicit user review',
            EventEvidence.backupTask => 'External backup task observation',
          }),
          Text('Observed ${localTime(event.observedAt)}'),
          if (event.occurredAt != null)
            Text('Task state recorded ${localTime(event.occurredAt!)}'),
          if (event.gap)
            const Padding(
              padding: EdgeInsets.only(top: 8),
              child: Text(
                'Monitoring gap: changes between observations may have been missed.',
              ),
            ),
          const SizedBox(height: 8),
          Text(switch (event.decision) {
            AlertDecision.allowed => 'Allowed by alert preferences',
            AlertDecision.baseline => 'Existing record · quietly imported',
            AlertDecision.categoryMuted => 'Category muted when observed',
            AlertDecision.belowSeverity => 'Below selected alert severity',
            AlertDecision.snoozed => 'Alerts snoozed when observed',
            AlertDecision.quietHours => 'Observed during quiet hours',
            AlertDecision.maintenance => 'Observed during maintenance',
            AlertDecision.cooldown => 'Repeat alert held during cooldown',
          }),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              OutlinedButton(
                onPressed: () => context.go(event.scope.route(event.code)),
                child: Text(switch (event.code.category) {
                  NoticeCategory.connection => 'View server',
                  NoticeCategory.resources =>
                    event.scope.storage != null
                        ? 'View storage'
                        : event.scope.guestRoute != null
                        ? 'View VM/LXC'
                        : event.scope.node != null
                        ? 'View node'
                        : 'View overview',
                  NoticeCategory.operations => 'View activity',
                  NoticeCategory.backups =>
                    event.scope.guestRoute != null
                        ? 'View VM/LXC'
                        : 'View storage & backups',
                }),
              ),
              if (event.scope.guestRoute != null)
                OutlinedButton(
                  onPressed: () => context.go(event.scope.guestRoute!),
                  child: Text('View ${event.scope.guestLabel}'),
                ),
              TextButton(
                onPressed: enabled
                    ? () => ref
                          .read(notificationHistoryProvider.notifier)
                          .dismiss(event.id)
                    : null,
                child: const Text('Remove from history'),
              ),
            ],
          ),
        ],
      ),
    ),
  );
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
