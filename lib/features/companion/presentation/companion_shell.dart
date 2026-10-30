import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_svg/flutter_svg.dart';
import 'package:go_router/go_router.dart';

import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/inventory/presentation/resource_monitor.dart';
import 'package:proxmie/features/notifications/presentation/notification_button.dart';
import 'package:proxmie/features/operations/presentation/operation_monitor.dart';
import 'package:proxmie/shared/widgets/proxmie_logo.dart';

import 'companion_controller.dart';
import 'connection_status_button.dart';

/// The app shell. Its geometry and type follow the selected Home style
/// everywhere: Rack is a narrow instrument rail with a mono title bar, Bento is
/// a labelled editorial sidebar on the accent's field. Brightness, accent and the
/// solid/frosted surface setting all keep coming from Settings.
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
    final appearance = ref.watch(appearanceProvider).preferences;
    final style = appearance.homeStyle;
    final design = HomeDesign.resolve(Theme.of(context).colorScheme, style);
    final selected = _items.indexWhere(
      (item) => location.startsWith(item.path),
    );
    final index = selected < 0 ? 0 : selected;
    final desktop = MediaQuery.sizeOf(context).width >= 900;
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
    final monitored = session.activeProfile != null
        ? OperationMonitor(child: content)
        : content;
    final scaffold = Scaffold(
      backgroundColor: design.field,
      appBar: PreferredSize(
        preferredSize: Size.fromHeight(design.isRack ? 52 : 64),
        child: _ShellAppBar(design: design, session: session),
      ),
      body: desktop
          ? Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _SideRail(
                  design: design,
                  index: index,
                  sessionName: session.activeProfile?.name,
                ),
                Expanded(child: monitored),
              ],
            )
          : monitored,
      bottomNavigationBar: desktop
          ? null
          : _BottomBar(design: design, index: index),
    );
    return scaffold;
  }
}

class _ShellAppBar extends StatelessWidget implements PreferredSizeWidget {
  const _ShellAppBar({required this.design, required this.session});
  final HomeDesign design;
  final CompanionSession session;

  @override
  Size get preferredSize => Size.fromHeight((design.isRack ? 51 : 63) + 1);

  @override
  Widget build(BuildContext context) {
    final rack = design.isRack;
    final compact = MediaQuery.sizeOf(context).width < 520;
    return AppBar(
      toolbarHeight: design.isRack ? 51 : 63,
      backgroundColor: design.field,
      surfaceTintColor: Colors.transparent,
      foregroundColor: design.chromeInk,
      elevation: 0,
      scrolledUnderElevation: 0,
      automaticallyImplyLeading: false,
      titleSpacing: compact ? 12 : (rack ? 18 : 20),
      title: ColorFiltered(
        colorFilter: ColorFilter.mode(design.chromeInk, BlendMode.srcIn),
        child: ProxmieLogo(width: compact ? 78 : (rack ? 92 : 116)),
      ),
      actions: [
        const NotificationButton(),
        const SizedBox(width: 2),
        ConstrainedBox(
          constraints: BoxConstraints(maxWidth: compact ? 128 : 200),
          child: const ConnectionStatusButton(),
        ),
        if (!rack && !compact) ...[
          const SizedBox(width: 8),
          session.activeProfile == null
              ? _Avatar(design: design, label: 'PX')
              : Tooltip(
                  message: session.activeProfile!.name,
                  child: InkWell(
                    borderRadius: BorderRadius.circular(999),
                    onTap: () => context.go('/settings'),
                    child: _Avatar(
                      design: design,
                      label: _initials(session.activeProfile!.name),
                    ),
                  ),
                ),
        ],
        SizedBox(width: compact ? 6 : 14),
      ],
      bottom: PreferredSize(
        preferredSize: const Size.fromHeight(1),
        child: Container(height: 1, color: design.hairline),
      ),
    );
  }

  static String _initials(String name) {
    final words = name.trim().split(RegExp(r'\s+'));
    if (words.isEmpty || words.first.isEmpty) return 'PX';
    if (words.length == 1) return words.first.substring(0, 1).toUpperCase();
    return (words.first.substring(0, 1) + words[1].substring(0, 1))
        .toUpperCase();
  }
}

class _Avatar extends StatelessWidget {
  const _Avatar({required this.design, required this.label});
  final HomeDesign design;
  final String label;

