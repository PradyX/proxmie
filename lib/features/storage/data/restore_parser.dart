import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/restore.dart';

/// Reads only what a restore task must prove: that the UPID belongs to this
/// node, this kind and this VM/LXC ID, and that its outcome is one of the two
/// documented terminal values. Exit text is never retained.
class RestoreParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The restore task could not be confirmed. Check the node’s tasks in Proxmox before trying anything else; Proxmie never resends a restore.',
  );

  static String taskId(
    Object? value, {
    required String node,
    required RestoreKind kind,
    required int vmid,
  }) {
    if (value is! String ||
        value.length > 1024 ||
        RegExp(r'[\x00-\x20\x7f/]').hasMatch(value)) {
      throw invalid;
    }
    final parts = value.split(':');
    if (parts.length != 9 ||
        parts[0] != 'UPID' ||
        parts[1] != node ||
        !parts
            .sublist(2, 5)
            .every((v) => RegExp(r'^[a-fA-F0-9]{8,9}$').hasMatch(v)) ||
        parts[5] != kind.taskType ||
        parts[6] != '$vmid' ||
        parts[7].isEmpty ||
        parts[8].isNotEmpty) {
      throw invalid;
    }
    return value;
  }

  static OperationPhase taskStatus(Object? value, RestoreRecord record) {
    if (value is! Map ||
        value['upid'] != record.taskId ||
        value['node'] != record.node ||
        value['type'] != record.kind.taskType) {
      throw invalid;
    }
    return switch (value['status']) {
      'running' when value['exitstatus'] == null => OperationPhase.running,
      'stopped' when value['exitstatus'] == 'OK' => OperationPhase.succeeded,
      'stopped'
          when value['exitstatus'] is String &&
              (value['exitstatus'] as String).isNotEmpty =>
        OperationPhase.failed,
      _ => throw invalid,
    };
  }
}
