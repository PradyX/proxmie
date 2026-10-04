import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';

/// Schema 2 adds the bounded guest projection used by the favorites widget.
/// Everything here is display-only: names are capped, control characters are
/// stripped and connection metadata or raw failures are never serialized.
const int labSnapshotSchema = 2;
const int labSnapshotGuestLimit = 150;

/// Display-only projection. Never serialize connection metadata or raw failures.
Map<String, Object?>? labSnapshot(
  LiveConnectionState live,
  LiveInventoryState inventory,
  int attention,
) {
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