  @override
  Widget build(BuildContext context) => Container(
    width: design.isRack ? 26 : 32,
    height: design.isRack ? 26 : 32,
    alignment: Alignment.center,
    decoration: BoxDecoration(
      color: design.isRack ? design.tile : design.signal.withValues(alpha: .14),
      shape: BoxShape.circle,
      border: Border.all(color: design.hairline),
    ),
    child: Text(
      label,
      style: design.label.copyWith(
        fontSize: design.isRack ? 9 : 10,
        color: design.isRack ? design.chromeMuted : design.signal,
        letterSpacing: .4,
      ),
    ),
  );
}

class _SideRail extends StatelessWidget {
  const _SideRail({
    required this.design,
    required this.index,
    required this.sessionName,
  });

  final HomeDesign design;
  final int index;
  final String? sessionName;

  @override
  Widget build(BuildContext context) => design.isRack
      ? _RackRail(design: design, index: index)
      : _BentoRail(design: design, index: index, sessionName: sessionName);
}

class _RackRail extends StatelessWidget {
  const _RackRail({required this.design, required this.index});
  final HomeDesign design;
  final int index;

  @override
  Widget build(BuildContext context) => Container(
    width: 74,
    decoration: BoxDecoration(
      color: design.chrome,
      border: Border(right: BorderSide(color: design.hairline)),
    ),
    child: SafeArea(
      top: false,
      child: Column(
        children: [
          const SizedBox(height: 16),
          Container(
            width: 34,
            height: 34,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: design.tile,
              borderRadius: BorderRadius.circular(7),
              border: Border.all(color: design.hairline),
            ),
            child: ColorFiltered(
              colorFilter: ColorFilter.mode(design.chromeInk, BlendMode.srcIn),
              child: SvgPicture.asset(
                'assets/branding/mark.svg',
                width: 18,
                semanticsLabel: 'Proxmie mark',
              ),
            ),
          ),
          const SizedBox(height: 28),
          for (var i = 0; i < CompanionShell._items.length; i++)
            _RailItem(
              design: design,
              item: CompanionShell._items[i],
              selected: i == index,
              rack: true,
            ),
          const Spacer(),
          Padding(
            padding: const EdgeInsets.only(bottom: 18),
            child: Container(
              width: 26,
              height: 26,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                border: Border.all(color: design.hairline),
              ),
              child: Text(
                'PX',
                style: design.label.copyWith(
                  fontSize: 8,
                  letterSpacing: .3,
                  color: design.chromeMuted,
                ),
              ),
            ),
          ),
        ],
      ),
    ),
  );
}

class _BentoRail extends StatelessWidget {
  const _BentoRail({
    required this.design,
    required this.index,
    required this.sessionName,
  });

  final HomeDesign design;
  final int index;
  final String? sessionName;

