import 'backup_guest_actions.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/appearance_provider.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/domain/inventory_format.dart';
import 'package:proxmie/features/inventory/presentation/home_widgets.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/home_style_scope.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/backup_controller.dart';
import '../application/backup_jobs_controller.dart';
import 'backup_activity_list.dart';
import 'restore_dialog.dart';
import 'restore_monitor.dart';
import '../domain/storage.dart';

class StoragePage extends ConsumerWidget {
  const StoragePage({super.key, this.node, this.storage});
  final String? node, storage;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final style = ref.watch(
      appearanceProvider.select((state) => state.preferences.homeStyle),
    );
    return HomeStyleScope(
      style: style,
      child: LiveInventoryFrame(
        title: storage == null ? 'Room for your lab.' : storage!,
        subtitle: storage == null
            ? 'Storage capacity and a closer look at your backups.'
            : 'Storage on $node · read-only',
        heading: storage == null ? null : const SizedBox.shrink(),
        back: storage == null ? '/home' : '/home/storage',
        builder: (data, fresh) =>
            _contents(context, data.storages, data.nodes, data.guests, fresh),
      ),
    );
  }

  Widget _contents(
    BuildContext context,
    List<StorageMount> mounts,
    List<LiveNode> nodes,
    List<LiveGuest> guests,
    bool fresh,
  ) {
    if (storage != null) {
      final matches = mounts.where(
        (s) => s.target.node == node && s.target.storage == storage,
      );
      if (matches.isEmpty) {
        return const MessagePanel(
          title: 'This storage is not visible.',
          message:
              'It may have been removed, moved, or hidden by your sign-in’s permissions. Return to All storage and refresh.',
        );
      }
      final mount = matches.first;
      final nodeOnline = nodes.any(
        (n) => n.name == node && n.status == NodeStatus.online,
      );
      return _StorageDetail(
        mount: mount,
        guests: guests,
        fresh: fresh && nodeOnline,
      );
    }
    if (mounts.isEmpty) {
      return MessagePanel(
        title: 'No storage is visible yet.',
        message:
            'Check Datastore.Audit for the user, and its API token if using one. An empty list does not prove the server has no storage.',
        action: TextButton(
          onPressed: () => showDialog<void>(
            context: context,
            builder: (_) => const ApiConnectionHelpDialog(),
          ),
          child: const Text('Connection help'),
        ),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        CompanionPanel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'Choose a storage to see its backup files. Shared storage appears once per node; capacities are shown separately.',
              ),
              const SizedBox(height: 12),
              Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton.icon(
                  key: const Key('storage-backup-jobs'),
                  onPressed: () => context.push('/home/backups'),
                  icon: const Icon(Icons.schedule_outlined),
                  label: const Text('Server backup schedules'),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        for (final mount in mounts) ...[
          _StorageCard(
            mount: mount,
            fresh:
                fresh &&
                nodes.any(
                  (n) =>
                      n.name == mount.target.node &&
                      n.status == NodeStatus.online,
                ),
            open: true,
          ),
          const SizedBox(height: 16),
        ],
      ],
    );
  }
}

class _StorageCard extends StatelessWidget {
  const _StorageCard({
    required this.mount,
    required this.fresh,
    this.open = false,
  });
  final StorageMount mount;
  final bool fresh, open;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        ..._details(context),
        if (open)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => context.push(mount.target.route),
              icon: const Icon(Icons.arrow_forward),
              label: Text(
                mount.supportsBackups ? 'View backups' : 'Storage details',
              ),
            ),
          ),
      ],
    ),
  );

  List<Widget> _details(BuildContext context) => [
    Wrap(
      spacing: 12,
      runSpacing: 8,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        Text(
          mount.target.storage,
          style: Theme.of(context).textTheme.titleLarge,
        ),
        StatusTag(
          label: '${fresh ? '' : 'Last reported · '}${mount.status.name}',
          warning: !fresh || mount.status != StorageStatus.available,
          icon: Icons.storage_outlined,
        ),
        if (mount.supportsBackups)
          const StatusTag(label: 'Backups', icon: Icons.backup_outlined),
      ],
    ),
    const SizedBox(height: 8),
    Text(
      '${mount.target.node} · ${mount.backend ?? 'Backend unavailable'} · ${switch (mount.shared) {
        true => 'Shared',
        false => 'Node-local',
        _ => 'Sharing unknown',
      }}',
    ),
    const SizedBox(height: 12),
    Text(
      '${fresh ? 'Used' : 'Last reported use'} ${bytes(mount.used)} / ${bytes(mount.total)}',
    ),
    if (mount.fraction != null) ...[
      const SizedBox(height: 10),
      LinearProgressIndicator(
        value: mount.fraction!.clamp(0, 1),
        semanticsLabel: 'Reported storage use',
        semanticsValue: percent(mount.fraction),
      ),
    ],
    const SizedBox(height: 8),
    Text('Free ${bytes(mount.free)} · ${percent(mount.fraction)} used'),
    const SizedBox(height: 8),
    Text(
      'Content · ${mount.content.isEmpty ? 'Unavailable' : (mount.content.toList()..sort()).join(', ')}',
    ),
  ];
}

