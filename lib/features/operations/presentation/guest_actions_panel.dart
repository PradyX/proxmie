import 'package:proxmie/i18n/strings.g.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/operation_controller.dart';
import '../domain/guest_operation.dart';

class GuestActionsPanel extends ConsumerStatefulWidget {
  const GuestActionsPanel({
    super.key,
    required this.guest,
    required this.fresh,
    this.compact = false,
    this.header = false,
    this.details = false,
  });
  final LiveGuest guest;
  final bool fresh, compact;

  /// A compact, titled action row for a details page's identity header.
  /// [details] renders the same guidance and history without the power
  /// buttons, so a page can put the actions where they belong without
  /// duplicating them.
  final bool header, details;
  @override
  ConsumerState<GuestActionsPanel> createState() => _GuestActionsPanelState();
}

class _GuestActionsPanelState extends ConsumerState<GuestActionsPanel> {
  bool busy = false;
  bool checking = false;
  String? message;
  @override
  Widget build(BuildContext context) {
    final guest = widget.guest, target = GuestTarget.fromGuest(guest);
    final history = ref.watch(operationsProvider);
    final live = ref.watch(liveConnectionProvider);
    final permissions = live.verification?.permissions;
    // Cached grants are a UI hint. prepare/submit still recheck the exact
    // target on the server; a grant on another VM/LXC cannot enable this one.
    final grants =
        permissions?['/vms/${guest.id}'] ??
        permissions?['/vms'] ??
        permissions?['/'];
    final hasPower = grants?.contains('VM.PowerMgmt') == true;
    final available =
        widget.fresh &&
        !guest.template &&
        guest.lock == null &&
        guest.status != GuestStatus.unknown &&
        !busy &&
        history.ready &&
        !history.busy &&
        !history.entries.any(
          (e) =>
              e.tracking ||
              e.phase == OperationPhase.submitting ||
              (e.target.key == target.key && e.blocksTarget),
        );
    String hint(GuestAction action) {
      final reason = !widget.fresh
          ? 'Refresh the VM or LXC first.'
          : guest.template
          ? 'Templates cannot use power actions.'
          : guest.lock != null
          ? 'Locked by the server.'
          : guest.status == GuestStatus.unknown
          ? 'Current state is unknown.'
          : !hasPower
          ? 'VM.PowerMgmt is required for this VM or LXC.'
          : !available
          ? 'Wait for the current check or review Activity.'
          : guest.status != action.requiredStatus
          ? action == GuestAction.start
                ? 'Already running.'
                : 'Already stopped.'
          : null;
      return '${action.label}${reason == null ? '' : ' · $reason'}';
    }

    if (widget.compact) {
      return Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (final action in GuestAction.values) ...[
            if (action != GuestAction.start) const SizedBox(width: 6),
            IconButton.outlined(
              key: ValueKey('guest-card-${action.name}/${guest.key}'),
              tooltip: hint(action),
              onPressed:
                  available && hasPower && guest.status == action.requiredStatus
                  ? () => _action(action)
                  : null,
              icon: checking && guest.status == action.requiredStatus
                  ? const SizedBox.square(
                      dimension: 18,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  : Icon(switch (action) {
                      GuestAction.start => Icons.play_arrow,
                      GuestAction.shutdown => Icons.stop_rounded,
                      GuestAction.reboot => Icons.restart_alt,
                    }),
            ),
          ],
        ],
      );
    }

