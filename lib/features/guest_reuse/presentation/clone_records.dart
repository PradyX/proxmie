import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';
import 'package:proxmie/i18n/strings.g.dart';
import '../application/guest_reuse_controller.dart';
import '../domain/guest_clone.dart';

class CloneRecords extends ConsumerWidget {
  const CloneRecords({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(guestReuseProvider),
        id = ref.watch(companionProvider).activeProfile?.id;
    final records = state.data.records
        .where((r) => r.request.source.connectionId == id)
        .toList();
    final s = t.guestReuse;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (state.failure != null) Text(state.failure!.message),
        if (!state.ready)
          TextButton(
            onPressed: () => ref.read(guestReuseProvider.notifier).restore(),
            child: Text(t.guestReuse.reload),
          ),
        if (records.isNotEmpty) ...[
          const SizedBox(height: 24),
          Text(s.copies, style: Theme.of(context).textTheme.titleLarge),
          for (final r in records)
            Padding(
              padding: const EdgeInsets.only(top: 16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '${r.sourceName} → ${r.request.name}',
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  Text(
                    '${s.source}: ${r.request.source.kind.shortLabel} ${r.request.source.id} · ${r.request.source.node}',
                  ),
                  Text('${s.newGuest}: ${r.request.newId} · ${r.request.node}'),
                  Text(r.request.full ? s.full : s.linked),
                  Text('${r.submittedAt.toLocal()}'),
                  Text(phaseLabel(r.phase)),
                  Text(switch (r.phase) {
                    OperationPhase.succeeded => s.success,
                    OperationPhase.uncertain => s.uncertain,
                    OperationPhase.resolved => s.noReplay,
                    OperationPhase.failed ||
                    OperationPhase.rejected => s.taskFailed,
                    _ => switch (r.stage) {
                      CloneStage.cloning => s.cloneStage,
                      CloneStage.verifying => s.verifyStage,
                      _ => s.configurationStage,
                    },
                  }),
                  if (r.phase == OperationPhase.succeeded &&
                      r.cloudInit.isNotEmpty)
                    Text(s.cloudSuccess),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      if (r.blocks && r.taskId != null)
                        TextButton(
                          onPressed: state.busy
                              ? null
                              : () async {
                                  try {
                                    await ref
                                        .read(guestReuseProvider.notifier)
                                        .check(r.id);
                                  } on ConnectionFailure catch (e) {
                                    if (context.mounted) {
                                      ScaffoldMessenger.of(
                                        context,
                                      ).showSnackBar(
                                        SnackBar(content: Text(e.message)),
                                      );
                                    }
                                  }
                                },
                          child: Text(s.check),
                        ),
                      if (r.phase == OperationPhase.uncertain)
                        TextButton(
                          onPressed: state.busy
                              ? null
                              : () async {
                                  final confirm = await showDialog<bool>(
                                    context: context,
                                    builder: (context) => AlertDialog(
                                      scrollable: true,
                                      title: Text(s.resolve),
                                      content: Text(
                                        '${r.request.name} · ${r.request.newId}\n${s.resolveWarning}',
                                      ),
                                      actions: [
                                        TextButton(
                                          onPressed: () =>
                                              Navigator.pop(context, false),
                                          child: Text(s.cancel),
                                        ),
                                        FilledButton(
                                          onPressed: () =>
                                              Navigator.pop(context, true),
                                          child: Text(s.resolve),
                                        ),
                                      ],
                                    ),
                                  );
                                  if (confirm == true) {
                                    await ref
                                        .read(guestReuseProvider.notifier)
                                        .resolve(r.id);
                                  }
                                },
                          child: Text(s.resolve),
                        ),
                      if (r.phase == OperationPhase.succeeded)
                        TextButton(
                          onPressed: () => context.push(
                            '/guests/${r.request.source.kind.name}-${r.request.newId}',
                          ),
                          child: Text(s.newGuest),
                        ),
                    ],
                  ),
                ],
              ),
            ),
        ],
      ],
    );
  }
}