  @override
  Widget build(BuildContext context) => Container(
    width: 236,
    decoration: BoxDecoration(
      color: design.chrome,
      border: Border(right: BorderSide(color: design.hairline)),
    ),
    child: SafeArea(
      top: false,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 18, 16, 16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Container(
                  width: 30,
                  height: 30,
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: design.signal,
                    borderRadius: BorderRadius.circular(9),
                  ),
                  child: ColorFiltered(
                    colorFilter: ColorFilter.mode(
                      design.onSignal,
                      BlendMode.srcIn,
                    ),
                    child: SvgPicture.asset(
                      'assets/branding/mark.svg',
                      width: 17,
                      semanticsLabel: 'Proxmie mark',
                    ),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(
                    'Proxmie',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: design.display.copyWith(
                      fontSize: 21,
                      letterSpacing: -.7,
                      color: design.chromeInk,
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 22),
            Expanded(
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (var i = 0; i < CompanionShell._items.length; i++)
                      _RailItem(
                        design: design,
                        item: CompanionShell._items[i],
                        selected: i == index,
                        rack: false,
                      ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),
            Container(
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: design.tile,
                borderRadius: BorderRadius.circular(14),
                border: Border.all(color: design.hairline),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    sessionName ?? 'No server',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: design.body.copyWith(
                      fontWeight: FontWeight.w600,
                      fontSize: 12.5,
                    ),
                  ),
                  const SizedBox(height: 5),
                  Row(
                    children: [
                      Container(
                        width: 6,
                        height: 6,
                        decoration: BoxDecoration(
                          color: design.positive,
                          shape: BoxShape.circle,
                        ),
                      ),
                      const SizedBox(width: 6),
                      Expanded(
                        child: Text(
                          'Session active',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: design.body.copyWith(
                            fontSize: 10.5,
                            color: design.inkMuted,
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 5),
                  Text(
                    'Local · this device',
                    style: design.mono.copyWith(fontSize: 9),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

class _RailItem extends StatelessWidget {
  const _RailItem({
    required this.design,
    required this.item,
    required this.selected,
    required this.rack,
  });

  final HomeDesign design;
  final ({String path, String label, IconData icon, IconData selected}) item;
  final bool selected;
  final bool rack;

  @override
  Widget build(BuildContext context) {
    final ink = selected ? design.signal : design.chromeMuted;
    final tile = Material(
      color: selected
          ? design.signal.withValues(alpha: design.isDark ? .18 : .10)
          : Colors.transparent,
      borderRadius: BorderRadius.circular(rack ? 8 : 11),
      child: InkWell(
        key: ValueKey('nav-${item.path}'),
        borderRadius: BorderRadius.circular(rack ? 8 : 11),
        onTap: () => context.go(item.path),
        child: rack
            ? Container(
                height: 44,
                margin: const EdgeInsets.symmetric(vertical: 3),
                alignment: Alignment.center,
                child: Tooltip(
                  message: item.label,
                  child: Icon(
                    selected ? item.selected : item.icon,
                    size: 20,
                    color: ink,
                  ),
                ),
              )
            : Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: 10,
                  vertical: 10,
                ),
                child: Row(
                  children: [
                    Icon(
                      selected ? item.selected : item.icon,
                      size: 18,
                      color: ink,
                    ),
                    const SizedBox(width: 11),
                    Expanded(
                      child: Text(
                        item.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: design.body.copyWith(
                          fontSize: 13,
                          fontWeight: selected
                              ? FontWeight.w600
                              : FontWeight.w400,
                          color: selected
                              ? design.chromeInk
                              : design.chromeMuted,
                        ),
                      ),
                    ),
                    if (selected)
                      Container(
                        width: 5,
                        height: 5,
                        decoration: BoxDecoration(
                          color: design.signal,
                          shape: BoxShape.circle,
                        ),
                      ),
                  ],
                ),
              ),
      ),
    );
    return Padding(
      padding: EdgeInsets.symmetric(vertical: rack ? 0 : 2),
      child: tile,
    );
  }
}

class _BottomBar extends StatelessWidget {
  const _BottomBar({required this.design, required this.index});
  final HomeDesign design;
  final int index;

  @override
  Widget build(BuildContext context) {
    final rack = design.isRack;
    Color ink(Set<WidgetState> states) => states.contains(WidgetState.selected)
        ? design.signal
        : design.chromeMuted;
    return Container(
      decoration: BoxDecoration(
        border: Border(top: BorderSide(color: design.hairline)),
      ),
      child: NavigationBarTheme(
        data: NavigationBarThemeData(
          height: rack ? 62 : 68,
          backgroundColor: Colors.transparent,
          surfaceTintColor: Colors.transparent,
          indicatorColor: design.signal.withValues(
            alpha: design.isDark ? .20 : .12,
          ),
          indicatorShape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(rack ? 4 : 999),
          ),
          labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
          iconTheme: WidgetStateProperty.resolveWith(
            (states) => IconThemeData(color: ink(states), size: 20),
          ),
          labelTextStyle: WidgetStateProperty.resolveWith(
            (states) => design.label.copyWith(
              fontFamily: rack ? 'IBM Plex Mono' : 'Hanken Grotesk',
              fontSize: rack ? 8 : 9,
              letterSpacing: rack ? .5 : .1,
              color: ink(states),
            ),
          ),
        ),
        child: NavigationBar(
          backgroundColor: design.isRack ? design.chrome : design.tile,
          selectedIndex: index,
          onDestinationSelected: (i) =>
              context.go(CompanionShell._items[i].path),
          destinations: [
            for (final item in CompanionShell._items)
              NavigationDestination(
                icon: Icon(item.icon),
                selectedIcon: Icon(item.selected),
                label: item.label,
              ),
          ],
        ),
      ),
    );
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
