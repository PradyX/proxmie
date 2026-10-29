import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/home_style_theme.dart';
import 'package:proxmie/features/inventory/presentation/resource_monitor.dart';
import 'package:proxmie/features/notifications/presentation/notification_button.dart';
import 'package:flutter/material.dart';
import 'package:proxmie/core/theme/appearance_surfaces.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/shared/widgets/proxmie_logo.dart';
import 'companion_controller.dart';
import 'connection_status_button.dart';
import 'package:proxmie/features/operations/presentation/operation_monitor.dart';

class CompanionShell extends ConsumerWidget {
  const CompanionShell({
    super.key,
    required this.location,
    required this.child,
  });
  final String location;
  final Widget child;
  static const _items = [
    (
      path: '/home',
      label: 'Home',
      icon: Icons.home_outlined,
      selected: Icons.home_rounded,
    ),
    (
      path: '/guests',
      label: 'VMs & LXCs',
      icon: Icons.widgets_outlined,
      selected: Icons.widgets_rounded,
    ),
    (
      path: '/nodes',
      label: 'Nodes',
      icon: Icons.dns_outlined,
      selected: Icons.dns_rounded,
    ),
    (
      path: '/scripts',
      label: 'Scripts',
      icon: Icons.apps_outlined,
      selected: Icons.apps_rounded,
    ),
    (
      path: '/connections',
      label: 'Servers',
      icon: Icons.hub_outlined,
      selected: Icons.hub_rounded,
    ),
    (
      path: '/settings',
      label: 'Settings',
      icon: Icons.tune_outlined,
      selected: Icons.tune_rounded,
    ),
  ];

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(companionProvider);
    final selected = _items.indexWhere(
      (item) => location.startsWith(item.path),
    );
    final index = selected < 0 ? 0 : selected;
    final style = ref.watch(
      appearanceProvider.select((state) => state.preferences.homeStyle),
    );
    // Home is a world of its own: its style theme reaches the app bar, rail,
    // bottom navigation and icons while Home is open. Every other route keeps
    // the app's accent theme.
    final onHome = location == '/home';
    final themed = onHome
        ? homeStyleTheme(Theme.of(context), style)
        : Theme.of(context);
    final colors = themed.colorScheme;
    final desktop = MediaQuery.sizeOf(context).width >= 960;
    // ShellRoute's child is a Navigator and must have bounded height. Each
    // route scrolls its own page rather than putting the Navigator in a scroll.
    final content = ResourceMonitor(
      enabled:
          session.activeProfile != null &&
          (index <= 2 ||
              (location.startsWith('/scripts/') &&
                  location.endsWith('/install'))),
      child: SafeArea(child: child),
    );
    final scaffold = Scaffold(
      appBar: PreferredSize(
        preferredSize: const Size.fromHeight(kToolbarHeight),
        child: FrostedPanel(
          child: AppBar(
            title: const ProxmieLogo(width: 120),
            actions: [
              const NotificationButton(),
              const Padding(
                padding: EdgeInsets.only(right: 12),
                child: ConnectionStatusButton(),
              ),
            ],
          ),
        ),
      ),
      body: desktop
          ? Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                FrostedPanel(
                  child: Container(
                    width: 224,
                    color: appearanceSurfaceColor(
                      context,
                      colors.surfaceContainerLow,
                    ),
                    child: SafeArea(
                      child: SingleChildScrollView(
                        padding: const EdgeInsets.all(20),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            const SizedBox(height: 12),
                            ...List.generate(_items.length, (i) {
                              final item = _items[i];
                              return Padding(
                                padding: const EdgeInsets.only(bottom: 8),
                                child: Material(
                                  color: index == i
                                      ? colors.secondaryContainer
                                      : Colors.transparent,
                                  borderRadius: BorderRadius.circular(14),
                                  child: ListTile(
                                    shape: RoundedRectangleBorder(
                                      borderRadius: BorderRadius.circular(14),
                                    ),
                                    leading: Icon(
                                      index == i ? item.selected : item.icon,
                                      color: index == i
                                          ? colors.onSecondaryContainer
                                          : colors.onSurfaceVariant,
                                    ),
                                    title: Text(
                                      item.label,
                                      style: TextStyle(
                                        color: index == i
                                            ? colors.onSecondaryContainer
                                            : colors.onSurfaceVariant,
                                        fontWeight: index == i
                                            ? FontWeight.w600
                                            : FontWeight.w400,
                                      ),
                                    ),
                                    onTap: () => context.go(item.path),
                                  ),
                                ),
                              );
                            }),
                            const SizedBox(height: 56),
                            StatusTag(
                              label: session.activeProfile == null
                                  ? 'Add your server'
                                  : 'Saved server',
                              icon: Icons.verified_user_outlined,
                            ),
                            const SizedBox(height: 12),
                            Text(
                              session.activeProfile?.name ??
                                  'Your companion, ready.',
                              style: Theme.of(context).textTheme.titleSmall,
                            ),
                            const SizedBox(height: 6),
                            Text(
                              session.activeProfile == null
                                  ? 'Connect your own infrastructure.'
                                  : 'Your own infrastructure.',
                              style: Theme.of(context).textTheme.bodySmall
                                  ?.copyWith(color: colors.onSurfaceVariant),
                            ),
                            const SizedBox(height: 8),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
                Expanded(
                  child: session.activeProfile != null
                      ? OperationMonitor(child: content)
                      : content,
                ),
              ],
            )
          : session.activeProfile != null
          ? OperationMonitor(child: content)
          : content,
      bottomNavigationBar: desktop
          ? null
          : FrostedPanel(
              child: NavigationBar(
                selectedIndex: index,
                labelBehavior:
                    NavigationDestinationLabelBehavior.onlyShowSelected,
                onDestinationSelected: (i) => context.go(_items[i].path),
                destinations: _items
                    .map(
                      (item) => NavigationDestination(
                        icon: Icon(item.icon),
                        selectedIcon: Icon(item.selected),
                        label: item.label,
                      ),
                    )
                    .toList(),
              ),
            ),
    );
    // Always keep the same element depth: adding or removing this wrapper when
    // Home opens would rebuild — and remount — the whole route subtree.
    return Theme(data: themed, child: scaffold);
  }
}

class CompanionPageBody extends StatelessWidget {
  const CompanionPageBody({super.key, required this.child, this.scrollKey});
  final Widget child;
  final String? scrollKey;
  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.topCenter,
    child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 1240),
      child: SingleChildScrollView(
        key: PageStorageKey(scrollKey ?? child.runtimeType.toString()),
        padding: EdgeInsets.all(
          MediaQuery.sizeOf(context).width >= 960 ? 36 : 20,
        ),
        child: child,
      ),
    ),
  );
}
