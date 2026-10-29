import 'backup_guest_actions.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/domain/inventory_format.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/backup_controller.dart';
import 'backup_activity_list.dart';
import 'restore_dialog.dart';
import 'restore_monitor.dart';
import '../domain/storage.dart';

class StoragePage extends ConsumerWidget {
  const StoragePage({super.key, this.node, this.storage});
  final String? node, storage;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return LiveInventoryFrame(
      title: storage == null ? 'Room for your lab.' : storage!,
      subtitle: storage == null
          ? 'Storage capacity and a closer look at your backups.'
          : 'Storage on $node · read-only',
      back: storage == null ? '/home' : '/home/storage',
      builder: (data, fresh) =>
          _contents(context, data.storages, data.nodes, fresh),
    );
  }

  Widget _contents(
    BuildContext context,
    List<StorageMount> mounts,
    List<LiveNode> nodes,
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
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _StorageCard(mount: mount, fresh: fresh && nodeOnline, smart: true),
          const SizedBox(height: 24),
          if (!mount.supportsBackups)
            const MessagePanel(
              title: 'This storage is for other content.',
              message:
                  'Backup content is not enabled on this mount. Choose a storage with the backup category to browse backup files.',
              icon: Icons.info_outline,
            )
          else
            _LiveBackups(target: mount.target),
        ],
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
    this.smart = false,
  });
  final StorageMount mount;
  final bool fresh, open;

  /// The drive's own screen offers SMART, because that read belongs to a
  /// device, not to a row in a list of mounts.
  final bool smart;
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
              onPressed: () => context.go(mount.target.route),
              icon: const Icon(Icons.arrow_forward),
              label: Text(
                mount.supportsBackups ? 'View backups' : 'Storage details',
              ),
            ),
          ),
        if (smart)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              key: const Key('storage-smart'),
              onPressed: () => context.push('${mount.target.route}/smart'),
              icon: const Icon(Icons.monitor_heart_outlined),
              label: const Text('SMART data'),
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

class _LiveBackups extends ConsumerWidget {
  const _LiveBackups({required this.target});
  final StorageTarget target;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(backupProvider(target));
    final activity = ref.watch(backupActivityProvider(target));
    // Restore tracking lives and dies with this screen: a restore accepted
    // here is polled while it is on screen, and never anywhere else.
    return RestoreMonitor(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          BackupGuestActions(
            node: target.node,
            defaultStorage: target.storage,
            showArchiveLinks: false,
          ),
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: () => context.push('/home/backups'),
              icon: const Icon(Icons.schedule_outlined),
              label: Text(t.guestManagement.backupSchedules),
            ),
          ),
          const SizedBox(height: 16),
          BackupActivityList(
            snapshot: activity.snapshot,
            fresh: activity.fresh,
            loading: activity.loading,
            failure: activity.failure,
            blockedReason: activity.blockedReason,
            onRefresh: activity.canRead && !activity.loading
                ? () => ref
                      .read(backupActivityProvider(target).notifier)
                      .refresh()
                : null,
          ),
          const SizedBox(height: 24),
          _BackupList(
            snapshot: state.snapshot,
            fresh: state.fresh,
            loading: state.loading,
            failure: state.failure,
            blockedReason: state.blockedReason,
            onRefresh: state.canRead && !state.loading
                ? () => ref.read(backupProvider(target).notifier).refresh()
                : null,
          ),
        ],
      ),
    );
  }
}

class _BackupList extends StatefulWidget {
  const _BackupList({
    this.snapshot,
    required this.fresh,
    this.loading = false,
    this.failure,
    this.blockedReason,
    this.onRefresh,
  });
  final BackupSnapshot? snapshot;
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
    final search = TextField(
      key: const Key('backup-search'),
      onChanged: (value) => setState(() => query = value),
      decoration: const InputDecoration(
        labelText: 'Find a backup by file or VM/LXC ID',
        prefixIcon: Icon(Icons.search),
      ),
    );
    final refresh = OutlinedButton.icon(
      key: const Key('backup-refresh'),
      onPressed: widget.onRefresh,
      icon: const Icon(Icons.refresh),
      label: const Text('Refresh backups'),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // The list is a working surface: what was read and when, then the one
        // row that finds a file and refreshes the read that found it.
        if (snapshot != null) ...[
          Text('${snapshot.files.length} visible backup files'),
          Text(
            '${widget.fresh ? 'Loaded' : 'Last successful read'} ${snapshot.checkedAt.toLocal().toString().split('.').first}',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
        const SizedBox(height: 12),
        if (snapshot == null)
          Align(alignment: Alignment.centerLeft, child: refresh)
        else
          FieldWithAction(field: search, action: refresh),

        if (widget.loading) ...[
          const SizedBox(height: 12),
          const LinearProgressIndicator(),
        ],
        if (widget.failure != null) ...[
          const SizedBox(height: 16),
          MessagePanel(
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
          const SizedBox(height: 16),
          MessagePanel(
            title: 'Backup data is not current.',
            message:
                widget.blockedReason ??
                'Refresh backups to check for changes. Last-known files stay visible.',
          ),
        ],
        if (snapshot?.partial == true) ...[
          const SizedBox(height: 16),
          const MessagePanel(
            title: 'Some backup information is incomplete.',
            message:
                'Invalid or duplicate records were skipped, or metadata was unavailable. This list may not include every backup.',
          ),
        ],
        if (snapshot != null) ...[
          const SizedBox(height: 16),
          if (files.isEmpty)
            MessagePanel(
              title: snapshot.files.isEmpty
                  ? 'No backup files were returned.'
                  : 'No matching backups.',
              message: snapshot.files.isEmpty
                  ? 'Proxmox can hide backup volumes from read-only roles, even after a successful read. This does not prove the storage has no backups. Recent backup activity above is separate from this file list.'
                  : 'Try another file name or VM/LXC ID.',
              icon: Icons.backup_outlined,
            ),
          for (final backup in files) ...[
            CompanionPanel(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SelectableText(
                    backup.name,
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    children: [
                      StatusTag(
                        label: backup.guestId == null
                            ? 'VM/LXC ID unavailable'
                            : 'VM/LXC ${backup.guestId}',
                        icon: Icons.widgets_outlined,
                      ),
                      StatusTag(
                        label: switch (backup.protected) {
                          true => 'Protected',
                          false => 'Not protected',
                          null => 'Protection unknown',
                        },
                        icon: Icons.shield_outlined,
                      ),
                    ],
                  ),
                  DetailLine(
                    'Created',
                    backup.createdAt?.toLocal().toString().split('.').first ??
                        'Unavailable',
                  ),
                  DetailLine(
                    'Size',
                    backup.size != null
                        ? bytes(backup.size)
                        : backup.approximateSize != null
                        ? 'Approximately ${bytes(backup.approximateSize)}'
                        : 'Unavailable',
                  ),
                  DetailLine('Format', backup.format ?? 'Unavailable'),
                  BackupRestoreAction(
                    target: snapshot.target,
                    backup: backup,
                    fresh: widget.fresh,
                  ),
                ],
              ),
            ),
            const SizedBox(height: 16),
          ],
        ],
      ],
    );
  }
}