class _StorageDetail extends ConsumerWidget {
  const _StorageDetail({
    required this.mount,
    required this.guests,
    required this.fresh,
  });
  final StorageMount mount;
  final List<LiveGuest> guests;
  final bool fresh;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final design = HomeDesign.of(context);
    final target = mount.target;
    final backed = mount.supportsBackups;
    final backup = backed ? ref.watch(backupProvider(target)) : null;
    final activity = backed ? ref.watch(backupActivityProvider(target)) : null;
    final jobs = backed ? ref.watch(backupJobsProvider) : null;
    final completed = activity?.snapshot?.activities
        .where((task) => task.outcome == BackupOutcome.reportedOk)
        .map((task) => task.endedAt)
        .whereType<DateTime>()
        .toList();
    final lastComplete = completed == null || completed.isEmpty
        ? null
        : (completed..sort()).last;
    final schedules = jobs?.jobs
        .where((job) => job.storage == target.storage)
        .toList();
    final schedule = schedules == null || schedules.isEmpty
        ? null
        : schedules.first;
    return RestoreMonitor(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _StorageIdentity(
            mount: mount,
            fresh: fresh,
            onSmart: () => context.push('${target.route}/smart'),
            onBackup: backed ? () => _backupNow(context, target) : null,
          ),
          SizedBox(height: design.gap),
          _StorageCapacity(
            mount: mount,
            checkedAt:
                backup?.snapshot?.checkedAt ?? activity?.snapshot?.checkedAt,
            archives: backup?.snapshot?.files.length,
            reading: backup?.loading ?? false,
            lastComplete: lastComplete,
            schedule: schedule?.schedule ?? schedule?.id,
            nextRun: schedule?.nextRun,
            jobsReady: jobs?.checkedAt != null && jobs?.blockedReason == null,
            jobsFailure: jobs?.failure != null || jobs?.blockedReason != null,
          ),
          if (backed) ...[
            SizedBox(height: design.gap),
            _StorageLowerBand(
              activity: BackupActivityList(
                snapshot: activity?.snapshot,
                guests: guests,
                fresh: activity?.fresh ?? false,
                loading: activity?.loading ?? false,
                failure: activity?.failure,
                blockedReason: activity?.blockedReason,
                onRefresh:
                    activity != null && activity.canRead && !activity.loading
                    ? () => ref
                          .read(backupActivityProvider(target).notifier)
                          .refresh()
                    : null,
              ),
              schedule: _StorageSchedule(
                state: jobs ?? const BackupJobsState(),
                storage: target.storage,
                onAll: () => context.push('/home/backups'),
              ),
            ),
            SizedBox(height: design.gap),
            _BackupList(
              snapshot: backup?.snapshot,
              guests: guests,
              fresh: backup?.fresh ?? false,
              loading: backup?.loading ?? false,
              failure: backup?.failure,
              blockedReason: backup?.blockedReason,
              onRefresh: backup != null && backup.canRead && !backup.loading
                  ? () => ref.read(backupProvider(target).notifier).refresh()
                  : null,
            ),
          ] else ...[
            SizedBox(height: design.gap),
            const MessagePanel(
              title: 'This storage is for other content.',
              message:
                  'Backup content is not enabled on this mount. Choose a storage with the backup category to browse backup files.',
              icon: Icons.info_outline,
            ),
          ],
        ],
      ),
    );
  }
}

