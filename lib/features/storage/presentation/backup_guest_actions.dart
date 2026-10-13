import 'package:proxmie/features/storage/domain/storage.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';
import 'package:proxmie/features/guest_management/domain/guest_snapshot.dart';
import 'package:proxmie/features/guest_management/presentation/guest_change_widgets.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';

class BackupGuestActions extends ConsumerStatefulWidget {
  const BackupGuestActions({
    super.key,
    this.initialGuest,
    this.node,
    this.defaultStorage,
    this.showArchiveLinks = true,
  });
  final String? node, defaultStorage;
  final bool showArchiveLinks;
  final String? initialGuest;
  @override
  ConsumerState<BackupGuestActions> createState() => _BackupGuestActionsState();
}

class _BackupGuestActionsState extends ConsumerState<BackupGuestActions> {
  String? selected;
  @override
  void initState() {
    super.initState();
    selected = widget.initialGuest;
  }

  @override
  Widget build(BuildContext context) {
    final inventory = ref.watch(liveInventoryProvider).snapshot;
    final guests =
        inventory?.guests
            .where(
              (g) =>
                  !g.template && (widget.node == null || g.node == widget.node),
            )
            .toList() ??
        <LiveGuest>[];
    final guest = guests.where((g) => g.routeId == selected).firstOrNull;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        CompanionPanel(
          child: DropdownButtonFormField<String>(
            key: ValueKey('backup-guests/${inventory?.connectionId}/$selected'),
            initialValue: guest?.routeId,
            decoration: InputDecoration(
              labelText: t.guestManagement.selectGuest,
            ),
            isExpanded: true,
            items: guests
                .map(
                  (g) => DropdownMenuItem(
                    value: g.routeId,
                    child: Text(
                      '${g.name} · ${g.id} · ${g.node}',
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                )
                .toList(),
            onChanged: (v) => setState(() => selected = v),
          ),
        ),
        if (guest != null) ...[
          const SizedBox(height: 16),
          GuestSnapshotsPanel(
            key: ValueKey('snapshots/${guest.key}/${guest.node}'),
            guest: guest,
          ),
          const SizedBox(height: 16),
          GuestBackupNowPanel(
            key: ValueKey('backup-now/${guest.key}/${guest.node}'),
            guest: guest,
            defaultStorage: widget.defaultStorage,
          ),
          const SizedBox(height: 16),
          if (widget.showArchiveLinks)
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (final mount in inventory!.storages.where(
                  (m) => m.target.node == guest.node && m.supportsBackups,
                ))
                  OutlinedButton.icon(
                    onPressed: () => context.push(mount.target.route),
                    icon: const Icon(Icons.archive_outlined),
                    label: Text(
                      '${t.guestManagement.storedBackups} · ${mount.target.storage}',
                    ),
                  ),
              ],
            ),
          const SizedBox(height: 16),
          GuestChangeRecords(target: GuestTarget.fromGuest(guest)),
        ],
        const SizedBox(height: 16),
      ],
    );
  }
}

class GuestSnapshotsPanel extends ConsumerStatefulWidget {
  const GuestSnapshotsPanel({super.key, required this.guest});
  final LiveGuest guest;
  @override
  ConsumerState<GuestSnapshotsPanel> createState() =>
      _GuestSnapshotsPanelState();
}

class _GuestSnapshotsPanelState extends ConsumerState<GuestSnapshotsPanel> {
  final name = TextEditingController(), description = TextEditingController();
  GuestSnapshots? data;
  String? error;
  bool busy = false;
  @override
  void initState() {
    super.initState();
    Future.microtask(load);
  }

  @override
  void dispose() {
    name.dispose();
    description.dispose();
    super.dispose();
  }

