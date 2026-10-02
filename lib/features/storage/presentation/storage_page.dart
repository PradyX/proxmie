import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/companion/presentation/inventory_gate.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/backup_controller.dart';
import 'backup_activity_list.dart';
import '../data/demo_storage.dart';
import '../domain/storage.dart';

class StoragePage extends ConsumerWidget {
  const StoragePage({super.key, this.node, this.storage});
  final String? node, storage;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final profile = ref.watch(companionProvider).activeProfile;
    if (profile?.isDemo == false) {
      return LiveInventoryFrame(
        title: storage == null ? 'Room for your lab.' : storage!,
        subtitle: storage == null
            ? 'Storage capacity and a closer look at your backups.'
            : 'Storage on $node · read-only',
        back: storage == null ? '/home' : '/home/storage',
        builder: (data, fresh) =>
            _contents(context, data.storages, data.nodes, fresh, false),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () =>
                context.go(storage == null ? '/home' : '/home/storage'),
            icon: const Icon(Icons.arrow_back),
            label: Text(storage == null ? 'Home' : 'All storage'),
          ),
        ),
        PageHeading(
          title: storage ?? 'Room for your lab.',
          subtitle: 'Demo storage and backups · sample values only.',
        ),
        InventoryGate(
          child: profile == null
              ? const SizedBox.shrink()
              : _contents(
                  context,
                  DemoStorage.mounts(profile.id),
                  const [],
                  ref.watch(companionProvider).scenario.isCurrent,
                  true,
                ),
        ),
      ],
    );
  }

  Widget _contents(
    BuildContext context,
    List<StorageMount> mounts,
    List<LiveNode> nodes,
    bool fresh,
    bool demo,
  ) {
    if (storage != null) {
      final matches = mounts.where(
        (s) => s.target.node == node && s.target.storage == storage,
      );
      if (matches.isEmpty) {
        return const MessagePanel(
          title: 'This storage is not visible.',
          message:
              'It may have been removed, moved, or hidden by your token’s permissions. Return to All storage and refresh.',
        );
      }
      final mount = matches.first;
      final nodeOnline =
          demo ||
          nodes.any((n) => n.name == node && n.status == NodeStatus.online);
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _StorageCard(mount: mount, fresh: fresh && nodeOnline),
          const SizedBox(height: 24),
          if (!mount.supportsBackups)
            const MessagePanel(
              title: 'This storage is for other content.',
              message:
                  'Backup content is not enabled on this mount. Choose a storage with the backup category to browse backup files.',
              icon: Icons.info_outline,
            )
          else if (demo)
            Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                BackupActivityList(
                  snapshot: DemoStorage.activity(mount.target),
                  fresh: fresh,
                  demo: true,
                ),
                const SizedBox(height: 24),
                _BackupList(
                  snapshot: DemoStorage.backups(mount.target),
                  fresh: fresh,
                  demo: true,
                ),
              ],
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
            'Check Datastore.Audit for the user and its API token. An empty list does not prove the server has no storage.',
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
        const CompanionPanel(
          child: Text(
            'Choose a storage to see its backup files. Shared storage appears once per node; capacities are shown separately.',
          ),
        ),
        const SizedBox(height: 16),
        for (final mount in mounts) ...[
          _StorageCard(
            mount: mount,
            fresh:
                fresh &&
                (demo ||
                    nodes.any(
                      (n) =>
                          n.name == mount.target.node &&
                          n.status == NodeStatus.online,
                    )),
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
      ],
    ),
  );
}

class _LiveBackups extends ConsumerWidget {
  const _LiveBackups({required this.target});
  final StorageTarget target;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(backupProvider(target));
    final activity = ref.watch(backupActivityProvider(target));
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        BackupActivityList(
          snapshot: activity.snapshot,
          fresh: activity.fresh,
          loading: activity.loading,
          failure: activity.failure,
          blockedReason: activity.blockedReason,
          onRefresh: activity.canRead && !activity.loading
              ? () =>
                    ref.read(backupActivityProvider(target).notifier).refresh()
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
    );
  }
}

class _BackupList extends StatefulWidget {
  const _BackupList({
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
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        CompanionPanel(
          title: 'A place to look back.',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Backup files visible to your token on this storage. The list loads when opened; refresh it when you need an update.',
              ),
              const SizedBox(height: 8),
              const Text(
                'A file in this list does not confirm restore readiness. Complete job history, retention and integrity checks are not available here yet.',
              ),
              const SizedBox(height: 12),
              if (snapshot != null) ...[
                Text(
                  '${snapshot.files.length} visible backup files${widget.demo ? ' · Demo' : ''}',
                ),
                Text(
                  '${widget.fresh ? 'Loaded' : 'Last successful read'} ${snapshot.checkedAt.toLocal().toString().split('.').first}',
                ),
              ],
              if (!widget.demo) ...[
                const SizedBox(height: 12),
                OutlinedButton.icon(
                  key: const Key('backup-refresh'),
                  onPressed: widget.onRefresh,
                  icon: const Icon(Icons.refresh),
                  label: const Text('Refresh backups'),
                ),
              ],
              if (widget.loading) ...[
                const SizedBox(height: 12),
                const LinearProgressIndicator(),
              ],
            ],
          ),
        ),
        if (widget.failure != null) ...[
          const SizedBox(height: 16),
          MessagePanel(
            title: widget.failure!.problem == ConnectionProblem.permission
                ? 'Let’s check backup access.'
                : 'I couldn’t refresh your backups.',
            message: widget.failure!.problem == ConnectionProblem.permission
                ? 'Check Datastore.Audit for the user and its token. Proxmox may also restrict individual backup volumes using privileges beyond audit access. Keep your read-only setup; recent backup activity is shown separately.'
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
          TextField(
            key: const Key('backup-search'),
            onChanged: (value) => setState(() => query = value),
            decoration: const InputDecoration(
              labelText: 'Find a backup by file or VM/LXC ID',
              prefixIcon: Icon(Icons.search),
            ),
          ),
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
