import 'package:proxmie/i18n/strings.g.dart';
import 'backup_guest_actions.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/backup_jobs_controller.dart';
import '../data/backup_job_parser.dart';
import '../domain/backup_job.dart';

class BackupJobsPage extends ConsumerWidget {
  const BackupJobsPage({super.key, this.initialGuest});
  final String? initialGuest;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(backupJobsProvider);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/home'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('Home'),
          ),
        ),
        PageHeading(
          title: t.guestManagement.backupPage,
          subtitle: t.guestManagement.backupPageHint,
        ),
        BackupGuestActions(initialGuest: initialGuest),
        CompanionPanel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'Reading jobs needs Sys.Audit at /. Editing one needs Sys.Modify at /, plus Datastore.Allocate on the current or new destination, which is broader than a guest-only role. Proxmie never changes ACLs and never recommends blanket Administrator access.',
              ),
              const SizedBox(height: 8),
              const Text(
                'Only jobs with a modern calendar schedule are listed. A job that uses legacy starttime/dow fields stays untouched in Proxmox and is not shown here.',
              ),
              const SizedBox(height: 12),
              if (state.checkedAt != null)
                Text(
                  'Read ${state.checkedAt!.toLocal().toString().split('.').first} · ${state.jobs.length} visible job${state.jobs.length == 1 ? '' : 's'}',
                ),
              const SizedBox(height: 12),
              OutlinedButton.icon(
                key: const Key('backup-jobs-refresh'),
                onPressed: state.blockedReason == null && !state.loading
                    ? () => ref.read(backupJobsProvider.notifier).refresh()
                    : null,
                icon: const Icon(Icons.refresh),
                label: const Text('Refresh jobs'),
              ),
              if (state.loading) ...[
                const SizedBox(height: 10),
                const LinearProgressIndicator(),
              ],
            ],
          ),
        ),
        const SizedBox(height: 16),
        if (state.blockedReason != null)
          MessagePanel(
            title: 'Jobs are not readable right now.',
            message:
                '${state.blockedReason!} Missing visibility means coverage is unknown, not that nothing is scheduled.',
          ),
        if (state.failure != null) ...[
          MessagePanel(
            title: state.failure!.problem == ConnectionProblem.permission
                ? 'Let’s check job access.'
                : 'I couldn’t read the backup jobs.',
            message: state.failure!.problem == ConnectionProblem.permission
                ? 'Upstream checks Sys.Audit at / for the job list and details. Keep your read-only setup; Proxmie does not request more access to fill this screen.'
                : state.failure!.message,
          ),
          const SizedBox(height: 16),
        ],
        if (state.checkedAt != null && state.jobs.isEmpty)
          const MessagePanel(
            title: 'No backup jobs were returned.',
            message:
                'This sign-in sees no cluster backup jobs. It may have none, or your role may hide them; an empty list never proves there are no schedules.',
            icon: Icons.schedule_outlined,
          ),
        for (final job in state.jobs) ...[
          _JobCard(job: job),
          const SizedBox(height: 16),
        ],
      ],
    );
  }
}

class _JobCard extends StatelessWidget {
  const _JobCard({required this.job});
  final BackupJob job;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Wrap(
          spacing: 12,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Text(job.id, style: Theme.of(context).textTheme.titleLarge),
            StatusTag(
              label: job.enabled ? 'Enabled' : 'Disabled',
              icon: job.enabled
                  ? Icons.toggle_on_outlined
                  : Icons.toggle_off_outlined,
              warning: !job.enabled,
            ),
            StatusTag(label: job.node ?? 'All nodes', icon: Icons.dns_outlined),
            if (job.rootOnlyScript)
              const StatusTag(
                label: 'Root-only script · editing unavailable',
                icon: Icons.lock_outline,
                warning: true,
              ),
          ],
        ),
        const SizedBox(height: 10),
        Text(
          'Schedule · ${job.schedule} — ${BackupJobParser.explain(job.schedule)}',
        ),
        Text(
          job.nextRun == null
              ? 'Next run · ${job.enabled ? 'the server reported no next run' : 'not scheduled while disabled'}'
              : 'Next run · ${job.nextRun!.toLocal().toString().split('.').first} (server-computed${job.nextRunTimezone == null ? '' : ' · ${job.nextRunTimezone}'})',
        ),
        Text('Storage · ${job.storage}'),
        Text(
          'Mode · ${job.mode ?? 'server default'} · Compression · ${job.compression ?? 'server default'}',
        ),
        Text('Retention · ${job.retention.label}'),
        Text('Coverage · ${_selection(job)}'),
        if (job.notificationMode != null)
          Text('Notification mode · ${job.notificationMode}'),
        if (job.repeatMissed != null)
          Text('Repeat missed · ${job.repeatMissed! ? 'yes' : 'no'}'),
        if (job.comment != null) Text('Comment · ${job.comment}'),
        const SizedBox(height: 8),
        Align(
          alignment: Alignment.centerLeft,
          child: FilledButton.icon(
            key: Key('backup-job-open-${job.id}'),
            onPressed: () =>
                context.push('/home/backups/${Uri.encodeComponent(job.id)}'),
            icon: const Icon(Icons.edit_outlined),
            label: const Text('Review and edit this job'),
          ),
        ),
      ],
    ),
  );

  String _selection(BackupJob job) => switch (job.selection) {
    JobSelection.explicit =>
      '${job.vmids.length} listed VM/LXC${job.vmids.length == 1 ? '' : 's'}${job.excludes.isEmpty ? '' : ' · ${job.excludes.length} excluded'}',
    JobSelection.all =>
      'All guests${job.excludes.isEmpty ? '' : ' except ${job.excludes.join(', ')}'} (future guests included)',
    JobSelection.pool => 'Pool ${job.pool ?? '—'} (membership can change)',
  };
}

