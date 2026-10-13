import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import '../application/notification_feed.dart';
import '../application/notification_history_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/i18n/strings.g.dart';

class NotificationButton extends ConsumerWidget {
  const NotificationButton({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final attention = ref.watch(
      notificationFeedProvider.select((feed) => feed.attention.length),
    );
    final owner = ref.watch(
      liveConnectionProvider.select((live) => live.saved?.id),
    );
    final unread = ref.watch(
      notificationHistoryProvider.select(
        (history) => history.ledger.events
            .where((e) => e.connectionId == owner && !e.read)
            .length,
      ),
    );
    final count = attention > 0 ? attention : unread;
    return IconButton(
      key: const Key('notifications-button'),
      tooltip: attention == 0 && unread > 0
          ? t.notifications.unreadTooltip(count: unread)
          : count == 0
          ? 'Notifications'
          : 'Notifications · $count ${count == 1 ? 'item needs' : 'items need'} attention',
      onPressed: () => context.go(
        attention == 0 && unread > 0
            ? '${AppRoutes.notifications}?view=history'
            : AppRoutes.notifications,
      ),
      icon: Badge.count(
        count: count,
        isLabelVisible: count > 0,
        child: const Icon(Icons.notifications_outlined),
      ),
    );
  }
}
