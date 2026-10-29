import 'package:proxmie/features/widgets/presentation/lab_widget_bridge.dart';
import 'package:flutter/material.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/core/theme/theme_provider.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/appearance_surfaces.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/presentation/second_factor_monitor.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/application/local_delivery_controller.dart';
import 'package:proxmie/features/notifications/application/mac_background_monitor.dart';
import 'package:proxmie/features/notifications/presentation/notification_history_monitor.dart';
import 'package:proxmie/features/scripts/presentation/installer_recovery_monitor.dart';

class ProxmieApp extends ConsumerWidget {
  const ProxmieApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    ref.watch(macBackgroundMonitorProvider);
    ref.watch(notificationHistoryProvider);
    final router = ref.watch(appRouterProvider);
    final delivery = ref.watch(localDeliveryProvider);
    final connection = ref.watch(liveConnectionProvider);
    final history = ref.watch(notificationHistoryProvider);
    if (delivery.link != null && !connection.busy && history.ready) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        final route = ref.read(localDeliveryProvider.notifier).takeRoute();
        if (route != null) router.go(route);
      });
    }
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
    final appearance = ref.watch(appearanceProvider).preferences;
    final theme = MaterialTheme(
      textTheme,
      accent: appearance.accent,
      surfaceStyle: appearance.surfaceStyle,
      contrast: appearance.contrast,
      glassOpacity: appearance.glassOpacity,
      homeStyle: appearance.homeStyle,
    );

    return MaterialApp.router(
      title: 'Proxmie',
      debugShowCheckedModeBanner: false,
      theme: theme.light(),
      darkTheme: theme.dark(),
      highContrastTheme: theme.lightHighContrast(),
      highContrastDarkTheme: theme.darkHighContrast(),
      themeMode: themeMode,
      routerConfig: router,
      builder: (context, child) => AppearanceBackground(
        child: InstallerRecoveryMonitor(
          router: router,
          child: NotificationHistoryMonitor(
            child: LabWidgetBridge(
              child: SecondFactorMonitor(
                navigatorKey: ref.watch(appNavigatorKeyProvider),
                child: child!,
              ),
            ),
          ),
        ),
      ),
    );
  }
}
