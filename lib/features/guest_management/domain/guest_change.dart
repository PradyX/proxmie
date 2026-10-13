import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'guest_configuration.dart';

class GuestChange {
  const GuestChange({
    required this.id,
    required this.target,
    required this.name,
    required this.kind,
    required this.phase,
    required this.submittedAt,
    required this.fingerprint,
    required this.route,
    required this.expected,
    this.taskId,
    this.message,
  });
  final String id, name, fingerprint, route;
  final GuestTarget target;
  final GuestChangeKind kind;
  final OperationPhase phase;
  final DateTime submittedAt;
  final Map<String, Object?> expected;
  final String? taskId, message;
  bool get blocks => {
    OperationPhase.submitting,
    OperationPhase.accepted,
    OperationPhase.running,
    OperationPhase.uncertain,
  }.contains(phase);
  GuestChange copy({
    required OperationPhase phase,
    String? taskId,
    String? message,
  }) => GuestChange(
    id: id,
    target: target,
    name: name,
    kind: kind,
    phase: phase,
    submittedAt: submittedAt,
    fingerprint: fingerprint,
    route: route,
    expected: expected,
    taskId: taskId ?? this.taskId,
    message: message,
  );
  String get taskType => switch (kind) {
    GuestChangeKind.backup => 'vzdump',
    GuestChangeKind.edit => 'config',
    GuestChangeKind.grow => 'resize',
    GuestChangeKind.snapshot =>
      '${target.apiKind == 'qemu' ? 'qm' : 'vz'}snapshot',
    GuestChangeKind.rollback =>
      '${target.apiKind == 'qemu' ? 'qm' : 'vz'}rollback',
  };
  String validateTask(Object? raw) {
    if (raw is! String ||
        raw.length > 1024 ||
        RegExp(r'[\x00-\x20\x7f/]').hasMatch(raw)) {
      throw managementInvalid;
    }
    final parts = raw.split(':');
    if (parts.length != 9 ||
        parts[0] != 'UPID' ||
        parts[1] != target.node ||
        parts[5] != taskType ||
        parts[6] != '${target.id}' ||
        parts[7].isEmpty ||
        parts[8].isNotEmpty ||
        !parts
            .sublist(2, 5)
            .every((p) => RegExp(r'^[A-Fa-f0-9]{8,16}$').hasMatch(p))) {
      throw managementInvalid;
    }
    return raw;
  }
}

class PreparedGuestChange {
  PreparedGuestChange(
    this.configuration,
    this.kind,
    Map<String, Object?> body,
    this.verification,
  ) : body = Map.unmodifiable(body),
      createdAt = DateTime.now();
  final GuestConfiguration configuration;
  final GuestChangeKind kind;
  final Map<String, Object?> body;
  final ConnectionVerification verification;
  final DateTime createdAt;
}