    final issues = <Widget>[
      if (!widget.fresh)
        const Text('Refresh the VM or LXC before a power action.'),
      if (guest.template)
        const Text('Templates cannot use these power actions.'),
      if (guest.lock != null)
        const Text(
          'This VM or LXC is locked by the server. Power actions are unavailable.',
        ),
      if (!hasPower) ...[
        const Text(
          'Your sign-in is read-only. Power actions require VM.PowerMgmt on this VM or LXC’s path for the user, and its token if using one. Keep read-only access unless you want to allow power changes.',
        ),
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton(
            onPressed: live.busy
                ? null
                : () => ref.read(liveConnectionProvider.notifier).reconnect(),
            child: const Text('Recheck permissions'),
          ),
        ),
      ],
      if (history.failure != null) ...[
        Text(history.failure!.message),
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton(
            onPressed: () => ref.read(operationsProvider.notifier).restore(),
            child: const Text('Reload operation journal'),
          ),
        ),
      ],
    ];
    final records = <Widget>[
      for (final entry
          in history.entries.where((e) => e.target.key == target.key).take(3))
        OperationCard(entry: entry),
    ];
    // A running guest only offers interruption; a stopped one only offers
    // start. The full panel keeps all three so its disabled states stay
    // explainable, but the details header stays quiet.
    final showStart = !widget.header || guest.status != GuestStatus.running;
    final showStop = !widget.header || guest.status == GuestStatus.running;
    final powerButtons = <Widget>[
      if (showStart)
        FilledButton.icon(
          key: const Key('guest-start'),
          onPressed:
              available && hasPower && guest.status == GuestStatus.stopped
              ? () => _action(GuestAction.start)
              : null,
          icon: const Icon(Icons.play_arrow),
          label: const Text('Start'),
        ),
      if (showStop) ...[
        OutlinedButton.icon(
          key: const Key('guest-shutdown'),
          onPressed:
              available && hasPower && guest.status == GuestStatus.running
              ? () => _action(GuestAction.shutdown)
              : null,
          icon: const Icon(Icons.power_settings_new),
          label: Text(widget.header ? 'Shut down' : 'Graceful shutdown'),
        ),
        OutlinedButton.icon(
          key: const Key('guest-reboot'),
          onPressed:
              available && hasPower && guest.status == GuestStatus.running
              ? () => _action(GuestAction.reboot)
              : null,
          icon: const Icon(Icons.restart_alt),
          label: Text(t.guestManagement.reboot),
        ),
      ],
    ];

    if (widget.details) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (issues.isNotEmpty) ...[...issues, const SizedBox(height: 8)],
          ...records,
          if (issues.isEmpty && records.isEmpty && history.ready)
            const Text(
              'No power operation has been recorded for this guest yet.',
            ),
          const SizedBox(height: 6),
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton(
              onPressed: () => context.push('/guests/activity'),
              child: const Text('Activity'),
            ),
          ),
        ],
      );
    }

    if (widget.header) {
      return Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 8,
            alignment: WrapAlignment.end,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              ...powerButtons,
              if (checking)
                const SizedBox.square(
                  dimension: 16,
                  child: CircularProgressIndicator(strokeWidth: 2),
                ),
            ],
          ),
          if (message != null)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(message!, textAlign: TextAlign.end),
            ),
        ],
      );
    }

    return CompanionPanel(
      title: 'A hand with this ${guest.kind.shortLabel}',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(t.guestManagement.powerDescription),
          const SizedBox(height: 12),
          ...issues,
          const SizedBox(height: 14),
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              ...powerButtons,
              TextButton(
                onPressed: () => context.push('/guests/activity'),
                child: const Text('Activity'),
              ),
            ],
          ),
          if (checking)
            const Padding(
              padding: EdgeInsets.only(top: 12),
              child: LinearProgressIndicator(),
            ),
          if (message != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(message!),
            ),
          ...records,
        ],
      ),
    );
  }

  Future<void> _action(GuestAction action) async {
    setState(() {
      busy = true;
      checking = true;
      message = null;
    });
    try {
      final target = GuestTarget.fromGuest(widget.guest);
      final ticket = await ref
          .read(operationsProvider.notifier)
          .prepare(target, action);
      if (!mounted) return;
      setState(() => checking = false);
      final server = ticket.serverName;
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          scrollable: true,
          title: Text('${action.label} ${widget.guest.name}?'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('$server · ${target.kind.label} ${target.id}'),
              Text('Node · ${target.node}'),
              Text('Active address · ${ticket.verification.activeUrl}'),
              const SizedBox(height: 14),
              Text(action.consequence),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('Cancel'),
            ),
            FilledButton(
              key: const Key('confirm-guest-action'),
              onPressed: () => Navigator.pop(context, true),
              child: Text(action.label),
            ),
          ],
        ),
      );
      if (confirmed != true || !mounted) return;
      setState(() => checking = true);
      await ref.read(operationsProvider.notifier).submit(ticket);
      if (mounted && widget.compact) {
        _notice(
          ref.read(operationsProvider).failure?.message ??
              'Follow this request in Activity. Completion is checked separately.',
          activity: true,
        );
      }
    } on ConnectionFailure catch (error) {
      if (mounted) {
        setState(() => message = error.message);
        if (widget.compact) _notice(error.message);
      }
    } catch (_) {
      if (mounted) {
        setState(
          () => message =
              'This action could not be checked. Refresh the VM or LXC and try again.',
        );
        if (widget.compact) _notice(message!);
      }
    } finally {
      if (mounted) {
        setState(() {
          busy = false;
          checking = false;
        });
      }
    }
  }

  void _notice(String text, {bool activity = false}) {
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(text),
        action: activity
            ? SnackBarAction(
                label: 'Activity',
                onPressed: () => context.push('/guests/activity'),
              )
            : null,
      ),
    );
  }
}