Future<void> _backupNow(BuildContext context, StorageTarget target) async {
  await showDialog<void>(
    context: context,
    builder: (dialogContext) => Dialog(
      insetPadding: const EdgeInsets.all(24),
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxWidth: 760,
          maxHeight: MediaQuery.sizeOf(dialogContext).height * .85,
        ),
        child: BareCompanionPanels(
          child: Column(
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 16, 12, 8),
                child: Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'Back up a guest',
                            style: Theme.of(dialogContext).textTheme.titleLarge,
                          ),
                          const SizedBox(height: 4),
                          Text(
                            '${target.storage} · ${target.node}',
                            style: Theme.of(dialogContext).textTheme.bodySmall,
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.of(dialogContext).pop(),
                      tooltip: 'Close',
                      icon: const Icon(Icons.close),
                    ),
                  ],
                ),
              ),
              const Divider(height: 1),
              Expanded(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.all(20),
                  child: BackupGuestActions(
                    node: target.node,
                    defaultStorage: target.storage,
                    showArchiveLinks: false,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}

class _StorageIdentity extends StatelessWidget {
  const _StorageIdentity({
    required this.mount,
    required this.fresh,
    required this.onSmart,
    required this.onBackup,
  });
  final StorageMount mount;
  final bool fresh;
  final VoidCallback onSmart;
  final VoidCallback? onBackup;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final content = mount.content.isEmpty
        ? <String>[]
        : (mount.content.toList()..sort());
    final status = _StorageStatus(mount: mount, fresh: fresh);
    final smart = rack
        ? OutlinedButton.icon(
            key: const Key('storage-smart'),
            onPressed: onSmart,
            icon: const Icon(Icons.monitor_heart_outlined, size: 18),
            label: const Text('SMART data'),
          )
        : TextButton.icon(
            key: const Key('storage-smart'),
            onPressed: onSmart,
            icon: const Icon(Icons.monitor_heart_outlined, size: 18),
            label: const Text('SMART data'),
          );
    final backup = FilledButton.icon(
      key: const Key('storage-backup-now'),
      onPressed: onBackup,
      icon: const Icon(Icons.add, size: 18),
      label: const Text('Back up a guest'),
    );
    final actions = Wrap(
      spacing: 8,
      runSpacing: 8,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [smart, backup],
    );
    final identity = Row(
      children: [
        Container(
          width: rack ? 48 : 56,
          height: rack ? 48 : 56,
          decoration: BoxDecoration(
            color: design.signal.withValues(alpha: .14),
            borderRadius: design.tileRadius,
            border: Border.all(color: design.hairline),
          ),
          child: Icon(
            mount.supportsBackups
                ? Icons.archive_outlined
                : Icons.storage_outlined,
            size: rack ? 24 : 28,
            color: design.signal,
          ),
        ),
        SizedBox(width: rack ? 14 : 16),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Wrap(
                spacing: 12,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text(
                    mount.target.storage,
                    style: design.display.copyWith(fontSize: rack ? 30 : 40),
                  ),
                  status,
                ],
              ),
              const SizedBox(height: 6),
              Text(
                '${mount.target.node} · ${mount.backend ?? 'Backend unavailable'} · '
                '${switch (mount.shared) {
                  true => 'Shared',
                  false => 'Node-local',
                  _ => 'Sharing unknown',
                }}',
                style: design.body.copyWith(color: design.inkMuted),
              ),
              if (content.isNotEmpty) ...[
                const SizedBox(height: 9),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    for (final item in content) _ContentTag(label: item),
                  ],
                ),
              ],
            ],
          ),
        ),
      ],
    );
    return HomePanel(
      child: LayoutBuilder(
        builder: (context, constraints) {
          final compact =
              constraints.maxWidth <
              MediaQuery.textScalerOf(context).scale(640);
          if (compact) {
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                identity,
                const SizedBox(height: 14),
                Align(alignment: Alignment.centerLeft, child: actions),
              ],
            );
          }
          return Row(
            children: [
              Expanded(child: identity),
              const SizedBox(width: 16),
              actions,
            ],
          );
        },
      ),
    );
  }
}

