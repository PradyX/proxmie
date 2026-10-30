import 'package:flutter/material.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/home_widgets.dart';
import '../domain/storage.dart';

class BackupActivityList extends StatefulWidget {
  const BackupActivityList({
    super.key,
    this.snapshot,
    this.guests = const [],
    required this.fresh,
    this.loading = false,
    this.failure,
    this.blockedReason,
    this.onRefresh,
  });
  final BackupSnapshot? snapshot;
  final List<LiveGuest> guests;
  final bool fresh, loading;
  final ConnectionFailure? failure;
  final String? blockedReason;
  final VoidCallback? onRefresh;
  @override
  State<BackupActivityList> createState() => _BackupActivityListState();
}

class _BackupActivityListState extends State<BackupActivityList> {
  int limit = 10;

  @override
  Widget build(BuildContext context) {
    final snapshot = widget.snapshot;
    final activities = snapshot?.activities ?? <BackupActivity>[];
    final complete = activities
        .where((task) => task.outcome == BackupOutcome.reportedOk)
        .length;
    return HomePanel(
      title: 'Recent backup activity',
      meta: snapshot == null
          ? null
          : '$complete of ${activities.length} complete',
      action: IconButton(
        key: const Key('backup-activity-refresh'),
        onPressed: widget.onRefresh,
        tooltip: 'Refresh activity',
        icon: const Icon(Icons.refresh, size: 18),
        visualDensity: VisualDensity.compact,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (widget.loading) const LinearProgressIndicator(),
          if (widget.failure != null) ...[
            _ActivityNotice(
              message: widget.failure!.problem == ConnectionProblem.permission
                  ? 'This activity read was denied. Sys.Audit at / allows server-wide recent activity. Check both read-only permission entries in Connection settings.'
                  : widget.failure!.message,
            ),
            const SizedBox(height: 12),
          ],
          if (widget.blockedReason != null ||
              (snapshot != null && !widget.fresh)) ...[
            _ActivityNotice(
              message:
                  widget.blockedReason ??
                  'Activity is last-known. Refresh this list before relying on its results.',
            ),
            const SizedBox(height: 12),
          ],
          if (snapshot?.partial == true) ...[
            const _ActivityNotice(
              message:
                  'Some activity records were invalid or incomplete. The visible list may be partial.',
            ),
            const SizedBox(height: 12),
          ],
          if (snapshot != null && activities.isEmpty)
            const _ActivityNotice(
              message:
                  'No recent backup tasks were returned. Older tasks or tasks hidden by permissions may still exist.',
            ),
          for (
            var index = 0;
            index < activities.take(limit).length;
            index++
          ) ...[
            if (index > 0) const _ActivityDivider(),
            _ActivityRow(
              task: activities[index],
              guest: _guestFor(activities[index]),
              fresh: widget.fresh,
            ),
          ],
          if (activities.length > limit) ...[
            const SizedBox(height: 8),
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton(
                onPressed: () => setState(() => limit += 10),
                child: Text('Show more · $limit of ${activities.length}'),
              ),
            ),
          ],
          if (snapshot != null) ...[
            const SizedBox(height: 10),
            Text(
              'Server-wide recent tasks · ${_day(snapshot.checkedAt)} '
              '${_clock(snapshot.checkedAt)} · not a complete history or a '
              'list of restorable files.',
              style: HomeDesign.of(context).unit.copyWith(
                fontSize: 9.5,
                color: HomeDesign.of(context).inkMuted,
              ),
            ),
          ],
        ],
      ),
    );
  }

  LiveGuest? _guestFor(BackupActivity task) {
    for (final guest in widget.guests) {
      if (guest.id == task.guestId && guest.node == task.node) return guest;
    }
    return null;
  }
}

class _ActivityRow extends StatelessWidget {
  const _ActivityRow({
    required this.task,
    required this.guest,
    required this.fresh,
  });
  final BackupActivity task;
  final LiveGuest? guest;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final (label, color) = switch (task.outcome) {
      BackupOutcome.reportedOk => ('Reported OK', design.positive),
      BackupOutcome.reportedError => ('Reported error', design.negative),
      BackupOutcome.reportedWarning => ('Reported warnings', design.warning),
      BackupOutcome.running => ('Reported running', design.warning),
      BackupOutcome.unknown => ('Outcome unavailable', design.inkMuted),
    };
    final tone = fresh ? color : design.warning;
    final title = guest?.name ?? 'VM/LXC ${task.guestId ?? 'task'}';
    final started = task.startedAt;
    final ended = task.endedAt;
    final times = started == null
        ? 'Start unavailable'
        : '${_day(started)} ${_clock(started)}'
              '${ended == null ? '' : ' → ${_clock(ended)}'}';
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 9),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 30,
            height: 30,
            decoration: BoxDecoration(
              color: design.tileMuted,
              borderRadius: BorderRadius.circular(design.isRack ? 3 : 9),
              border: Border.all(color: design.hairline),
            ),
            child: Icon(
              Icons.archive_outlined,
              size: 15,
              color: design.inkMuted,
            ),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  guest == null ? 'Backup task' : 'Backup · $title',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: design.title.copyWith(fontSize: 13.5),
                ),
                const SizedBox(height: 3),
                Text(
                  '${task.node} · $times',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: design.mono.copyWith(fontSize: 10),
                ),
              ],
            ),
          ),
          const SizedBox(width: 8),
          Flexible(
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 4),
              decoration: BoxDecoration(
                color: tone.withValues(alpha: .12),
                borderRadius: BorderRadius.circular(99),
              ),
              child: Text(
                label,
                style: design.unit.copyWith(color: tone, fontSize: 9.5),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _ActivityDivider extends StatelessWidget {
  const _ActivityDivider();

  @override
  Widget build(BuildContext context) =>
      Divider(height: 1, thickness: 1, color: HomeDesign.of(context).hairline);
}

class _ActivityNotice extends StatelessWidget {
  const _ActivityNotice({required this.message});
  final String message;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Container(
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: design.tileMuted,
        borderRadius: design.tileRadius,
        border: Border.all(color: design.hairline),
      ),
      child: Text(
        message,
        style: design.body.copyWith(fontSize: 11.5, color: design.inkMuted),
      ),
    );
  }
}

String _clock(DateTime value) {
  final local = value.toLocal();
  return '${local.hour.toString().padLeft(2, '0')}:'
      '${local.minute.toString().padLeft(2, '0')}';
}

String _day(DateTime value) {
  const months = [
    'Jan',
    'Feb',
    'Mar',
    'Apr',
    'May',
    'Jun',
    'Jul',
    'Aug',
    'Sep',
    'Oct',
    'Nov',
    'Dec',
  ];
  final local = value.toLocal();
  return '${local.day.toString().padLeft(2, '0')} '
      '${months[local.month - 1]}';
}
