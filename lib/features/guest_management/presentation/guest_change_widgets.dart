import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../application/guest_management_controller.dart';
import '../domain/guest_change.dart';
import '../domain/guest_configuration.dart';

String changeLabel(GuestChangeKind kind) => switch (kind) {
  GuestChangeKind.backup => t.guestManagement.backupNow,
  GuestChangeKind.edit => t.guestManagement.edit,
  GuestChangeKind.grow => t.guestManagement.growAction,
  GuestChangeKind.snapshot => t.guestManagement.createSnapshot,
  GuestChangeKind.rollback => t.guestManagement.rollback,
};
String fieldLabel(String key) => switch (key) {
  'name' || 'hostname' => t.guestManagement.name,
  'cores' => t.guestManagement.cores,
  'memory' => t.guestManagement.memory,
  'tags' => t.guestManagement.tags,
  'startup' => t.guestManagement.startup,
  'onboot' => t.guestManagement.onboot,
  'disk' => t.guestManagement.disk,
  'size' => t.guestManagement.size,
  'snapname' => t.guestManagement.snapshotName,
  'description' => t.guestManagement.description,
  'start' => t.guestManagement.remainStopped,
  'storage' => t.guestManagement.destination,
  'mode' => t.guestManagement.backupMode,
  'compress' => t.guestManagement.compression,
  'vmid' => t.guestManagement.guestId,
  'remove' => t.guestManagement.keepBackups,
  _ => key,
};
Future<bool> reviewGuestChange(
  BuildContext context,
  PreparedGuestChange ticket, {
  String? consequence,
}) async =>
    await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        scrollable: true,
        title: Text(t.guestManagement.review(action: changeLabel(ticket.kind))),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              ProviderScope.containerOf(
                    context,
                  ).read(companionProvider).activeProfile?.name ??
                  '',
            ),
            Text(
              t.guestManagement.target(
                name: ticket.configuration.name,
                kind: ticket.configuration.target.kind.shortLabel,
                id: ticket.configuration.target.id,
                node: ticket.configuration.target.node,
              ),
            ),
            const SizedBox(height: 12),
            for (final e in ticket.body.entries)
              if (e.key != 'digest')
                if (ticket.kind != GuestChangeKind.edit &&
                    ticket.kind != GuestChangeKind.grow)
                  Text(
                    '${fieldLabel(e.key)}: ${e.key == 'remove' || e.key == 'start' ? t.guestManagement.yes : e.value}',
                  )
                else
                  Text(
                    t.guestManagement.change(
                      field: fieldLabel(e.key),
                      before:
                          ticket.configuration.config[e.key]?.toString() ?? '—',
                      after: e.value.toString(),
                    ),
                  ),
            if (consequence != null) ...[
              const SizedBox(height: 12),
              Text(consequence),
            ],
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: Text(t.guestManagement.cancel),
          ),
          FilledButton(
            key: const Key('guest-change-confirm'),
            onPressed: () => Navigator.pop(context, true),
            child: Text(t.guestManagement.confirm),
          ),
        ],
      ),
    ) ??
    false;

class GuestChangeRecords extends ConsumerWidget {
  const GuestChangeRecords({super.key, this.target});
  final GuestTarget? target;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(guestManagementProvider);
    final connectionId = ref.watch(companionProvider).activeProfile?.id;
    final entries = state.entries.where(
      (e) =>
          e.target.connectionId == connectionId &&
          (target == null || e.target.key == target!.key),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (state.failure != null) Text(state.failure!.message),
        if (!state.ready)
          TextButton(
            onPressed: () =>
                ref.read(guestManagementProvider.notifier).restore(),
            child: Text(t.guestManagement.check),
          ),
        for (final e in entries)
          Card(
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text('${e.name} · ${e.target.id}'),
                  Text(
                    t.guestManagement.state(
                      action: changeLabel(e.kind),
                      state: e.phase.name,
                    ),
                  ),
                  if (e.message != null) Text(e.message!),
                  if (e.phase == OperationPhase.accepted ||
                      e.phase == OperationPhase.running)
                    Text(t.guestManagement.applying),
                  if (e.phase == OperationPhase.accepted ||
                      e.phase == OperationPhase.running)
                    const LinearProgressIndicator(),
                  if (e.phase == OperationPhase.succeeded && e.message == null)
                    Text(t.guestManagement.applied),
                  if (e.blocks)
                    TextButton(
                      onPressed: state.busy
                          ? null
                          : () => ref
                                .read(guestManagementProvider.notifier)
                                .check(e.id),
                      child: Text(t.guestManagement.check),
                    ),
                  if (e.phase == OperationPhase.uncertain)
                    TextButton(
                      onPressed: state.busy
                          ? null
                          : () async {
                              final approved = await showDialog<bool>(
                                context: context,
                                builder: (context) => AlertDialog(
                                  title: Text(t.guestManagement.resolve),
                                  content: Text(
                                    t.guestManagement.resolveWarning,
                                  ),
                                  actions: [
                                    TextButton(
                                      onPressed: () =>
                                          Navigator.pop(context, false),
                                      child: Text(t.guestManagement.cancel),
                                    ),
                                    FilledButton(
                                      onPressed: () =>
                                          Navigator.pop(context, true),
                                      child: Text(t.guestManagement.resolve),
                                    ),
                                  ],
                                ),
                              );
                              if (approved == true) {
                                await ref
                                    .read(guestManagementProvider.notifier)
                                    .resolve(e.id);
                              }
                            },
                      child: Text(t.guestManagement.resolve),
                    ),
                ],
              ),
            ),
          ),
      ],
    );
  }
}
