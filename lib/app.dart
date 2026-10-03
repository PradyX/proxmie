import 'package:flutter/material.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/core/theme/theme_provider.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/presentation/second_factor_monitor.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/presentation/notification_history_monitor.dart';

class ProxmieApp extends ConsumerWidget {
  const ProxmieApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.watch(notificationHistoryProvider);
    final router = ref.watch(appRouterProvider);
    ref.listen(
      liveConnectionProvider.select((live) => (live.saved?.id, live.busy)),
      (_, connection) {
        if (connection.$1 != null &&
            !connection.$2 &&
            router.routeInformationProvider.value.uri.path == '/') {
          router.go('/home');
        }
      },
    );
    final themeMode = ref.watch(themeModeNotifierProvider);
    final textTheme = Theme.of(context).textTheme;
    final theme = MaterialTheme(textTheme);

    return MaterialApp.router(
      title: 'Proxmie',
      debugShowCheckedModeBanner: false,
      theme: theme.light(),
      darkTheme: theme.dark(),
      highContrastTheme: theme.lightHighContrast(),
      highContrastDarkTheme: theme.darkHighContrast(),
      themeMode: themeMode,
      routerConfig: router,
      builder: (context, child) => NotificationHistoryMonitor(
        child: SecondFactorMonitor(
          navigatorKey: ref.watch(appNavigatorKeyProvider),
          child: child!,
        ),
      ),
    );
  }
}