String phaseLabel(OperationPhase phase) => switch (phase) {
  OperationPhase.submitting => 'Submitting · completion unconfirmed',
  OperationPhase.accepted => 'Accepted · awaiting task result',
  OperationPhase.running => 'Server task running',
  OperationPhase.succeeded => 'Server task completed',
  OperationPhase.failed => 'Server task reported an error',
  OperationPhase.rejected => 'Request not accepted',
  OperationPhase.uncertain => 'Outcome unconfirmed',
  OperationPhase.resolved => 'Reviewed by you · success unverified',
};

class OperationCard extends ConsumerWidget {
  const OperationCard({super.key, required this.entry});
  final GuestOperation entry;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Padding(
    padding: const EdgeInsets.only(top: 16),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '${entry.action.label} · ${entry.guestName}',
          style: Theme.of(context).textTheme.titleMedium,
        ),
        Text(
          '${entry.serverName} · ${entry.target.kind.label} ${entry.target.id} · ${entry.target.node}',
        ),
        Text(
          'Requested ${entry.submittedAt.toLocal().toString().split('.').first}',
        ),
        if (entry.checkedAt != null)
          Text(
            'Task checked ${entry.checkedAt!.toLocal().toString().split('.').first}',
          ),
        const SizedBox(height: 8),
        StatusTag(
          label: phaseLabel(entry.phase),
          icon: Icons.history,
          warning: {
            OperationPhase.failed,
            OperationPhase.rejected,
            OperationPhase.uncertain,
          }.contains(entry.phase),
        ),
        if (entry.message != null) Text(entry.message!),
        if (entry.phase == OperationPhase.uncertain) ...[
          TextButton(
            onPressed: entry.taskId == null
                ? null
                : () => ref.read(operationsProvider.notifier).check(entry.id),
            child: const Text('Check task status'),
          ),
          TextButton(
            onPressed: () => _resolve(context, ref),
            child: const Text('I reviewed this in Proxmox'),
          ),
        ],
      ],
    ),
  );
  Future<void> _resolve(BuildContext context, WidgetRef ref) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Mark this outcome reviewed?'),
        content: SingleChildScrollView(
          child: Text(
            '${entry.action.label} · ${entry.guestName}\n${entry.serverName} · ${entry.target.kind.label} ${entry.target.id} · ${entry.target.node}\n\n'
            'Only continue after checking the VM or LXC and its tasks in Proxmox and confirming this operation is no longer running. This releases the duplicate-action block. Proxmie will record your review, without claiming verified success.',
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Keep unresolved'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('I checked; no operation is running'),
          ),
        ],
      ),
    );
    if (confirmed == true) {
      await ref.read(operationsProvider.notifier).resolve(entry.id);
    }
  }
}
