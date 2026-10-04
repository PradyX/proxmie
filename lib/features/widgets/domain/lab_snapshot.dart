import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';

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
  return {
    'schema': 1,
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
  };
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