class _StorageStatus extends StatelessWidget {
  const _StorageStatus({required this.mount, required this.fresh});
  final StorageMount mount;
  final bool fresh;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final available = mount.status == StorageStatus.available;
    final color = !fresh || !available ? design.warning : design.positive;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 5),
      decoration: BoxDecoration(
        color: color.withValues(alpha: .12),
        borderRadius: BorderRadius.circular(99),
        border: Border.all(color: color.withValues(alpha: .35)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(Icons.circle, size: 7, color: color),
          const SizedBox(width: 6),
          Flexible(
            child: Text(
              fresh
                  ? mount.status.name
                  : 'Last reported · ${mount.status.name}',
              style: design.unit.copyWith(color: color, fontSize: 10.5),
            ),
          ),
        ],
      ),
    );
  }
}

class _ContentTag extends StatelessWidget {
  const _ContentTag({required this.label});
  final String label;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
      decoration: BoxDecoration(
        color: design.tileMuted,
        borderRadius: BorderRadius.circular(design.isRack ? 2 : 6),
        border: Border.all(color: design.hairline),
      ),
      child: Text(label, style: design.mono.copyWith(fontSize: 9.5)),
    );
  }
}

class _StorageCapacity extends StatelessWidget {
  const _StorageCapacity({
    required this.mount,
    required this.checkedAt,
    required this.archives,
    required this.reading,
    required this.lastComplete,
    required this.schedule,
    required this.nextRun,
    required this.jobsReady,
    required this.jobsFailure,
  });
  final StorageMount mount;
  final DateTime? checkedAt;
  final int? archives;
  final bool reading;
  final DateTime? lastComplete;
  final String? schedule;
  final DateTime? nextRun;
  final bool jobsReady, jobsFailure;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final used = mount.used;
    final total = mount.total;
    final fraction = mount.fraction;
    final stats = mount.supportsBackups
        ? <Widget>[
            _CapacityStat(
              label: 'Archives',
              value:
                  archives?.toString() ??
                  (reading ? 'Checking…' : 'Unavailable'),
              detail: archives == null ? 'Not read yet' : 'Visible',
            ),
            _CapacityStat(
              label: 'Last complete',
              value: _stamp(lastComplete),
              detail: 'Recent activity',
            ),
            _CapacityStat(
              label: 'Schedule',
              value: schedule ?? (jobsReady ? 'No job' : 'Unavailable'),
              detail: jobsFailure ? 'Read unavailable' : 'Server schedule',
            ),
            _CapacityStat(
              label: 'Next run',
              value: _stamp(nextRun),
              detail: 'Server-computed',
            ),
          ]
        : <Widget>[
            _CapacityStat(
              label: 'Content',
              value: mount.content.isEmpty
                  ? 'Unavailable'
                  : (mount.content.toList()..sort()).join(', '),
              detail: 'Reported categories',
            ),
            _CapacityStat(
              label: 'Backend',
              value: mount.backend ?? 'Unavailable',
              detail: 'Storage plugin',
            ),
            _CapacityStat(
              label: 'Sharing',
              value: switch (mount.shared) {
                true => 'Shared',
                false => 'Node-local',
                _ => 'Unknown',
              },
              detail: 'Across nodes',
            ),
            _CapacityStat(
              label: 'Status',
              value: mount.status.name,
              detail: 'Last reported',
            ),
          ];
    return HomePanel(
      title: 'Capacity',
      meta: checkedAt == null ? null : 'Read ${_clock(checkedAt)}',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(
                bytes(used),
                style: design.display.copyWith(
                  fontSize: design.isRack ? 34 : 40,
                ),
              ),
              Text(
                'of ${bytes(total)}',
                style: design.body.copyWith(
                  color: design.inkMuted,
                  fontSize: 14,
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          _UsageBar(fraction: fraction),
          const SizedBox(height: 9),
          Wrap(
            spacing: 12,
            runSpacing: 4,
            children: [
              Text(
                '${bytes(mount.free)} free',
                style: design.mono.copyWith(color: design.ink),
              ),
              Text(
                mount.supportsBackups
                    ? '· Backup content visible to this sign-in'
                    : '· Content visible to this sign-in',
                style: design.unit.copyWith(color: design.inkMuted),
              ),
            ],
          ),
          const SizedBox(height: 18),
          Divider(height: 1, thickness: 1, color: design.hairline),
          const SizedBox(height: 16),
          LayoutBuilder(
            builder: (context, constraints) {
              final scaled = MediaQuery.textScalerOf(context).scale(12) / 12;
              final columns = constraints.maxWidth >= 560 * scaled
                  ? 4
                  : constraints.maxWidth >= 280 * scaled
                  ? 2
                  : 1;
              final gap = design.gap;
              final width =
                  (constraints.maxWidth - gap * (columns - 1)) / columns;
              return Wrap(
                spacing: gap,
                runSpacing: 16,
                children: [
                  for (final stat in stats) SizedBox(width: width, child: stat),
                ],
              );
            },
          ),
        ],
      ),
    );
  }
}

