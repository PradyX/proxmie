import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/domain/inventory_format.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/restore_controller.dart';
import '../domain/restore.dart';
import '../domain/storage.dart';

/// The restore affordance beside one archive: the button that starts a
/// reviewed restore, and the durable record of the last attempt on it. A
/// restore is a write, so the button says what it will do before it does it.
class BackupRestoreAction extends ConsumerWidget {
  const BackupRestoreAction({
    super.key,
    required this.target,
    required this.backup,
    required this.fresh,
    this.compact = false,
  });
  final StorageTarget target;
  final BackupFile backup;
  final bool fresh, compact;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final kind = restoreKindFor(backup);
    final state = ref.watch(restoreProvider);
    final records = state.records
        .where(
          (r) =>
              r.connectionId == target.connectionId &&
              r.node == target.node &&
              r.volume == backup.volumeId,
        )
        .toList();
    final record = records.isEmpty ? null : records.first;
    final busy = state.records.any(
      (r) => r.connectionId == target.connectionId && r.blocks,
    );
    final blocked = switch (true) {
      _ when !state.ready =>
        'The restore journal could not be verified, so restores stay disabled.',
      _ when kind == null =>
        'Proxmie cannot tell from this archive’s format whether it holds a VM or a container, so it will not guess.',
      _ when !fresh => 'Refresh this list before restoring an archive.',
      _ when busy => 'Finish or resolve the restore already in progress.',
      _ => null,
    };
    VoidCallback? restore() => blocked == null
        ? () => showDialog<void>(
            context: context,
            builder: (_) =>
                RestoreDialog(target: target, backup: backup, kind: kind!),
          )
        : null;
    if (compact) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Tooltip(
            message: blocked ?? 'Review this archive before restoring it.',
            child: TextButton(
              key: Key('backup-restore/${backup.volumeId}'),
              onPressed: restore(),
              child: Text(blocked == null ? 'Restore…' : 'Unavailable'),
            ),
          ),
          if (state.failure != null)
            Text(
              state.failure!.message,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          if (record != null) _RestoreRecordLine(record: record),
        ],
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SizedBox(height: 4),
        Wrap(
          spacing: 10,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            OutlinedButton.icon(
              key: Key('backup-restore/${backup.volumeId}'),
              onPressed: restore(),
              icon: const Icon(Icons.settings_backup_restore),
              label: const Text('Restore…'),
            ),
            if (blocked != null)
              Text(blocked, style: Theme.of(context).textTheme.bodySmall),
          ],
        ),
        if (state.failure != null)
          Text(
            state.failure!.message,
            style: Theme.of(context).textTheme.bodySmall,
          ),
        if (record != null) _RestoreRecordLine(record: record),
      ],
    );
  }
}

class _RestoreRecordLine extends ConsumerWidget {
  const _RestoreRecordLine({required this.record});
  final RestoreRecord record;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final (label, warning) = switch (record.phase) {
      OperationPhase.submitting => ('Submitting the restore…', true),
      OperationPhase.accepted ||
      OperationPhase.running => ('Restoring on the server…', true),
      OperationPhase.succeeded => ('Restore task finished', false),
      OperationPhase.failed => ('Restore task reported an error', true),
      OperationPhase.rejected => ('The restore was not accepted', true),
      OperationPhase.uncertain => ('The restore outcome is unconfirmed', true),
      OperationPhase.resolved => ('You marked this restore reviewed', false),
    };
    return Padding(
      padding: const EdgeInsets.only(top: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 10,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              StatusTag(
                label: label,
                icon: record.phase == OperationPhase.succeeded
                    ? Icons.check_circle_outline
                    : warning
                    ? Icons.error_outline
                    : Icons.verified_outlined,
                warning: warning,
              ),
              StatusTag(
                label:
                    'As ${record.kind.label} ${record.vmid} on ${record.storage}',
                icon: Icons.widgets_outlined,
              ),
            ],
          ),
          if (record.message != null) ...[
            const SizedBox(height: 6),
            Text(record.message!, style: Theme.of(context).textTheme.bodySmall),
          ],
          if (record.blocks)
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                key: Key('restore-check/${record.id}'),
                onPressed: () =>
                    ref.read(restoreProvider.notifier).check(record.id),
                icon: const Icon(Icons.sync),
                label: const Text('Check the server now'),
              ),
            ),
          if (record.phase == OperationPhase.uncertain)
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                key: Key('restore-resolve/${record.id}'),
                onPressed: () =>
                    ref.read(restoreProvider.notifier).resolve(record.id),
                icon: const Icon(Icons.fact_check_outlined),
                label: const Text('I checked this in Proxmox'),
              ),
            ),
        ],
      ),
    );
  }
}

