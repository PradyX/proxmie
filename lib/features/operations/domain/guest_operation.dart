import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

enum GuestAction { start, shutdown, reboot }

extension GuestActionDescription on GuestAction {
  String get label => switch (this) {
    GuestAction.start => 'Start',
    GuestAction.shutdown => 'Graceful shutdown',
    GuestAction.reboot => t.guestManagement.reboot,
  };
  String get consequence => switch (this) {
    GuestAction.start => 'This starts the VM or LXC and its services.',
    GuestAction.shutdown =>
      'This asks the VM or LXC to shut down cleanly. Its services will become unavailable. If it does not respond, Proxmie will not force it off.',
    GuestAction.reboot => t.guestManagement.rebootWarning,
  };
  GuestStatus get requiredStatus =>
      this == GuestAction.start ? GuestStatus.stopped : GuestStatus.running;
}

class GuestTarget {
  const GuestTarget(this.connectionId, this.node, this.kind, this.id);
  factory GuestTarget.fromGuest(LiveGuest guest) =>
      GuestTarget(guest.connectionId, guest.node, guest.kind, guest.id);
  final String connectionId, node;
  final GuestKind kind;
  final int id;
  String get apiKind => kind == GuestKind.vm ? 'qemu' : 'lxc';
  String get key => '$connectionId/${kind.name}/$id';
  String get apiPath => 'nodes/$node/$apiKind/$id';
  bool get valid =>
      StorageTarget.validSegment(node) && id > 0 && id <= 999999999;
  String taskType(GuestAction action) =>
      '${kind == GuestKind.vm ? 'qm' : 'vz'}${action.name}';
  @override
  bool operator ==(Object other) =>
      other is GuestTarget &&
      other.connectionId == connectionId &&
      other.node == node &&
      other.kind == kind &&
      other.id == id;
  @override
  int get hashCode => Object.hash(connectionId, node, kind, id);
}

enum OperationPhase {
  submitting,
  accepted,
  running,
  succeeded,
  failed,
  rejected,
  uncertain,
  resolved,
}

class GuestOperation {
  const GuestOperation({
    required this.id,
    required this.target,
    required this.guestName,
    required this.serverName,
    required this.action,
    required this.phase,
    required this.submittedAt,
    required this.fingerprint,
    required this.routes,
    this.taskId,
    this.checkedAt,
    this.message,
  });
  final String id, guestName, serverName;
  final GuestTarget target;
  final GuestAction action;
  final OperationPhase phase;
  final DateTime submittedAt;
  final DateTime? checkedAt;
  final String fingerprint;
  final List<String> routes;
  // Opaque reference stays in secure storage/application memory, never logs.
  final String? taskId, message;
  bool get blocksTarget => {
    OperationPhase.submitting,
    OperationPhase.accepted,
    OperationPhase.running,
    OperationPhase.uncertain,
  }.contains(phase);
  bool get tracking =>
      phase == OperationPhase.accepted || phase == OperationPhase.running;
  GuestOperation copyWith({
    OperationPhase? phase,
    String? taskId,
    DateTime? checkedAt,
    String? message,
  }) => GuestOperation(
    id: id,
    target: target,
    guestName: guestName,
    serverName: serverName,
    action: action,
    phase: phase ?? this.phase,
    submittedAt: submittedAt,
    fingerprint: fingerprint,
    routes: routes,
    taskId: taskId ?? this.taskId,
    checkedAt: checkedAt ?? this.checkedAt,
    message: message,
  );
}

/// A short-lived confirmation describes one verified target and route.
class PreparedGuestAction {
  const PreparedGuestAction({
    required this.target,
    required this.guestName,
    required this.serverName,
    required this.action,
    required this.verification,
    required this.createdAt,
  });
  final GuestTarget target;
  final String guestName, serverName;
  final GuestAction action;
  final ConnectionVerification verification;
  final DateTime createdAt;
}