class _CapacityStat extends StatelessWidget {
  const _CapacityStat({
    required this.label,
    required this.value,
    required this.detail,
  });
  final String label, value, detail;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label.toUpperCase(), style: design.label.copyWith(fontSize: 9.5)),
        const SizedBox(height: 6),
        Text(
          value,
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
          style: design.title.copyWith(fontSize: 15),
        ),
        const SizedBox(height: 4),
        Text(detail, style: design.unit.copyWith(fontSize: 10)),
      ],
    );
  }
}

class _UsageBar extends StatelessWidget {
  const _UsageBar({this.fraction});
  final double? fraction;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Semantics(
      label: 'Storage use',
      value: fraction == null
          ? 'Unavailable'
          : '${(fraction! * 100).round()} percent',
      child: ExcludeSemantics(
        child: ClipRRect(
          borderRadius: BorderRadius.circular(99),
          child: Container(
            height: 6,
            color: design.track,
            child: fraction == null
                ? const SizedBox.shrink()
                : FractionallySizedBox(
                    alignment: Alignment.centerLeft,
                    widthFactor: fraction!.clamp(0, 1),
                    child: ColoredBox(color: design.signal),
                  ),
          ),
        ),
      ),
    );
  }
}

class _StorageLowerBand extends StatelessWidget {
  const _StorageLowerBand({required this.activity, required this.schedule});
  final Widget activity, schedule;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return LayoutBuilder(
      builder: (context, constraints) => constraints.maxWidth < 840
          ? Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                activity,
                SizedBox(height: design.gap),
                schedule,
              ],
            )
          : IntrinsicHeight(
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Expanded(flex: 5, child: activity),
                  SizedBox(width: design.gap),
                  Expanded(flex: 4, child: schedule),
                ],
              ),
            ),
    );
  }
}

