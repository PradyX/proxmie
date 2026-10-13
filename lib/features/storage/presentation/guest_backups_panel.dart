import 'package:proxmie/i18n/strings.g.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/backup_jobs_controller.dart';
import '../application/guest_backups_controller.dart';
import '../data/backup_job_parser.dart';
import '../domain/backup_job.dart';

/// Three separate facts, always labelled as such: stored archives, task
/// results and scheduled job settings. A job covering a guest is not proof a
/// backup exists, and an archive is not proof it can be restored.
class GuestBackupsPanel extends ConsumerWidget {
  const GuestBackupsPanel({
    super.key,
    required this.guest,
    required this.fresh,
  });
  final LiveGuest guest;
  final bool fresh;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final query = GuestBackupQuery(
      guest.connectionId,
      guest.node,
      guest.kind,
      guest.id,
    );
    final state = ref.watch(guestBackupsProvider(query));
    final jobs = ref.watch(backupJobsProvider);
    final coverage = <JobCoverage>[
      for (final job in jobs.jobs)
        if (job.covers(guest.id))
          JobCoverage(
            jobId: job.id,
            enabled: job.enabled,
            schedule: job.schedule,
            storage: job.storage,
            reason: switch (job.selection) {
              JobSelection.explicit => 'This VM or LXC is listed by ID',
              JobSelection.all =>
                'This job covers all guests, minus its listed exclusions',
              JobSelection.pool =>
                'Selected by pool ${job.pool ?? '—'}; membership can change',
            },
          ),
      // A pool-selected job may include this guest, but its dynamic membership
      // cannot be flattened into a fixed answer here.
      for (final job in jobs.jobs)
        if (job.selection == JobSelection.pool &&
            !job.excludes.contains(guest.id))
          JobCoverage(
            jobId: job.id,
            enabled: job.enabled,
            schedule: job.schedule,
            storage: job.storage,
            reason:
                'Selected by pool ${job.pool ?? '—'}; whether this VM or LXC is currently a member is not proven by this read',
          ),
    ];
    return CompanionPanel(
      title: 'Backups',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'Backup archives and server-owned schedules for this guest. Open Backups and recovery to manage its snapshots.',
          ),
          const SizedBox(height: 12),
          OutlinedButton(
            onPressed: () =>
                context.push('/home/backups?guest=${guest.routeId}'),
            child: Text(t.guestManagement.snapshots),
          ),
          Wrap(
            spacing: 10,
            runSpacing: 8,
            children: [
              StatusTag(
                label: state.checkedAt == null
                    ? 'Not read yet'
                    : '${state.files.length} visible archive${state.files.length == 1 ? '' : 's'}',
                icon: Icons.archive_outlined,
              ),
              if (state.checkedAt != null)
                StatusTag(
                  label:
                      'Read ${state.checkedAt!.toLocal().toString().split('.').first}',
                  icon: Icons.history,
                ),
              if (state.checked.isNotEmpty)
                StatusTag(
                  label: 'Checked · ${state.checked.join(', ')}',
                  icon: Icons.storage_outlined,
                ),
              if (state.skipped.isNotEmpty)
                StatusTag(
                  label: 'Unavailable · ${state.skipped.join(', ')}',
                  icon: Icons.report_outlined,
                  warning: true,
                ),
            ],
          ),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            key: const Key('guest-backups-refresh'),
            onPressed: state.canRead && !state.loading
                ? () => ref.read(guestBackupsProvider(query).notifier).refresh()
                : null,
            icon: const Icon(Icons.refresh),
            label: const Text('Refresh this VM or LXC’s backups'),
          ),
          if (state.loading) ...[
            const SizedBox(height: 10),
            const LinearProgressIndicator(),
          ],
          if (state.blockedReason != null) ...[
            const SizedBox(height: 10),
            Text(state.blockedReason!),
          ],
          if (state.failure != null) ...[
            const SizedBox(height: 10),
            Text(state.failure!.message),
          ],
          if (state.checkedAt != null) ...[
            const SizedBox(height: 16),
            if (state.files.isEmpty)
              const Text(
                'No stored archive was returned for this VM or LXC. Proxmox can hide individual backup volumes from read-only roles, so this does not prove no backup exists.',
              )
            else
              for (final file in state.files)
                Padding(
                  padding: const EdgeInsets.only(bottom: 12),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      SelectableText(
                        file.name,
                        style: Theme.of(context).textTheme.titleMedium,
                      ),
                      Text(
                        [
                          if (file.createdAt != null)
                            'Created ${file.createdAt!.toLocal().toString().split('.').first}',
                          'Size ${file.size != null
                              ? bytes(file.size)
                              : file.approximateSize != null
                              ? 'approximately ${bytes(file.approximateSize)}'
                              : 'unavailable'}',
                          'Format ${file.format ?? 'unavailable'}',
                          switch (file.protected) {
                            true => 'Protected',
                            false => 'Not protected',
                            null => 'Protection unknown',
                          },
                        ].join(' · '),
                      ),
                    ],
                  ),
                ),
          ],
          const SizedBox(height: 8),
          Text(
            'A VM/LXC ID can be reused after a deletion, so an old archive with this number may belong to an earlier guest.',
            style: Theme.of(context).textTheme.bodySmall,
          ),
          const Divider(height: 32),
          Text(
            'Scheduled coverage',
            style: Theme.of(context).textTheme.titleMedium,
          ),
          const SizedBox(height: 8),
          if (jobs.blockedReason != null)
            Text(
              '${jobs.blockedReason!} Coverage stays unknown rather than “not scheduled”.',
            )
          else if (jobs.loading && jobs.checkedAt == null)
            const Text('Reading the server’s backup jobs…')
          else if (coverage.isEmpty)
            Text(
              'No visible backup job includes this VM or LXC. ${jobs.checkedAt == null ? 'Job visibility has not been read yet.' : 'Missing job visibility means coverage is unknown, not that nothing is scheduled.'}',
            )
          else
            for (final job in coverage)
              Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: 10,
                      runSpacing: 6,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        StatusTag(
                          label: job.enabled ? 'Enabled' : 'Disabled',
                          icon: job.enabled
                              ? Icons.toggle_on_outlined
                              : Icons.toggle_off_outlined,
                          warning: !job.enabled,
                        ),
                        Text(job.jobId),
                      ],
                    ),
                    Text(
                      '${BackupJobParser.explain(job.schedule)} · ${job.schedule} · ${job.storage}',
                    ),
                    Text(job.reason),
                    TextButton(
                      onPressed: () => context.push(
                        '/home/backups/${Uri.encodeComponent(job.jobId)}',
                      ),
                      child: const Text('Review this job'),
                    ),
                  ],
                ),
              ),
          if (jobs.jobs.isNotEmpty || jobs.checkedAt != null)
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                onPressed: () => context.push('/home/backups'),
                icon: const Icon(Icons.schedule_outlined),
                label: const Text('All backup jobs'),
              ),
            ),
          if (!fresh) ...[
            const SizedBox(height: 8),
            const Text(
              'Refresh the VM or LXC first: the covered node and its storage are rechecked from a current read.',
            ),
          ],
        ],
      ),
    );
  }
}
