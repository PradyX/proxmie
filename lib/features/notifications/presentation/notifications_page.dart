import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/notification_feed.dart';
import '../domain/companion_notice.dart';

class NotificationsPage extends ConsumerWidget {
  const NotificationsPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final feed = ref.watch(notificationFeedProvider);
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
              Text(
                'Notifications',
                style:
                    MediaQuery.sizeOf(context).width < 400 &&
                        MediaQuery.textScalerOf(context).scale(16) > 24
                    ? Theme.of(context).textTheme.titleLarge
                    : Theme.of(context).textTheme.headlineMedium,
              ),
              const SizedBox(height: 8),
              Text(
                feed.serverName == null
                    ? 'A place for updates from your lab.'
                    : 'Connection, resource and power-action updates for ${feed.serverName}.',
                style: Theme.of(context).textTheme.bodyLarge?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
        if (feed.serverName == null && feed.attention.isEmpty)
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
          if (feed.attention.isEmpty)
            const MessagePanel(
              title: 'Nothing needs your attention right now.',
              message:
                  'No current warnings in the information available to Proxmie.',
              icon: Icons.check_circle_outline,
            )
          else ...[
            Text(
              'Needs attention',
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 16),
            for (final notice in feed.attention) _NoticeCard(notice),
          ],
          if (feed.updates.isNotEmpty) ...[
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
            for (final notice in feed.updates) _NoticeCard(notice),
          ],
          if (feed.loadingJournal) ...[
            const SizedBox(height: 20),
            const Text('Loading saved power-action history…'),
          ],
        ],
      ],
    );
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