/// Editing one existing job. Add, remove, run-now, restore, archive deletion
/// and manual pruning stay outside this screen on purpose.
class BackupJobPage extends ConsumerStatefulWidget {
  const BackupJobPage({super.key, required this.id});
  final String id;
  @override
  ConsumerState<BackupJobPage> createState() => _BackupJobPageState();
}

class _BackupJobPageState extends ConsumerState<BackupJobPage> {
  final _lease = Object();
  // Captured while the widget is alive: a ConsumerState's ref is unusable
  // during dispose, and the lease must still be released.
  late final BackupJobEditor _editor;
  final _schedule = TextEditingController();
  final _node = TextEditingController();
  final _storage = TextEditingController();
  final _vmids = TextEditingController();
  final _keepLast = TextEditingController();
  final _keepDaily = TextEditingController();
  String? _loadedFor;

  @override
  void initState() {
    super.initState();
    _editor = ref.read(backupJobEditorProvider(widget.id).notifier);
    _editor.setVisible(_lease, true);
  }

  @override
  void dispose() {
    final editor = _editor;
    final lease = _lease;
    // Releasing the lease resets the editor's state; do that after the frame,
    // since modifying a provider inside dispose() is not allowed.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      editor.setVisible(lease, false);
    });
    for (final controller in [
      _schedule,
      _node,
      _storage,
      _vmids,
      _keepLast,
      _keepDaily,
    ]) {
      controller.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(backupJobEditorProvider(widget.id));
    final job = state.job, draft = state.draft;
    if (job != null && draft != null && _loadedFor != job.id + job.schedule) {
      if (_loadedFor == null) {
        _schedule.text = draft.schedule;
        _node.text = draft.node;
        _storage.text = draft.storage;
        _vmids.text = (draft.vmids.toList()..sort()).join(',');
        _keepLast.text = draft.retention.keepLast?.toString() ?? '';
        _keepDaily.text = draft.retention.keepDaily?.toString() ?? '';
      }
      _loadedFor = job.id + job.schedule;
    }
    final changed = ref
        .read(backupJobEditorProvider(widget.id).notifier)
        .changedFields();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/home/backups'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('All backup jobs'),
          ),
        ),
        PageHeading(
          title: job?.id ?? widget.id,
          subtitle:
              'This is one shared, server-owned job. Editing it from here changes the schedule for every guest it covers, not only one VM or LXC.',
        ),
        if (state.loading && job == null)
          const MessagePanel(
            title: 'Reading this job…',
            message: 'Proxmie reads the exact job before offering any change.',
            busy: true,
          ),
        if (state.failure != null) ...[
          MessagePanel(
            title: 'This job could not be read.',
            message:
                '${state.failure!.message} Editing stays unavailable until it can be read again.',
          ),
          const SizedBox(height: 16),
        ],
        if (job != null && draft != null) ...[
          if (job.rootOnlyScript) ...[
            const MessagePanel(
              title: 'This job uses a root-only script.',
              message:
                  'Proxmie cannot verify what that script does, so this job stays visible but is not editable here. Change it in Proxmox.',
              icon: Icons.lock_outline,
            ),
            const SizedBox(height: 16),
          ],
          CompanionPanel(
            title: 'Current settings',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text('Coverage · ${_coverage(job)}'),
                Text('Retention · ${job.retention.label}'),
                if (job.retentionUnsupported)
                  const Text(
                    'This job’s retention uses a form Proxmie does not rewrite. It is shown as-is and stays untouched by any save here.',
                  ),
                if (job.pool != null)
                  Text(
                    'Pool selection · ${job.pool} (pool changes are not editable here)',
                  ),
                if (job.repeatMissed != null)
                  Text(
                    'Repeat missed · ${job.repeatMissed! ? 'yes' : 'no'} (editable once reviewed)',
                  ),
                if (job.notificationMode != null)
                  Text(
                    'Notification mode · ${job.notificationMode} (shown only; not edited here)',
                  ),
              ],
            ),
          ),
          const SizedBox(height: 16),
          CompanionPanel(
            title: 'Change this job',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  key: const Key('job-enabled'),
                  value: draft.enabled,
                  onChanged: job.rootOnlyScript
                      ? null
                      : (value) => _update((d) => d.enabled = value),
                  title: const Text('Job enabled'),
                  subtitle: Text(
                    draft.enabled
                        ? 'The Proxmox scheduler may start this job at its next run.'
                        : 'Disabling leaves these guests without this schedule. Server runs may still prune older eligible backups under its retention rules.',
                  ),
                ),
                TextField(
                  key: const Key('job-schedule'),
                  controller: _schedule,
                  enabled: !job.rootOnlyScript,
                  onChanged: (value) => _update((d) => d.schedule = value),
                  decoration: InputDecoration(
                    labelText: 'Schedule expression',
                    helperText:
                        '${BackupJobParser.explain(draft.schedule)} · kept exactly as stored, including custom expressions',
                  ),
                ),
                const SizedBox(height: 14),
                TextField(
                  key: const Key('job-node'),
                  controller: _node,
                  enabled: !job.rootOnlyScript,
                  onChanged: (value) => _update((d) => d.node = value),
                  decoration: const InputDecoration(
                    labelText: 'Node scope',
                    helperText:
                        'Leave empty for all nodes. A single node limits where this job may run.',
                  ),
                ),
                const SizedBox(height: 14),
                TextField(
                  key: const Key('job-storage'),
                  controller: _storage,
                  enabled: !job.rootOnlyScript,
                  onChanged: (value) => _update((d) => d.storage = value),
                  decoration: const InputDecoration(
                    labelText: 'Destination storage',
                    helperText:
                        'Upstream also checks Datastore.Allocate on the current and new destination.',
                  ),
                ),
                const SizedBox(height: 14),
                SegmentedButton<JobSelection>(
                  segments: const [
                    ButtonSegment(
                      value: JobSelection.explicit,
                      label: Text('Listed IDs'),
                    ),
                    ButtonSegment(
                      value: JobSelection.all,
                      label: Text('All guests'),
                    ),
                  ],
                  selected: {draft.selection},
                  onSelectionChanged:
                      job.rootOnlyScript || job.selection == JobSelection.pool
                      ? null
                      : (value) => _update((d) => d.selection = value.first),
                ),
                if (draft.selection == JobSelection.explicit)
                  Padding(
                    padding: const EdgeInsets.only(top: 14),
                    child: TextField(
                      key: const Key('job-vmids'),
                      controller: _vmids,
                      enabled: !job.rootOnlyScript,
                      onChanged: (value) => _update(
                        (d) => d.vmids = {
                          for (final part in value.split(','))
                            if (int.tryParse(part.trim()) != null)
                              int.parse(part.trim()),
                        },
                      ),
                      decoration: const InputDecoration(
                        labelText: 'Included VM/LXC IDs',
                        helperText: 'Comma separated, e.g. 100,101',
                      ),
                    ),
                  )
                else
                  const Padding(
                    padding: EdgeInsets.only(top: 14),
                    child: Text(
                      'All guests, including ones created later. Existing exclusions are preserved.',
                    ),
                  ),
                const SizedBox(height: 14),
                if (!job.retentionUnsupported) ...[
                  const Text('Retention overrides'),
                  const SizedBox(height: 8),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          key: const Key('job-keep-last'),
                          controller: _keepLast,
                          enabled: !job.rootOnlyScript,
                          keyboardType: TextInputType.number,
                          onChanged: (value) => _update(
                            (d) => d.retention = JobRetention(
                              keepLast: int.tryParse(value.trim()),
                              keepDaily: d.retention.keepDaily,
                              keepWeekly: d.retention.keepWeekly,
                              keepMonthly: d.retention.keepMonthly,
                              keepYearly: d.retention.keepYearly,
                              keepAll: false,
                            ),
                          ),
                          decoration: const InputDecoration(
                            labelText: 'keep-last',
                            helperText: 'Empty leaves the storage default',
                          ),
                        ),
                      ),
                      const SizedBox(width: 16),
                      Expanded(
                        child: TextField(
                          key: const Key('job-keep-daily'),
                          controller: _keepDaily,
                          enabled: !job.rootOnlyScript,
                          keyboardType: TextInputType.number,
                          onChanged: (value) => _update(
                            (d) => d.retention = JobRetention(
                              keepLast: d.retention.keepLast,
                              keepDaily: int.tryParse(value.trim()),
                              keepWeekly: d.retention.keepWeekly,
                              keepMonthly: d.retention.keepMonthly,
                              keepYearly: d.retention.keepYearly,
                              keepAll: false,
                            ),
                          ),
                          decoration: const InputDecoration(
                            labelText: 'keep-daily',
                          ),
                        ),
                      ),
                    ],
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 16),
          CompanionPanel(
            title: 'Before and after',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (changed.isEmpty)
                  const Text(
                    'Nothing has changed yet. Proxmie sends only the fields you actually change.',
                  )
                else ...[
                  for (final entry in changed.entries)
                    Text('${entry.key} → ${_describe(entry.key, entry.value)}'),
                  const SizedBox(height: 10),
                  if (changed.containsKey('enabled'))
                    Text(
                      'Enabling or disabling changes what the Proxmox scheduler does next; it is not a backup run now.',
                    ),
                  if (changed.containsKey('prune-backups'))
                    const Text(
                      'A reduced retention means later server runs may prune older eligible backups. It is not an immediate prune.',
                    ),
                  if (changed.containsKey('all'))
                    const Text(
                      'All-guest selection can include guests created later.',
                    ),
                  const Text(
                    'A save confirms the configuration the server reads back. It does not prove a backup ran or can be restored.',
                  ),
                ],
                const SizedBox(height: 14),
                FilledButton.icon(
                  key: const Key('job-save'),
                  onPressed: state.canSave ? () => _save() : null,
                  icon: const Icon(Icons.save_outlined),
                  label: const Text('Review and save'),
                ),
                if (state.saving) ...[
                  const SizedBox(height: 10),
                  const LinearProgressIndicator(),
                ],
              ],
            ),
          ),
        ],
        if (state.message != null) ...[
          const SizedBox(height: 16),
          MessagePanel(
            title: state.readBack ? 'Saved' : 'Check this result.',
            message: state.message!,
          ),
        ],
      ],
    );
  }

  String _coverage(BackupJob job) => switch (job.selection) {
    JobSelection.explicit =>
      '${job.vmids.length} listed guest(s)${job.excludes.isEmpty ? '' : ' · excluding ${job.excludes.join(', ')}'}',
    JobSelection.all =>
      'All guests${job.excludes.isEmpty ? '' : ' except ${job.excludes.join(', ')}'}',
    JobSelection.pool => 'Pool ${job.pool ?? '—'}',
  };

  String _describe(String key, Object? value) => switch (key) {
    'enabled' => (value == 1) ? 'enabled' : 'disabled',
    'prune-backups' => BackupJobParser.retention(value).retention.label,
    _ => '$value',
  };

  void _update(void Function(BackupJobDraft draft) change) {
    ref.read(backupJobEditorProvider(widget.id).notifier).update(change);
    setState(() {});
  }

  Future<void> _save() async {
    final job = ref.read(backupJobEditorProvider(widget.id)).job;
    final changed = ref
        .read(backupJobEditorProvider(widget.id).notifier)
        .changedFields();
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        scrollable: true,
        title: Text('Save ${widget.id}?'),
        content: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              '${ref.read(companionProvider).activeProfile?.name ?? 'This server'} · job ${widget.id}',
            ),
            if (job != null) Text('Currently covers ${_coverage(job)}'),
            const SizedBox(height: 12),
            for (final entry in changed.entries)
              Text('${entry.key} → ${_describe(entry.key, entry.value)}'),
            const SizedBox(height: 12),
            const Text(
              'This changes a shared server-owned schedule for every guest it covers. Proxmox remains the owner of when it runs.',
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            key: const Key('job-save-confirm'),
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Save these fields once'),
          ),
        ],
      ),
    );
    if (confirmed == true) {
      await ref.read(backupJobEditorProvider(widget.id).notifier).save();
    }
  }
}
