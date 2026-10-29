import 'package:flutter/material.dart';

import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';

import 'home_widgets.dart';

/// Home in the Bento style: a warm editorial grid on the app field, with one
/// soft tile per concern. The composition mirrors the approved comp — a wide
/// readout, a dark "needs you" tile, services and pinned guests, storage and
/// maintenance, then the activity feed and a mono footer strip.
class BentoHome extends StatelessWidget {
  const BentoHome({super.key, required this.data});

  final LiveInventory data;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final issue = HomeIssue.highest(data);
    final nodeName = data.nodes.length == 1
        ? data.nodes.single.name
        : '${data.nodes.length} nodes';
    final rightNow = HomePanel(
      title: 'Right now',
      meta: nodeName,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          HomeVitals(data: data),
          const SizedBox(height: 16),
          Text(
            '${data.running} guests running, ${data.stopped} stopped. '
            'Read at ${_clock(data.checkedAt)}.',
            style: design.body.copyWith(color: design.inkMuted),
          ),
        ],
      ),
    );
    final needs = HomeNeeds(issue: issue, design: design);
    final services = const HomeServices();
    final pinned = HomePinned(data: data);
    final storage = HomeStorage(storages: data.storages);
    final maintenance = const HomeMaintenance();
    final activity = const HomeActivity();
    final footer = HomeFooterStrip(data: data, checkedAt: data.checkedAt);
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
        final wide = box.maxWidth >= 720 * scale;
        if (!wide) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              rightNow,
              SizedBox(height: design.gap),
              needs,
              SizedBox(height: design.gap),
              services,
              SizedBox(height: design.gap),
              pinned,
              SizedBox(height: design.gap),
              storage,
              SizedBox(height: design.gap),
              maintenance,
              SizedBox(height: design.gap),
              activity,
              SizedBox(height: design.gap),
              footer,
            ],
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            _pair(rightNow, needs, design, flex: (3, 2)),
            SizedBox(height: design.gap),
            _pair(services, pinned, design),
            SizedBox(height: design.gap),
            _pair(storage, maintenance, design),
            SizedBox(height: design.gap),
            activity,
            SizedBox(height: design.gap),
            footer,
          ],
        );
      },
    );
  }

  static String _clock(DateTime time) {
    final local = time.toLocal();
    return '${local.hour.toString().padLeft(2, '0')}:'
        '${local.minute.toString().padLeft(2, '0')}';
  }
}

Widget _pair(
  Widget left,
  Widget right,
  HomeDesign design, {
  (int, int) flex = (1, 1),
}) => Row(
  crossAxisAlignment: CrossAxisAlignment.start,
  children: [
    Expanded(flex: flex.$1, child: left),
    SizedBox(width: design.gap),
    Expanded(flex: flex.$2, child: right),
  ],
);