  Future<void> load() async {
    if (!mounted) return;
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final value = await ref
          .read(guestManagementProvider.notifier)
          .snapshots(GuestTarget.fromGuest(widget.guest));
      if (mounted) setState(() => data = value);
    } catch (e) {
      if (mounted) {
        setState(
          () => error = e is ConnectionFailure
              ? e.message
              : t.guestManagement.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> action(GuestChangeKind kind, {String? snapshot}) async {
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final body = kind == GuestChangeKind.snapshot
          ? {
              'snapname': name.text.trim(),
              'description': description.text.trim(),
            }
          : {'snapname': snapshot, 'start': 0};
      final ticket = await ref
          .read(guestManagementProvider.notifier)
          .prepare(GuestTarget.fromGuest(widget.guest), kind, body);
      if (!mounted) return;
      if (await reviewGuestChange(
        context,
        ticket,
        consequence: kind == GuestChangeKind.rollback
            ? t.guestManagement.rollbackWarning
            : t.guestManagement.snapshotPurpose,
      )) {
        await ref.read(guestManagementProvider.notifier).submit(ticket);
      }
    } catch (e) {
      if (mounted) {
        setState(
          () => error = e is ConnectionFailure
              ? e.message
              : t.guestManagement.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final manager = ref.watch(guestManagementProvider);
    ref.listen(guestManagementProvider, (previous, next) {
      if (previous?.entries != next.entries &&
          next.entries.any(
            (e) =>
                e.target.key == GuestTarget.fromGuest(widget.guest).key &&
                e.phase == OperationPhase.succeeded &&
                previous?.entries.any(
                      (old) =>
                          old.id == e.id &&
                          old.phase == OperationPhase.succeeded,
                    ) !=
                    true,
          )) {
        Future.microtask(load);
      }
    });
    final available = !busy && !manager.busy && manager.ready;
    return CompanionPanel(
      title: t.guestManagement.snapshots,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(t.guestManagement.snapshotPurpose),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            key: const Key('snapshots-refresh'),
            onPressed: available ? load : null,
            icon: const Icon(Icons.refresh),
            label: Text(t.guestManagement.refreshSnapshots),
          ),
          if (busy) const LinearProgressIndicator(),
          if (error != null) Text(error!),
          if (data != null) ...[
            if (!data!.canCreate) Text(t.guestManagement.unsupportedSnapshots),
            const SizedBox(height: 12),
            TextField(
              key: const Key('snapshot-name'),
              controller: name,
              enabled: available && data!.canCreate,
              decoration: InputDecoration(
                labelText: t.guestManagement.snapshotName,
              ),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: description,
              enabled: available && data!.canCreate,
              decoration: InputDecoration(
                labelText: t.guestManagement.description,
              ),
            ),
            const SizedBox(height: 12),
            FilledButton.icon(
              key: const Key('snapshot-create'),
              onPressed: available && data!.canCreate
                  ? () => action(GuestChangeKind.snapshot)
                  : null,
              icon: const Icon(Icons.camera_outlined),
              label: Text(t.guestManagement.createSnapshot),
            ),
            if (data!.entries.isEmpty) Text(t.guestManagement.noSnapshots),
            for (final snapshot in data!.entries)
              Padding(
                padding: const EdgeInsets.only(top: 16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text(
                      snapshot.name,
                      style: Theme.of(context).textTheme.titleMedium,
                    ),
                    if (snapshot.description.isNotEmpty)
                      Text(snapshot.description),
                    if (snapshot.createdAt != null)
                      Text(snapshot.createdAt!.toLocal().toString()),
                    if (!snapshot.ready)
                      Text(t.guestManagement.incompleteSnapshot),
                    OutlinedButton(
                      key: ValueKey('snapshot-rollback-${snapshot.name}'),
                      onPressed: available && snapshot.ready
                          ? () => action(
                              GuestChangeKind.rollback,
                              snapshot: snapshot.name,
                            )
                          : null,
                      child: Text(t.guestManagement.rollback),
                    ),
                  ],
                ),
              ),
          ],
        ],
      ),
    );
  }
}

class GuestBackupNowPanel extends ConsumerStatefulWidget {
  const GuestBackupNowPanel({
    super.key,
    required this.guest,
    this.defaultStorage,
  });
  final String? defaultStorage;
  final LiveGuest guest;
  @override
  ConsumerState<GuestBackupNowPanel> createState() =>
      _GuestBackupNowPanelState();
}

class _GuestBackupNowPanelState extends ConsumerState<GuestBackupNowPanel> {
  String? storage, error;
  String mode = 'snapshot', compression = 'zstd';
  bool busy = false;
  @override
  void initState() {
    super.initState();
    storage = widget.defaultStorage;
  }