class _StorageSchedule extends StatelessWidget {
  const _StorageSchedule({
    required this.state,
    required this.storage,
    required this.onAll,
  });
  final BackupJobsState state;
  final String storage;
  final VoidCallback onAll;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final rack = design.isRack;
    final ink = rack ? design.ink : design.onInkTile;
    final muted = rack
        ? design.inkMuted
        : design.onInkTile.withValues(alpha: .68);
    final jobs = state.jobs.where((job) => job.storage == storage).toList();
    final job = jobs.isEmpty ? null : jobs.first;
    final loading = state.loading && state.checkedAt == null;
    final unavailable = state.blockedReason != null || state.failure != null;
    return HomePanel(
      title: 'Schedule',
      tone: rack ? HomePanelTone.plain : HomePanelTone.ink,
      meta: job == null
          ? null
          : job.enabled
          ? 'Enabled'
          : 'Disabled',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (loading)
            const LinearProgressIndicator()
          else if (job != null) ...[
            Text(
              job.id,
              style: design.title.copyWith(fontSize: 17, color: ink),
            ),
            const SizedBox(height: 5),
            Text(
              job.schedule,
              style: design.mono.copyWith(color: ink, fontSize: 11.5),
            ),
            const SizedBox(height: 8),
            Text(
              '${job.storage} · ${job.node ?? 'All nodes'}'
              '${job.retention.set ? ' · retention ${job.retention.label}' : ''}',
              style: design.body.copyWith(color: muted),
            ),
            const SizedBox(height: 10),
            Text(
              'Next ${_stamp(job.nextRun)}',
              style: design.unit.copyWith(fontSize: 10.5, color: muted),
            ),
            const SizedBox(height: 14),
            Align(
              alignment: Alignment.centerRight,
              child: TextButton(
                key: const Key('storage-schedule-all'),
                onPressed: onAll,
                style: TextButton.styleFrom(foregroundColor: ink),
                child: const Text('Review schedules'),
              ),
            ),
          ] else ...[
            Text(
              unavailable
                  ? state.blockedReason ?? state.failure!.message
                  : state.checkedAt == null
                  ? 'Backup schedules have not been read yet.'
                  : 'No scheduled job targets this storage.',
              style: design.body.copyWith(color: muted),
            ),
            if (unavailable)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text(
                  'A schedule that cannot be read is not proof that no backup runs.',
                  style: design.body.copyWith(fontSize: 11.5, color: muted),
                ),
              ),
            const SizedBox(height: 12),
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                onPressed: onAll,
                style: TextButton.styleFrom(foregroundColor: ink),
                icon: const Icon(Icons.schedule_outlined, size: 17),
                label: const Text('All backup schedules'),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

String _stamp(DateTime? value) =>
    value == null ? 'Unavailable' : '${_day(value)} ${_clock(value)}';

String _clock(DateTime? value) => value == null
    ? 'Unavailable'
    : '${value.toLocal().hour.toString().padLeft(2, '0')}:'
          '${value.toLocal().minute.toString().padLeft(2, '0')}';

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

class _BackupList extends StatefulWidget {
  const _BackupList({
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
  State<_BackupList> createState() => _BackupListState();
}

class _BackupListState extends State<_BackupList> {
  String query = '';

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final snapshot = widget.snapshot;
    final files =
        snapshot?.files
            .where(
              (b) => '${b.name} ${b.guestId ?? ''}'.toLowerCase().contains(
                query.toLowerCase(),
              ),
            )
            .toList() ??
        <BackupFile>[];
    final refresh = IconButton.outlined(
      key: const Key('backup-refresh'),
      onPressed: widget.onRefresh,
      tooltip: 'Refresh backups',
      visualDensity: VisualDensity.compact,
      icon: const Icon(Icons.refresh, size: 18),
    );
    final search = TextField(
      key: const Key('backup-search'),
      onChanged: (value) => setState(() => query = value),
      decoration: const InputDecoration(
        labelText: 'Find a backup by file or VM/LXC ID',
        prefixIcon: Icon(Icons.search),
        isDense: true,
      ),
    );
    return HomePanel(
      title: 'Backups',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (snapshot != null) ...[
            Wrap(
              spacing: 12,
              runSpacing: 4,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  '${snapshot.files.length} visible backup files',
                  style: design.title.copyWith(fontSize: 14),
                ),
                Text(
                  '${widget.fresh ? 'Read' : 'Last successful read'} '
                  '${_day(snapshot.checkedAt)} ${_clock(snapshot.checkedAt)}',
                  style: design.unit.copyWith(fontSize: 10),
                ),
              ],
            ),
            const SizedBox(height: 12),
            FieldWithAction(field: search, action: refresh),
          ] else ...[
            Text(
              'Backup files have not been read yet.',
              style: design.body.copyWith(color: design.inkMuted),
            ),
            const SizedBox(height: 10),
            Align(alignment: Alignment.centerLeft, child: refresh),
          ],
          if (widget.loading) ...[
            const SizedBox(height: 12),
            const LinearProgressIndicator(),
          ],
          if (widget.failure != null) ...[
            const SizedBox(height: 12),
            _BackupNotice(
              title: widget.failure!.problem == ConnectionProblem.permission
                  ? 'Let’s check backup access.'
                  : 'I couldn’t refresh your backups.',
              message: widget.failure!.problem == ConnectionProblem.permission
                  ? 'Check Datastore.Audit for the user, and its token if using one. Proxmox may also restrict individual backup volumes using privileges beyond audit access. Keep your read-only setup; recent backup activity is shown separately.'
                  : widget.failure!.message,
              action: TextButton(
                onPressed: () => showDialog<void>(
                  context: context,
                  builder: (_) => const ApiConnectionHelpDialog(),
                ),
                child: const Text('Connection help'),
              ),
            ),
          ],
          if (widget.blockedReason != null ||
              (snapshot != null && !widget.fresh)) ...[
            const SizedBox(height: 12),
            _BackupNotice(
              title: 'Backup data is not current.',
              message:
                  widget.blockedReason ??
                  'Refresh backups to check for changes. Last-known files stay visible.',
            ),
          ],
          if (snapshot?.partial == true) ...[
            const SizedBox(height: 12),
            const _BackupNotice(
              title: 'Some backup information is incomplete.',
              message:
                  'Invalid or duplicate records were skipped, or metadata was unavailable. This list may not include every backup.',
            ),
          ],
          if (snapshot != null) ...[
            const SizedBox(height: 14),
            if (files.isEmpty)
              _BackupNotice(
                title: snapshot.files.isEmpty
                    ? 'No backup files were returned.'
                    : 'No matching backups.',
                message: snapshot.files.isEmpty
                    ? 'Proxmox can hide backup volumes from read-only roles, even after a successful read. This does not prove the storage has no backups. Recent backup activity above is separate from this file list.'
                    : 'Try another file name or VM/LXC ID.',
              )
            else
              LayoutBuilder(
                builder: (context, constraints) {
                  final wide =
                      constraints.maxWidth >=
                      MediaQuery.textScalerOf(context).scale(760);
                  return wide
                      ? _BackupTable(
                          snapshot: snapshot,
                          files: files,
                          fresh: widget.fresh,
                          guests: widget.guests,
                        )
                      : Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            for (
                              var index = 0;
                              index < files.length;
                              index++
                            ) ...[
                              if (index > 0)
                                Divider(
                                  height: 1,
                                  thickness: 1,
                                  color: design.hairline,
                                ),
                              _BackupCard(
                                snapshot: snapshot,
                                backup: files[index],
                                fresh: widget.fresh,
                                guests: widget.guests,
                              ),
                            ],
                          ],
                        );
                },
              ),
          ],
        ],
      ),
    );
  }
}

