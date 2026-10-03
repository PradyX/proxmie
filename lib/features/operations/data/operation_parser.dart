import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/guest_operation.dart';

class OperationParser {
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'The server returned incomplete operation information. Check Proxmox before trying another action.',
  );
  static String taskId(Object? value, GuestTarget target, GuestAction action) {
    if (value is! String ||
        value.length > 1024 ||
        RegExp(r'[\x00-\x20\x7f]').hasMatch(value)) {
      throw invalid;
    }
    final parts = value.split(':');
    if (parts.length != 9 ||
        parts[0] != 'UPID' ||
        parts[1] != target.node ||
        parts[5] != target.taskType(action) ||
        parts[6] != '${target.id}' ||
        parts[7].isEmpty ||
        parts[8].isNotEmpty ||
        !parts
            .sublist(2, 5)
            .every((v) => RegExp(r'^[A-Fa-f0-9]{8,16}$').hasMatch(v))) {
      throw invalid;
    }
    return value;
  }

  static void preflight(
    Object? value,
    GuestTarget target,
    GuestAction action,
    String name,
  ) {
    if (value is! Map ||
        value['permissions'] is! Map ||
        value['current'] is! Map) {
      throw invalid;
    }
    final permissions = value['permissions'] as Map;
    final granted = permissions['/vms/${target.id}'];
    // Values describe propagation. Zero is an exact-path grant, not denial.
    if (granted is! Map ||
        !granted.containsKey('VM.PowerMgmt') ||
        ![0, 1, false, true].contains(granted['VM.PowerMgmt'])) {
      throw const ConnectionFailure(
        ConnectionProblem.permission,
        'This sign-in cannot change this VM or LXC’s power state. Read-only access still works. VM.PowerMgmt must be granted to the user, and its token if using one on this VM or LXC’s path.',
      );
    }
    final current = value['current'] as Map;
    final ha = current['ha'];
    if (ha != null &&
        (ha is! Map ||
            (ha['managed'] != null &&
                ha['managed'] != 0 &&
                ha['managed'] != false))) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'HA-managed VMs and LXCs are not supported by these first power actions. Use Proxmox’s HA controls for this VM or LXC.',
      );
    }
    if (current['vmid'] != target.id ||
        current['status'] != action.requiredStatus.name ||
        current['lock'] != null ||
        current['template'] == 1 ||
        current['template'] == true ||
        (current['name'] != null && current['name'] != name)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The VM or LXC changed, is locked, or is not in the expected state. Refresh its details before another action.',
      );
    }
  }

  static OperationPhase taskStatus(Object? value, GuestOperation operation) {
    if (value is! Map ||
        value['upid'] != operation.taskId ||
        value['node'] != operation.target.node ||
        value['id'].toString() != '${operation.target.id}' ||
        value['type'] != operation.target.taskType(operation.action)) {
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