  Future<void> submit(String destination) async {
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final target = GuestTarget.fromGuest(widget.guest);
      final ticket = await ref
          .read(guestManagementProvider.notifier)
          .prepare(target, GuestChangeKind.backup, {
            'vmid': '${target.id}',
            'storage': destination,
            'mode': mode,
            'compress': compression,
            'remove': 0,
          });
      if (!mounted) return;
      if (await reviewGuestChange(
        context,
        ticket,
        consequence: t.guestManagement.backupWarning,
      )) {
        await ref.read(guestManagementProvider.notifier).submit(ticket);
      }
    } catch (e) {
      if (mounted) {
        setState(
          () => error = e is ConnectionFailure
              ? e.message
              : t.guestManagement.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final manager = ref.watch(guestManagementProvider);
    final mounts =
        ref
            .watch(liveInventoryProvider)
            .snapshot
            ?.storages
            .where(
              (m) =>
                  m.target.node == widget.guest.node &&
                  m.supportsBackups &&
                  m.status == StorageStatus.available,
            )
            .toList() ??
        [];
    final chosen = mounts.where((m) => m.target.storage == storage).firstOrNull;
    final selected =
        chosen?.target.storage ?? mounts.firstOrNull?.target.storage;
    final available =
        !busy &&
        !manager.busy &&
        manager.ready &&
        !manager.entries.any(
          (e) => e.target.connectionId == widget.guest.connectionId && e.blocks,
        );
    return CompanionPanel(
      title: t.guestManagement.backupNow,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(t.guestManagement.backupPurpose),
          const SizedBox(height: 12),
          if (mounts.isEmpty)
            Text(t.guestManagement.noDestinations)
          else ...[
            DropdownButtonFormField<String>(
              key: ValueKey('backup-destination/$selected'),
              initialValue: selected,
              isExpanded: true,
              decoration: InputDecoration(
                labelText: t.guestManagement.destination,
              ),
              items: mounts
                  .map(
                    (m) => DropdownMenuItem(
                      value: m.target.storage,
                      child: Text(
                        m.free == null
                            ? m.target.storage
                            : t.guestManagement.freeSpace(
                                storage: m.target.storage,
                                space: (m.free! / 1073741824).toStringAsFixed(
                                  1,
                                ),
                              ),
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                  )
                  .toList(),
              onChanged: available ? (v) => setState(() => storage = v) : null,
            ),
            const SizedBox(height: 12),
            DropdownButtonFormField<String>(
              initialValue: mode,
              decoration: InputDecoration(
                labelText: t.guestManagement.backupMode,
              ),
              items: const [
                'snapshot',
                'suspend',
                'stop',
              ].map((v) => DropdownMenuItem(value: v, child: Text(v))).toList(),
              onChanged: available ? (v) => setState(() => mode = v!) : null,
            ),
            const SizedBox(height: 12),
            DropdownButtonFormField<String>(
              initialValue: compression,
              decoration: InputDecoration(
                labelText: t.guestManagement.compression,
              ),
              items: const ['zstd', 'gzip', 'lzo', '0']
                  .map(
                    (v) => DropdownMenuItem(
                      value: v,
                      child: Text(
                        v == '0' ? t.guestManagement.noCompression : v,
                      ),
                    ),
                  )
                  .toList(),
              onChanged: available
                  ? (v) => setState(() => compression = v!)
                  : null,
            ),
            const SizedBox(height: 12),
            FilledButton.icon(
              key: const Key('backup-now-review'),
              onPressed: available && selected != null
                  ? () => submit(selected)
                  : null,
              icon: const Icon(Icons.backup_outlined),
              label: Text(t.guestManagement.backupNow),
            ),
          ],
          if (busy) const LinearProgressIndicator(),
          if (error != null) Text(error!),
        ],
      ),
    );
  }
}
