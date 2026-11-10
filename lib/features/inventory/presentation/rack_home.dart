import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';

import '../domain/live_inventory.dart';
import 'home_widgets.dart';

/// Home in the Rack style: a guest elevation on the left, then hairline
/// instrument strips for vitals, services, alerts, tasks, storage and
/// maintenance. Every row keeps its existing destination.
///
/// Wide layouts drop the page heading — the rail card already names the saved
/// server — and fold its facts into one caption that spans the page, with the
/// guest elevation and vitals beneath it. Narrow layouts keep the full heading,
/// where that card is out of sight.
class RackHome extends StatelessWidget {
  const RackHome({super.key, required this.data});

  final LiveInventory data;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final wide = box.maxWidth >= 1020 * scale;
        final rail = _GuestRack(data: data, maxRows: wide ? 16 : 8);
        final main = _RackMain(data: data);
        if (!wide) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const HomeHeadingBar(),
              SizedBox(height: design.gap),
              rail,
              SizedBox(height: design.gap),
              main,
            ],
          );
        }
        // The caption spans the page, so the guest elevation and the vitals
        // band both start beneath it instead of beside it.
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            RackStatusLine(
              key: const Key('rack-status-line'),
              checkedAt: data.checkedAt,
            ),
            SizedBox(height: design.gap),
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(width: 292, child: rail),
                SizedBox(width: design.gap),
                Expanded(child: main),
              ],
            ),
          ],
        );
      },
    );
  }
}

class _GuestRack extends StatelessWidget {
  const _GuestRack({required this.data, required this.maxRows});

  final LiveInventory data;
  final int maxRows;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final largeText = MediaQuery.textScalerOf(context).scale(16) / 16 > 1.3;
    final guests = data.guests.where((guest) => !guest.template).toList()
      ..sort((a, b) => a.id.compareTo(b.id));
    final shown = guests.take(maxRows).toList();
    final hidden = guests.length - shown.length;
    final allLabel = hidden > 0
        ? 'ALL ${guests.length} GUESTS'
        : 'ALL GUESTS';
    final allButton = TextButton(
      style: TextButton.styleFrom(
        padding: const EdgeInsets.symmetric(horizontal: 6),
        minimumSize: const Size(0, 32),
        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
      ),
      onPressed: () => context.go('/guests'),
      child: Text(
        allLabel,
        maxLines: largeText ? null : 1,
        softWrap: largeText,
        overflow: largeText ? TextOverflow.visible : TextOverflow.ellipsis,
        style: design.label.copyWith(fontSize: 9, color: design.signal),
      ),
    );
    return HomePanel(
      title: 'Guests',
      meta: '${guests.length} units',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final guest in shown)
            InkWell(
              borderRadius: BorderRadius.circular(2),
              onTap: () => context.push('/guests/${guest.routeId}'),
              child: Container(
                padding: const EdgeInsets.symmetric(vertical: 6),
                decoration: BoxDecoration(
                  border: Border(
                    bottom: BorderSide(color: design.hairline, width: 1),
                  ),
                ),
                child: Row(
                  children: [
                    Container(
                      width: 6,
                      height: 6,
                      decoration: BoxDecoration(
                        shape: BoxShape.circle,
                        color: _led(design, guest.status),
                        boxShadow: [
                          BoxShadow(
                            color: _led(
                              design,
                              guest.status,
                            ).withValues(alpha: .28),
                            spreadRadius: 2,
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            guest.name,
                            maxLines: largeText ? null : 1,
                            overflow: largeText
                                ? TextOverflow.visible
                                : TextOverflow.ellipsis,
                            style: design.body.copyWith(fontSize: 12.5),
                          ),
                          if (largeText) ...[
                            const SizedBox(height: 2),
                            Text(
                              '${guest.kind.shortLabel} ${guest.id}',
                              style: design.mono.copyWith(fontSize: 10),
                            ),
                          ],
                        ],
                      ),
                    ),
                    if (!largeText) ...[
                      const SizedBox(width: 8),
                      Text(
                        '${guest.kind.shortLabel} ${guest.id}',
                        style: design.mono.copyWith(fontSize: 10),
                      ),
                    ],
                    const SizedBox(width: 10),
                    Tooltip(
                      message: _statusWord(guest.status),
                      child: Icon(
                        _statusIcon(guest.status),
                        size: 14,
                        color: _led(design, guest.status),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          const SizedBox(height: 10),
          if (largeText)
            Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(
                  '${data.running} RUN · ${data.stopped} STOP',
                  style: design.label.copyWith(fontSize: 9),
                ),
                Align(alignment: Alignment.centerRight, child: allButton),
              ],
            )
          else
            Row(
              children: [
                Expanded(
                  child: Text(
                    '${data.running} RUN · ${data.stopped} STOP',
                    maxLines: 1,
                    softWrap: false,
                    overflow: TextOverflow.ellipsis,
                    style: design.label.copyWith(fontSize: 9),
                  ),
                ),
                allButton,
              ],
            ),
        ],
      ),
    );
  }

  /// The row's left LED already carries the colour, so state is drawn as a
  /// check or a cross rather than a shouted word beside a quieter mono label.
  static IconData _statusIcon(GuestStatus status) => switch (status) {
    GuestStatus.running => Icons.check_rounded,
    GuestStatus.stopped => Icons.close_rounded,
    GuestStatus.unknown => Icons.remove_rounded,
  };

  static String _statusWord(GuestStatus status) => switch (status) {
    GuestStatus.running => 'Running',
    GuestStatus.stopped => 'Stopped',
    GuestStatus.unknown => 'State unknown',
  };

  static Color _led(HomeDesign design, GuestStatus status) => switch (status) {
    GuestStatus.running => design.positive,
    GuestStatus.stopped => design.negative,
    GuestStatus.unknown => design.inkMuted,
  };
}

class _RackMain extends StatelessWidget {
  const _RackMain({required this.data});

  final LiveInventory data;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final issue = HomeIssue.highest(data);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        HomePanel(
          padding: const EdgeInsets.fromLTRB(16, 14, 16, 16),
          child: HomeVitals(data: data),
        ),
        SizedBox(height: design.gap),
        const HomeServices(),
        if (issue != null) ...[
          SizedBox(height: design.gap),
          HomeNeeds(issue: issue, design: design),
        ],
        SizedBox(height: design.gap),
        const HomeRecentTasks(),
        SizedBox(height: design.gap),
        LayoutBuilder(
          builder: (context, box) {
            final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
            final two = box.maxWidth >= 640 * scale;
            final storage = HomeStorage(storages: data.storages);
            final maintenance = const HomeMaintenance();
            if (!two) {
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  storage,
                  SizedBox(height: design.gap),
                  maintenance,
                ],
              );
            }
            return Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(child: storage),
                SizedBox(width: design.gap),
                Expanded(child: maintenance),
              ],
            );
          },
        ),
        SizedBox(height: design.gap),
        const HomeActivity(),
        SizedBox(height: design.gap + 2),
        HomeFooterStrip(data: data, checkedAt: data.checkedAt),
      ],
    );
  }
}
