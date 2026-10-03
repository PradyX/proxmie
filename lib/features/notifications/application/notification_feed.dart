import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/companion_notice.dart';

/// Derives a connection-owned inbox without polling, thresholds or persistence.
final notificationFeedProvider = Provider<NotificationFeed>((ref) {
  final live = ref.watch(liveConnectionProvider);
  final saved = live.saved;
  final attention = <CompanionNotice>[];
  final updates = <CompanionNotice>[];
  void warning(
    String id,
    String title,
    String message, {
    String route = '/connections',
    String action = 'Review server',
    DateTime? checkedAt,
  }) => attention.add(
    CompanionNotice(
      id: id,
      title: title,
      message: message,
      tone: NoticeTone.attention,
      route: route,
      actionLabel: action,
      checkedAt: checkedAt,
    ),
  );

  if (live.failure != null) {
    warning('connection', live.label, live.failure!.message);
  } else if (saved != null && !live.connected && !live.busy) {
    warning(
      'connection',
      'Your server is disconnected.',
      'Reconnect to read current information from ${saved.name}.',
    );
  }
  if (saved == null) return NotificationFeed(attention: attention);

  if (live.connected) {
    final privileges = live.verification!.permissions.values
        .expand((p) => p)
        .toSet();
    if (!privileges.contains('Sys.Audit') || !privileges.contains('VM.Audit')) {
      warning(
        'audit-access',
        'Your account’s inventory access is limited.',
        'Some resources may be hidden. Review the read-only permission setup in Servers.',
      );
    }
  }

  if (live.connected &&
      live.verification!.activeUrl == saved.localBackup?.url) {
    updates.add(
      const CompanionNotice(
        id: 'local-route',
        title: 'Connected through your local backup.',
        message: 'Proxmie is using the verified local address for this server.',
        tone: NoticeTone.information,
        route: '/connections',
        actionLabel: 'View server',
      ),
    );
  }
  if (saved.localBackup != null && !saved.backupVerified) {
    warning(
      'backup-route',
      'Your local backup needs verification.',
      'Automatic fallback is off until the saved local address passes the certificate check.',
    );
  }
  final inventory = ref.watch(liveInventoryProvider);
  final snapshot = inventory.snapshot;
  final owned = snapshot?.connectionId == saved.id;
  if (live.connected &&
      inventory.failure != null &&
      (snapshot == null || owned)) {
    warning(
      'inventory-read',
      'Your resources couldn’t refresh.',
      inventory.failure!.message,
      route: '/home',
      action: 'View overview',
    );
  }
  if (owned && live.connected && !inventory.fresh && !inventory.loading) {
    warning(
      'stale-inventory',
      'Your resource data is last-known.',
      'Refresh from the Connected popup before relying on these values.',
      route: '/home',
      action: 'View overview',
      checkedAt: snapshot!.checkedAt,
    );
  }
  final verified =
      owned &&
      live.connected &&
      inventory.fresh &&
      snapshot!.sourceUrl == live.verification!.activeUrl;
  if (verified) {
    if (snapshot.partial) {
      warning(
        'partial-inventory',
        'Some resource information is unavailable.',
        'The latest read contains missing or unreadable information.',
        route: '/home',
        action: 'View overview',
        checkedAt: snapshot.checkedAt,
      );
    }
    final offline = snapshot.nodes
        .where((node) => node.status == NodeStatus.offline)
        .length;
    if (offline > 0) {
      warning(
        'offline-nodes',
        '$offline ${offline == 1 ? 'node is' : 'nodes are'} offline.',
        'Reported by the latest inventory read. Open Nodes to inspect the affected server.',
        route: '/nodes',
        action: 'View nodes',
        checkedAt: snapshot.checkedAt,
      );
    }
  }
  final operations = ref.watch(operationsProvider);
  if (operations.failure != null) {
    warning(
      'operation-journal',
      'Operation history needs attention.',
      operations.failure!.message,
      route: '/guests/activity',
      action: 'View activity',
    );
  }
  final entries =
      operations.entries
          .where((e) => e.target.connectionId == saved.id)
          .toList()
        ..sort(
          (a, b) => (b.checkedAt ?? b.submittedAt).compareTo(
            a.checkedAt ?? a.submittedAt,
          ),
        );
  for (final entry in entries) {
    final notice = _operationNotice(entry);
    if (entry.phase == OperationPhase.uncertain) {
      attention.add(notice);
    } else {
      updates.add(notice);
    }
  }
  return NotificationFeed(
    attention: List.unmodifiable(attention),
    updates: List.unmodifiable(updates),
    loadingJournal: !operations.ready && operations.failure == null,
    serverName: saved.name,
  );
});

CompanionNotice _operationNotice(GuestOperation entry) {
  final (status, message, tone) = switch (entry.phase) {
    OperationPhase.submitting => (
      'Submitting',
      'The request is being sent. Completion is not yet known.',
      NoticeTone.information,
    ),
    OperationPhase.accepted => (
      'Accepted',
      'The server accepted the request. Its task has not completed yet.',
      NoticeTone.information,
    ),
    OperationPhase.running => (
      'In progress',
      'The server task is still running.',
      NoticeTone.information,
    ),
    OperationPhase.succeeded => (
      'Completed',
      'The matching server task finished with an OK result.',
      NoticeTone.success,
    ),
    OperationPhase.failed => (
      'Failed',
      'The server task finished without an OK result. Review Activity for details.',
      NoticeTone.attention,
    ),
    OperationPhase.rejected => (
      'Rejected',
      'The request was rejected. No successful completion is recorded.',
      NoticeTone.attention,
    ),
    OperationPhase.uncertain => (
      'Outcome unknown',
      'Review Activity before another action on this VM or LXC. Proxmie will not resubmit the request.',
      NoticeTone.attention,
    ),
    OperationPhase.resolved => (
      'Reviewed',
      'This uncertain request was explicitly reviewed. That does not verify successful task completion.',
      NoticeTone.information,
    ),
  };
  return CompanionNotice(
    id: entry.id,
    title: '${entry.action.label} · ${entry.guestName}',
    detail:
        '${entry.target.kind.shortLabel} ${entry.target.id} · ${entry.target.node} · $status',
    message: message,
    tone: tone,
    route: '/guests/activity',
    actionLabel: 'View activity',
    checkedAt: entry.checkedAt ?? entry.submittedAt,
  );
}