/// One archive, one target, one reviewed request. The dialog asks for what
/// Proxmox needs, then shows exactly what will be sent before anything leaves
/// the device — and after a send it stays honest about the server's answer.
class RestoreDialog extends ConsumerStatefulWidget {
  const RestoreDialog({
    super.key,
    required this.target,
    required this.backup,
    required this.kind,
  });
  final StorageTarget target;
  final BackupFile backup;
  final RestoreKind kind;
  @override
  ConsumerState<RestoreDialog> createState() => _RestoreDialogState();
}

class _RestoreDialogState extends ConsumerState<RestoreDialog> {
  late final TextEditingController _vmid = TextEditingController(
    text: widget.backup.guestId?.toString() ?? '',
  );
  String? _storage;
  bool _overwrite = false, _start = false, _busy = false;
  PreparedRestore? _prepared;
  ConnectionFailure? _failure;

  @override
  void dispose() {
    _vmid.dispose();
    super.dispose();
  }

  /// A VM needs a storage that holds disk images; an LXC needs one that holds
  /// container root filesystems. Proxmox decides too, and refuses the rest.
  List<StorageMount> _targets(LiveInventory? snapshot) => [
    for (final mount in snapshot?.storages ?? const <StorageMount>[])
      if (mount.target.node == widget.target.node &&
          mount.status == StorageStatus.available &&
          (widget.kind == RestoreKind.vm
              ? mount.content.contains('images')
              : mount.content.contains('rootdir')))
        mount,
  ];

