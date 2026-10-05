import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';

/// Schema 3 adds the bounded guest projection used by the favorites widget and
/// the observed backup result used by the backup widget. Everything here is
/// display-only: names are capped, control characters are stripped and
/// connection metadata or raw failures are never serialized.
const int labSnapshotSchema = 3;
const int labSnapshotGuestLimit = 150;

/// True when this projection carries connection identity but no observation
/// data because this session has not read the server yet (read pending or
/// failed while the connection is not blocked). Publishing it would overwrite
/// the persisted last-known record — real observed data from an earlier
/// session — with nulls, so the bridge skips it instead. Blocked connections
/// ('unavailable') and connection switches still publish and downgrade honestly.
bool labSnapshotIsPlaceholder(
  Map<String, Object?>? snapshot,
  LiveInventoryState inventory,
) {
  return snapshot != null &&
      snapshot['status'] == 'lastKnown' &&
      snapshot['checkedAt'] == null &&
      inventory.snapshot == null;
}

/// Display-only projection. Never serialize connection metadata or raw failures.
Map<String, Object?>? labSnapshot(
  LiveConnectionState live,
  LiveInventoryState inventory,
  int attention, {
  BackupObserverState backup = const BackupObserverState(),
}) {
  final saved = live.saved;
  if (saved == null) return null;
  final snapshot = inventory.snapshot;
  final blocked =
      !saved.autoConnect ||
      {
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
        ConnectionProblem.permission,
      }.contains(live.failure?.problem ?? inventory.failure?.problem);
  final matching = !blocked && snapshot?.connectionId == saved.id;
  final verified =
      matching &&
      live.phase == LivePhase.connected &&
      live.verification?.activeUrl == snapshot!.sourceUrl &&
      inventory.fresh;
  final name = saved.name.replaceAll(RegExp(r'[\x00-\x1f\x7f]'), '');
  final selectable = matching ? _selectable(snapshot!) : const <LiveGuest>[];
  return {
    'schema': labSnapshotSchema,
    'connectionId': saved.id,
    'name': name.substring(0, name.length.clamp(0, 80)),
    'status': blocked
        ? 'unavailable'
        : verified
        ? 'observed'
        : 'lastKnown',
    'checkedAt': matching ? snapshot!.checkedAt.millisecondsSinceEpoch : null,
    'running': matching ? snapshot!.running : null,
    'stopped': matching ? snapshot!.stopped : null,
    'unknown': matching ? snapshot!.unknown : null,
    'partial': matching ? snapshot!.partial : false,
    'attention': verified ? attention : null,
    'guests': matching ? _projection(selectable) : null,
    'guestsTruncated': matching && selectable.length > labSnapshotGuestLimit,
    'backup': matching ? _backupProjection(snapshot!, backup) : null,
  };
}

/// Most recent observed backup evidence for the active connection only. The
/// widget never claims a stored archive or a completed restore.
Map<String, Object?> _backupProjection(
  LiveInventory snapshot,
  BackupObserverState backup,
) {
  // Evidence from another saved connection or another active route is dropped.
  final owned =
      backup.connectionId == snapshot.connectionId &&
      (backup.sourceUrl == null || backup.sourceUrl == snapshot.sourceUrl);
  final active = owned ? backup : const BackupObserverState();
  ObservedBackup? current;
  ObservedBackup? latest;
  for (final task in active.tasks) {
    if (task.result == ObservedBackupResult.running) {
      if (current == null || task.startedAt.isAfter(current.startedAt)) {
        current = task;
      }
    } else if (latest == null) {
      latest = task;
    } else {
      final at = task.endedAt ?? task.startedAt;
      final best = latest.endedAt ?? latest.startedAt;
      if (at.isAfter(best)) latest = task;
    }
  }
  final chosen = current ?? latest;
  final failure = active.failure;
  final reason = switch (failure?.problem) {
    null => null,
    ConnectionProblem.permission => 'permission',
    ConnectionProblem.unreachable ||
    ConnectionProblem.authentication ||
    ConnectionProblem.certificate ||
    ConnectionProblem.certificateChanged => 'unreachable',
    _ => 'unknown',
  };
  final coverage = active.coverage.isEmpty
      ? 'unknown'
      : active.coverage.every((c) => c.complete)
      ? 'complete'
      : 'partial';
  LiveGuest? guest;
  if (chosen?.guestId != null) {
    for (final candidate in snapshot.guests) {
      if (candidate.id == chosen!.guestId) {
        guest = candidate;
        break;
      }
    }
  }
  return {
    'status': chosen == null
        ? (failure == null ? 'unknown' : 'unavailable')
        : switch (chosen.result) {
            ObservedBackupResult.running => 'running',
            ObservedBackupResult.succeeded => 'succeeded',
            ObservedBackupResult.warning => 'warning',
            ObservedBackupResult.failed => 'failed',
            ObservedBackupResult.unknown => 'unknown',
          },
    'reason': reason,
    'coverage': coverage,
    'checkedAt': active.checkedAt?.millisecondsSinceEpoch,
    'guestId': guest?.routeId,
    'guestName': guest == null ? null : _displayName(guest.name),
    'node': chosen == null ? null : _displayName(chosen.node),
    'startedAt': chosen?.startedAt.millisecondsSinceEpoch,
    'endedAt': chosen?.endedAt?.millisecondsSinceEpoch,
    'durationSeconds': chosen?.durationSeconds,
  };
}

List<LiveGuest> _selectable(LiveInventory snapshot) =>
    snapshot.guests.where((guest) => !guest.template).toList()..sort((a, b) {
      final kind = a.kind.name.compareTo(b.kind.name);
      return kind != 0 ? kind : a.id.compareTo(b.id);
    });

List<Map<String, Object?>> _projection(List<LiveGuest> guests) => [
  for (final guest in guests.take(labSnapshotGuestLimit))
    {
      'id': guest.routeId,
      'kind': guest.kind.name,
      'name': _displayName(guest.name),
      'status': guest.status.name,
      // Stopped, unknown and template guests have no current usage.
      'cpu': guest.status == GuestStatus.running
          ? _fraction(guest.metrics.cpu)
          : null,
      'memory': guest.status == GuestStatus.running
          ? guest.metrics.memory
          : null,
      'maxMemory': guest.status == GuestStatus.running
          ? guest.metrics.maxMemory
          : null,
    },
];

double? _fraction(double? value) =>
    value == null || !value.isFinite ? null : value.clamp(0, 1).toDouble();

String _displayName(String raw) {
  final clean = raw.replaceAll(RegExp(r'[\x00-\x1f\x7f]'), '');
  return clean.substring(0, clean.length.clamp(0, 80));
}

/// Widget input selects an opaque connection only; routes are app-owned.
String labWidgetRoute(Object? input, String? activeConnection) {
  if (input is! Map ||
      input['connectionId'] != activeConnection ||
      activeConnection == null) {
    return '/connections';
  }
  return '/home';
}

final _guestKey = RegExp(r'^(vm|container)-\d+$');

/// A favorites row resolves to one fixed guest-detail route on the active
/// server. The native side never supplies a route or an arbitrary link.
String favoriteWidgetRoute(Object? input, String? activeConnection) {
  if (input is! Map ||
      activeConnection == null ||
      input['connectionId'] != activeConnection) {
    return '/connections';
  }
  final guest = input['guest'];
  if (guest is! String || !_guestKey.hasMatch(guest)) return '/connections';
  return '/guests/$guest';
}
