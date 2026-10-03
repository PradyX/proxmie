import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'package:proxmie/features/notifications/application/notification_observations.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import '../domain/health_policy.dart';

/// Evaluates only fresh, verified inventory supplied by the foreground collector.
List<NoticeObservation> healthObservations(
  LiveInventory snapshot,
  HealthPolicy policy,
  NotificationLedger ledger,
) {
  final result = <NoticeObservation>[];
  final cooldown = Duration(minutes: policy.cooldownMinutes);
  void add(
    String source,
    EventCode code,
    EventScope scope, {
    EventCode? initial,
  }) {
    result.add(
      NoticeObservation(
        source,
        code,
        snapshot.checkedAt,
        scope: scope,
        evidence: EventEvidence.inventoryObservation,
        confirmations: policy.samples,
        initialCode: initial,
        initialEvent: initial != null,
        cooldown: cooldown,
      ),
    );
  }

  void pressure(
    String source,
    double? fraction,
    int threshold,
    EventCode high,
    EventCode normal,
    EventScope scope,
  ) {
    final prior = ledger.checkpoints
        .where(
          (c) => c.connectionId == snapshot.connectionId && c.source == source,
        )
        .firstOrNull;
    final active = prior?.code == high;
    final valid = fraction != null && fraction.isFinite && fraction >= 0;
    final code = !valid
        ? EventCode.metricUnknown
        : fraction * 100 >= (active ? threshold - 10 : threshold)
        ? high
        : normal;
    add(source, code, scope, initial: normal);
  }

  for (final mount in snapshot.storages) {
    final scope = EventScope(
      node: mount.target.node,
      storage: mount.target.storage,
    );
    final source = 'storage:${mount.target.node}:${mount.target.storage}';
    add(
      '$source:availability',
      switch (mount.status) {
        StorageStatus.available => EventCode.storageAvailable,
        StorageStatus.unavailable => EventCode.storageUnavailable,
        StorageStatus.unknown => EventCode.storageUnknown,
      },
      scope,
      initial: EventCode.storageAvailable,
    );
    if (policy.storagePressure) {
      pressure(
        '$source:pressure',
        mount.status == StorageStatus.available ? mount.fraction : null,
        policy.storagePercent,
        EventCode.storagePressure,
        EventCode.storageNormal,
        scope,
      );
    }
  }
  void metrics(String identity, ResourceMetrics metrics, EventScope scope) {
    pressure(
      'cpu:$identity',
      metrics.cpu,
      policy.cpuPercent,
      EventCode.cpuPressure,
      EventCode.cpuNormal,
      scope,
    );
    pressure(
      'memory:$identity',
      metrics.memoryFraction,
      policy.memoryPercent,
      EventCode.memoryPressure,
      EventCode.memoryNormal,
      scope,
    );
  }

  if (policy.resourcePressure) {
    for (final node in snapshot.nodes) {
      metrics(
        'node:${node.name}',
        node.status == NodeStatus.online
            ? node.metrics
            : const ResourceMetrics(),
        EventScope(node: node.name),
      );
    }
  }
  for (final guest in snapshot.guests.where((g) => !g.template)) {
    final scope = EventScope(
      node: guest.node,
      kind: guest.kind,
      guestId: guest.id,
    );
    if (policy.stateGuests.contains(guest.routeId)) {
      add('guest:${guest.routeId}', switch (guest.status) {
        GuestStatus.running => EventCode.guestRunning,
        GuestStatus.stopped => EventCode.guestStopped,
        GuestStatus.unknown => EventCode.guestUnknown,
      }, scope);
    }
    if (policy.resourcePressure) {
      metrics(
        guest.routeId,
        guest.status == GuestStatus.running
            ? guest.metrics
            : const ResourceMetrics(),
        scope,
      );
    }
  }
  final visible = result.map((o) => o.source).toSet();
  for (final c in ledger.checkpoints.where(
    (c) =>
        c.connectionId == snapshot.connectionId && !visible.contains(c.source),
  )) {
    final unknown = c.source.startsWith('guest:')
        ? EventCode.guestUnknown
        : c.source.startsWith('storage:')
        ? c.source.endsWith(':availability')
              ? EventCode.storageUnknown
              : EventCode.metricUnknown
        : c.source.startsWith('cpu:') || c.source.startsWith('memory:')
        ? EventCode.metricUnknown
        : null;
    if (unknown != null) {
      result.add(
        NoticeObservation(c.source, unknown, snapshot.checkedAt, silent: true),
      );
    }
  }
  return result;
}