class _BackupTable extends StatelessWidget {
  const _BackupTable({
    required this.snapshot,
    required this.files,
    required this.fresh,
    required this.guests,
  });
  final BackupSnapshot snapshot;
  final List<BackupFile> files;
  final bool fresh;
  final List<LiveGuest> guests;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    Widget header(String label) =>
        Text(label.toUpperCase(), style: design.label.copyWith(fontSize: 9.5));
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.only(bottom: 8),
          child: Row(
            children: [
              Expanded(flex: 6, child: header('Archive')),
              Expanded(flex: 2, child: header('Created')),
              Expanded(flex: 2, child: header('Size')),
              Expanded(flex: 2, child: header('Protection')),
              Expanded(flex: 2, child: header('Restore')),
            ],
          ),
        ),
        Divider(height: 1, thickness: 1, color: design.hairline),
        for (var index = 0; index < files.length; index++) ...[
          _BackupTableRow(
            snapshot: snapshot,
            backup: files[index],
            fresh: fresh,
            guests: guests,
          ),
          if (index < files.length - 1)
            Divider(height: 1, thickness: 1, color: design.hairline),
        ],
      ],
    );
  }
}

class _BackupTableRow extends StatelessWidget {
  const _BackupTableRow({
    required this.snapshot,
    required this.backup,
    required this.fresh,
    required this.guests,
  });
  final BackupSnapshot snapshot;
  final BackupFile backup;
  final bool fresh;
  final List<LiveGuest> guests;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final guest = _backupGuest(backup, guests);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Expanded(
            flex: 6,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SelectableText(
                  backup.name,
                  style: design.mono.copyWith(
                    color: design.ink,
                    fontSize: 11.5,
                  ),
                ),
                const SizedBox(height: 3),
                Text(
                  guest == null
                      ? backup.guestId == null
                            ? 'VM/LXC unavailable'
                            : 'VM/LXC ${backup.guestId}'
                      : '${guest.name} · '
                            '${guest.kind.shortLabel} ${guest.id}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: design.unit.copyWith(fontSize: 10),
                ),
              ],
            ),
          ),
          Expanded(
            flex: 2,
            child: Text(
              _backupDate(backup),
              style: design.mono.copyWith(fontSize: 10.5),
            ),
          ),
          Expanded(
            flex: 2,
            child: Text(
              _backupSize(backup),
              style: design.mono.copyWith(color: design.ink, fontSize: 11),
            ),
          ),
          Expanded(flex: 2, child: _Protection(backup: backup)),
          Expanded(
            flex: 2,
            child: Align(
              alignment: Alignment.centerLeft,
              child: BackupRestoreAction(
                target: snapshot.target,
                backup: backup,
                fresh: fresh,
                compact: true,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _BackupCard extends StatelessWidget {
  const _BackupCard({
    required this.snapshot,
    required this.backup,
    required this.fresh,
    required this.guests,
  });
  final BackupSnapshot snapshot;
  final BackupFile backup;
  final bool fresh;
  final List<LiveGuest> guests;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final guest = _backupGuest(backup, guests);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    SelectableText(
                      backup.name,
                      style: design.mono.copyWith(
                        color: design.ink,
                        fontSize: 11.5,
                      ),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      guest == null
                          ? backup.guestId == null
                                ? 'VM/LXC unavailable'
                                : 'VM/LXC ${backup.guestId}'
                          : '${guest.name} · '
                                '${guest.kind.shortLabel} ${guest.id}',
                      style: design.unit.copyWith(fontSize: 10),
                    ),
                  ],
                ),
              ),
              Flexible(child: _Protection(backup: backup)),
            ],
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 14,
            runSpacing: 4,
            children: [
              Text(
                _backupDate(backup),
                style: design.mono.copyWith(fontSize: 10.5),
              ),
              Text(
                _backupSize(backup),
                style: design.mono.copyWith(fontSize: 10.5, color: design.ink),
              ),
              if (backup.format != null)
                Text(backup.format!, style: design.unit.copyWith(fontSize: 10)),
            ],
          ),
          Align(
            alignment: Alignment.centerLeft,
            child: BackupRestoreAction(
              target: snapshot.target,
              backup: backup,
              fresh: fresh,
            ),
          ),
        ],
      ),
    );
  }
}

