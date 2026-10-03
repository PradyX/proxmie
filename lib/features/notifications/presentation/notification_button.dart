import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import '../application/notification_feed.dart';

class NotificationButton extends ConsumerWidget {
  const NotificationButton({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final count = ref.watch(
      notificationFeedProvider.select((feed) => feed.attention.length),
    );
    return IconButton(
      key: const Key('notifications-button'),
      tooltip: count == 0
          ? 'Notifications'
          : 'Notifications · $count ${count == 1 ? 'item needs' : 'items need'} attention',
      onPressed: () => context.go(AppRoutes.notifications),
      icon: Badge.count(
        count: count,
        isLabelVisible: count > 0,
        child: const Icon(Icons.notifications_outlined),
      ),
    );
  }
}
