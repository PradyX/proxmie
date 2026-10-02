import 'package:flutter/material.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../domain/storage.dart';

class BackupActivityList extends StatefulWidget {
  const BackupActivityList({
    super.key,
    this.snapshot,
    required this.fresh,
    this.loading = false,
    this.demo = false,
    this.failure,
    this.blockedReason,
    this.onRefresh,
  });
  final BackupSnapshot? snapshot;
  final bool fresh, loading, demo;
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
    return CompanionPanel(
      title: 'Recent backup activity',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'Server-wide · recent tasks visible to your token, across storage. This is a limited recent list, not a complete history or a list of restorable files.',
          ),
          const SizedBox(height: 12),
          if (snapshot != null)
            Text(
              '${widget.fresh ? 'Loaded' : 'Last successful read'} ${snapshot.checkedAt.toLocal().toString().split('.').first}${widget.demo ? ' · Demo' : ''}',
            ),
          if (!widget.demo)
            Align(
              alignment: Alignment.centerLeft,
              child: OutlinedButton.icon(
                key: const Key('backup-activity-refresh'),
                onPressed: widget.onRefresh,
                icon: const Icon(Icons.refresh),
                label: const Text('Refresh activity'),
              ),
            ),
          if (widget.loading) const LinearProgressIndicator(),
          if (widget.failure != null)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 12),
              child: Text(
                widget.failure!.problem == ConnectionProblem.permission
                    ? 'This activity read was denied. Sys.Audit at / allows server-wide recent activity. Check both read-only permission entries in Connection settings.'
                    : widget.failure!.message,
              ),
            ),
          if (widget.blockedReason != null ||
              (snapshot != null && !widget.fresh))
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 12),
              child: Text(
                widget.blockedReason ??
                    'Activity is last-known. Refresh this list before relying on its results.',
              ),
            ),
          if (snapshot?.partial == true)
            const Text(
              'Some activity records were invalid or incomplete. The visible list may be partial.',
            ),
          if (snapshot != null && activities.isEmpty)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 12),
              child: Text(
                'No recent backup tasks were returned. Older tasks or tasks hidden by permissions may still exist.',
              ),
            ),
          for (final task in activities.take(limit))
            Padding(
              padding: const EdgeInsets.only(top: 16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    children: [
                      Text(
                        '${task.node} · ${task.guestId == null ? 'Backup task' : 'VM/LXC ${task.guestId}'}',
                        style: Theme.of(context).textTheme.titleMedium,
                      ),
                      StatusTag(
                        label: switch (task.outcome) {
                          BackupOutcome.reportedOk => 'Reported OK',
                          BackupOutcome.reportedError => 'Reported error',
                          BackupOutcome.running => 'Reported running',
                          BackupOutcome.unknown => 'Outcome unavailable',
                        },
                        warning:
                            !widget.fresh ||
                            task.outcome != BackupOutcome.reportedOk,
                        icon: Icons.history,
                      ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Started ${task.startedAt?.toLocal().toString().split('.').first ?? 'Unavailable'}',
                  ),
                  Text(
                    'Ended ${task.endedAt?.toLocal().toString().split('.').first ?? 'Unavailable'}',
                  ),
                ],
              ),
            ),
          if (activities.length > limit)
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton(
                onPressed: () => setState(() => limit += 10),
                child: Text('Show more · $limit of ${activities.length}'),
              ),
            ),
        ],
      ),
    );
  }
}