class _Protection extends StatelessWidget {
  const _Protection({required this.backup});
  final BackupFile backup;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    final (label, color, icon) = switch (backup.protected) {
      true => ('Protected', design.positive, Icons.lock_outline),
      false => ('Not protected', design.inkMuted, Icons.lock_open_outlined),
      null => ('Protection unknown', design.warning, Icons.help_outline),
    };
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Icon(icon, size: 14, color: color),
        const SizedBox(width: 5),
        Flexible(
          child: Text(
            label,
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
            style: design.unit.copyWith(color: color, fontSize: 10),
          ),
        ),
      ],
    );
  }
}

class _BackupNotice extends StatelessWidget {
  const _BackupNotice({
    required this.title,
    required this.message,
    this.action,
  });
  final String title, message;
  final Widget? action;

  @override
  Widget build(BuildContext context) {
    final design = HomeDesign.of(context);
    return Container(
      padding: const EdgeInsets.all(11),
      decoration: BoxDecoration(
        color: design.tileMuted,
        borderRadius: design.tileRadius,
        border: Border.all(color: design.hairline),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(title, style: design.title.copyWith(fontSize: 13)),
          const SizedBox(height: 5),
          Text(
            message,
            style: design.body.copyWith(fontSize: 11.5, color: design.inkMuted),
          ),
          if (action != null) ...[const SizedBox(height: 4), action!],
        ],
      ),
    );
  }
}

LiveGuest? _backupGuest(BackupFile backup, List<LiveGuest> guests) {
  for (final guest in guests) {
    if (guest.id == backup.guestId) return guest;
  }
  return null;
}

String _backupDate(BackupFile backup) => backup.createdAt == null
    ? 'Unavailable'
    : '${_day(backup.createdAt!)} ${_clock(backup.createdAt!)}';

String _backupSize(BackupFile backup) => backup.size != null
    ? bytes(backup.size)
    : backup.approximateSize != null
    ? '~${bytes(backup.approximateSize)}'
    : 'Unavailable';