  @override
  Widget build(BuildContext context) {
    final snapshot = ref.watch(liveInventoryProvider).snapshot;
    final mounts = _targets(snapshot);
    final chosen =
        _storage ?? (mounts.isEmpty ? null : mounts.first.target.storage);
    final id = int.tryParse(_vmid.text.trim());
    final taken =
        snapshot?.guests.where((g) => g.id == id).toList() ??
        const <LiveGuest>[];
    final takenBy = taken.isEmpty
        ? null
        : '${taken.first.kind.shortLabel} ${taken.first.id} ${taken.first.name}';
    final backup = widget.backup;
    return AlertDialog(
      scrollable: true,
      title: Text('Restore ${backup.name}?'),
      content: SizedBox(
        width: 520,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SelectableText(backup.name),
            const SizedBox(height: 8),
            Text(
              [
                'From ${widget.target.storage} on ${widget.target.node}',
                if (backup.createdAt != null)
                  'Created ${backup.createdAt!.toLocal().toString().split('.').first}',
                if (backup.format != null) 'Format ${backup.format}',
              ].join(' · '),
            ),
            const SizedBox(height: 10),
            Text(widget.kind.what),
            if (backup.guestId != null) ...[
              const SizedBox(height: 6),
              Text(
                'It was taken from ${widget.kind.label} ${backup.guestId}. A VM/LXC ID can be reused, so that number is context, not a promise.',
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ],
            const Divider(height: 28),
            TextField(
              key: const Key('restore-vmid'),
              controller: _vmid,
              keyboardType: TextInputType.number,
              inputFormatters: [FilteringTextInputFormatter.digitsOnly],
              onChanged: (_) => setState(() {}),
              decoration: InputDecoration(
                labelText: 'ID for the restored ${widget.kind.label}',
                helperText:
                    'Proxmox refuses an ID outside 100–999999999, and this list marks an ID already visible in the cluster.',
                errorText: id == null || id < 100
                    ? 'Enter an ID of 100 or higher.'
                    : null,
              ),
            ),
            if (takenBy != null) ...[
              const SizedBox(height: 8),
              Text(
                'ID $id is already used by $takenBy. Turn on “Replace it” to let the server overwrite that VM/LXC, or choose a free ID.',
              ),
            ],
            const SizedBox(height: 16),
            Text('Disks for the restored ${widget.kind.label} go on'),
            const SizedBox(height: 8),
            if (mounts.isEmpty)
              Text(
                'No storage on ${widget.target.node} is visible with the content type this restore needs, so there is nothing to restore onto. Check the mount in Proxmox and refresh.',
              )
            else
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final mount in mounts)
                    ChoiceChip(
                      key: Key('restore-storage/${mount.target.storage}'),
                      label: Text(
                        '${mount.target.storage} · ${bytes(mount.free)} free',
                      ),
                      selected: chosen == mount.target.storage,
                      onSelected: (_) =>
                          setState(() => _storage = mount.target.storage),
                    ),
                ],
              ),
            const SizedBox(height: 10),
            SwitchListTile(
              key: const Key('restore-overwrite'),
              value: _overwrite,
              onChanged: (value) => setState(() => _overwrite = value),
              contentPadding: EdgeInsets.zero,
              title: const Text('Replace an existing VM/LXC with this ID'),
              subtitle: const Text(
                'Sent as the server’s force option. Without it, Proxmox refuses an ID that is already in use.',
              ),
            ),
            SwitchListTile(
              key: const Key('restore-start'),
              value: _start,
              onChanged: (value) => setState(() => _start = value),
              contentPadding: EdgeInsets.zero,
              title: const Text('Start it when the restore finishes'),
            ),
            if (_prepared != null) ...[
              const Divider(height: 28),
              Text(
                'Exactly this will be sent',
                style: Theme.of(context).textTheme.titleMedium,
              ),
              const SizedBox(height: 6),
              for (final line in _prepared!.review)
                Padding(
                  padding: const EdgeInsets.only(bottom: 4),
                  child: Text('• $line'),
                ),
              const SizedBox(height: 6),
              Text(
                'Proxmie sends this once and keeps a durable record of the attempt, so a lost answer is never a reason to send it again.',
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ],
            if (_failure != null) ...[
              const SizedBox(height: 12),
              Text(_failure!.message),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const Key('restore-cancel'),
          onPressed: _busy ? null : () => Navigator.pop(context),
          child: const Text('Cancel'),
        ),
        FilledButton.icon(
          key: const Key('restore-send'),
          onPressed: _busy || id == null || id < 100 || chosen == null
              ? null
              : () => _send(id: id, storage: chosen),
          icon: Icon(
            _prepared == null ? Icons.visibility_outlined : Icons.restore,
          ),
          label: Text(
            _prepared == null ? 'Review restore' : 'Send the restore',
          ),
        ),
      ],
    );
  }

  Future<void> _send({required int id, required String storage}) async {
    final controller = ref.read(restoreProvider.notifier);
    final existing = _prepared;
    setState(() {
      _busy = true;
      _failure = null;
    });
    try {
      if (existing == null) {
        final prepared = await controller.prepare(
          kind: widget.kind,
          node: widget.target.node,
          volume: widget.backup.volumeId,
          archiveName: widget.backup.name,
          vmid: id,
          storage: storage,
          overwrite: _overwrite,
          start: _start,
          archiveGuestId: widget.backup.guestId,
        );
        if (mounted) setState(() => _prepared = prepared);
        return;
      }
      await controller.submit(existing);
      if (mounted) Navigator.pop(context);
    } on ConnectionFailure catch (error) {
      if (mounted) setState(() => _failure = error);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }
}
