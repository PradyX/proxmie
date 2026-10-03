import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/notification_history.dart';

final notificationClockProvider = Provider<DateTime Function()>(
  (ref) => DateTime.now,
);

class NoticeObservation {
  const NoticeObservation(
    this.source,
    this.code,
    this.revision, {
    this.scope = const EventScope(),
    this.occurredAt,
    this.evidence = EventEvidence.appObservation,
    this.confirmations = 1,
    this.initialCode,
    this.initialEvent = false,
    this.baseline = false,
    this.cooldown = Duration.zero,
    this.gap = false,
    this.silent = false,
  });
  final String source;
  final EventCode code;
  final DateTime revision;
  final EventScope scope;
  final DateTime? occurredAt;
  final EventEvidence evidence;
  final int confirmations;
  final EventCode? initialCode;
  final bool initialEvent, baseline, gap, silent;
  final Duration cooldown;
}

class ObservationBatch {
  const ObservationBatch(
    this.connectionId,
    this.observedAt,
    this.observations, {
    this.operationsReady = false,
  });
  final String connectionId;
  final DateTime observedAt;
  final List<NoticeObservation> observations;
  final bool operationsReady;
}

/// Watches existing state only. No transport calls or independent polling.
final notificationObservationsProvider = Provider<ObservationBatch?>((ref) {
  final live = ref.watch(liveConnectionProvider);
  final saved = live.saved;
  if (saved == null || live.busy) return null;
  final now = ref.read(notificationClockProvider)();
  final observed = <NoticeObservation>[];
  void add(String source, EventCode code, {DateTime? revision}) =>
      observed.add(NoticeObservation(source, code, revision ?? now));
  add(
    'connection',
    live.connected
        ? EventCode.connected
        : {
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
          }.contains(live.failure?.problem)
        ? EventCode.certificateReview
        : live.failure != null
        ? EventCode.connectionFailed
        : EventCode.disconnected,
    revision: live.connected ? live.verification?.checkedAt : null,
  );
  if (live.connected ||
      live.failure?.problem == ConnectionProblem.unreachable) {
    add(
      'reachability',
      live.connected
          ? EventCode.reachabilityRecovered
          : EventCode.reachabilityLost,
      revision: live.connected ? live.verification?.checkedAt : null,
    );
  }
  if (saved.localBackup != null) {
    add(
      'fallback',
      saved.backupVerified
          ? EventCode.backupVerified
          : EventCode.backupUnverified,
    );
  }
  if (live.connected) {
    final v = live.verification!;
    final privileges = v.permissions.values.expand((p) => p).toSet();
    add(
      'route',
      v.activeUrl == saved.localBackup?.url
          ? EventCode.localRoute
          : EventCode.primaryRoute,
      revision: v.checkedAt,
    );
    add(
      'audit',
      privileges.contains('Sys.Audit') && privileges.contains('VM.Audit')
          ? EventCode.auditAvailable
          : EventCode.auditLimited,
      revision: v.checkedAt,
    );
    final inventory = ref.watch(liveInventoryProvider);
    final snapshot = inventory.snapshot;
    final owned = snapshot?.connectionId == saved.id;
    if (inventory.failure != null && (snapshot == null || owned)) {
      add('inventory', EventCode.inventoryFailed);
    }
    if (owned) {
      add(
        'freshness',
        inventory.fresh ? EventCode.inventoryFresh : EventCode.inventoryStale,
      );
      if (inventory.fresh && snapshot!.sourceUrl == v.activeUrl) {
        add(
          'inventory',
          EventCode.inventoryAvailable,
          revision: snapshot.checkedAt,
        );
        add(
          'completeness',
          snapshot.partial
              ? EventCode.inventoryPartial
              : EventCode.inventoryComplete,
          revision: snapshot.checkedAt,
        );
        for (final node in snapshot.nodes) {
          if (node.status == NodeStatus.unknown) continue;
          observed.add(
            NoticeObservation(
              'node:${node.name}',
              node.status == NodeStatus.offline
                  ? EventCode.nodeOffline
                  : EventCode.nodeOnline,
              snapshot.checkedAt,
              scope: EventScope(node: node.name),
              evidence: EventEvidence.inventoryObservation,
            ),
          );
        }
      }
    }
  }
  final operations = ref.watch(operationsProvider);
  if (operations.ready) {
    for (final entry in operations.entries.where(
      (e) => e.target.connectionId == saved.id,
    )) {
      observed.add(
        NoticeObservation(
          'operation:${entry.id}',
          EventCode.values.byName(entry.phase.name),
          entry.checkedAt ?? entry.submittedAt,
          occurredAt: entry.checkedAt ?? entry.submittedAt,
          scope: EventScope(
            node: entry.target.node,
            kind: entry.target.kind,
            guestId: entry.target.id,
            action: entry.action,
          ),
          evidence: switch (entry.phase) {
            OperationPhase.succeeded ||
            OperationPhase.failed => EventEvidence.taskResult,
            OperationPhase.resolved => EventEvidence.userReview,
            _ => EventEvidence.appObservation,
          },
        ),
      );
    }
  }
  return ObservationBatch(
    saved.id,
    now,
    List.unmodifiable(observed),
    operationsReady: operations.ready,
  );
});
