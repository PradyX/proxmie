import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

const managementInvalid = ConnectionFailure(
  ConnectionProblem.response,
  'Guest information changed or is incomplete. Refresh and review the guest again.',
);

enum GuestChangeKind { edit, grow, snapshot, rollback, backup }

class GuestConfiguration {
  GuestConfiguration({
    required this.target,
    required this.config,
    required this.current,
    required this.pending,
    required this.status,
    required this.permissions,
  });
  factory GuestConfiguration.parse(GuestTarget target, Object? data) {
    if (data is! Map ||
        data['config'] is! Map ||
        data['currentConfig'] is! Map ||
        data['pending'] is! List ||
        data['current'] is! Map ||
        data['permissions'] is! Map) {
      throw managementInvalid;
    }
    final config = Map<String, Object?>.from(data['config'] as Map);
    final current = Map<String, Object?>.from(data['currentConfig'] as Map);
    final status = Map<String, Object?>.from(data['current'] as Map);
    final rawPermissions = (data['permissions'] as Map)['/vms/${target.id}'];
    if (status['vmid'] != target.id ||
        !{'running', 'stopped'}.contains(status['status']) ||
        config['digest'] is! String ||
        !RegExp(r'^[a-fA-F0-9]{40}$').hasMatch(config['digest'] as String) ||
        rawPermissions is! Map) {
      throw managementInvalid;
    }
    final pending = <String, Object?>{};
    for (final row in data['pending'] as List) {
      if (row is! Map || row['key'] is! String) throw managementInvalid;
      if (row.containsKey('pending') || row['delete'] == 1) {
        pending[row['key'] as String] = row['pending'];
      }
    }
    return GuestConfiguration(
      target: target,
      config: Map.unmodifiable(config),
      current: Map.unmodifiable(current),
      pending: Map.unmodifiable(pending),
      status: Map.unmodifiable(status),
      permissions: Set.unmodifiable(rawPermissions.keys.cast<String>()),
    );
  }
  final GuestTarget target;
  final Map<String, Object?> config, current, pending, status;
  final Set<String> permissions;
  String get nameKey => target.kind == GuestKind.vm ? 'name' : 'hostname';
  String get name => config[nameKey]?.toString() ?? '${target.id}';
  String get digest => config['digest'] as String;
  bool get locked => config['lock'] != null || status['lock'] != null;
  bool get template => config['template'] == 1 || config['template'] == true;
  Map<String, int> get disks {
    final result = <String, int>{};
    for (final entry in config.entries) {
      if (!(target.kind == GuestKind.vm
              ? RegExp(r'^(scsi|virtio|sata|ide)\d+$')
              : RegExp(r'^(rootfs|mp\d+)$'))
          .hasMatch(entry.key)) {
        continue;
      }
      if (entry.value is! String) continue;
      final value = entry.value as String;
      if (value.contains('media=cdrom') ||
          value.contains('cloudinit') ||
          !value.split(',').first.contains(':')) {
        continue;
      }
      final match = RegExp(
        r'(?:^|,)size=(\d+(?:\.\d+)?)([KMGT])(?:,|$)',
      ).firstMatch(value);
      if (match == null) continue;
      final unit = {
        'K': 1024,
        'M': 1048576,
        'G': 1073741824,
        'T': 1099511627776,
      }[match[2]]!;
      result[entry.key] = (double.parse(match[1]!) * unit).round();
    }
    return result;
  }

  Map<String, Object?> edits(Map<String, Object?> desired) {
    const fields = {
      'cores',
      'memory',
      'name',
      'hostname',
      'tags',
      'startup',
      'onboot',
    };
    if (desired.keys.any(
      (k) =>
          !fields.contains(k) ||
          (k == 'name' && nameKey != 'name') ||
          (k == 'hostname' && nameKey != 'hostname'),
    )) {
      throw managementInvalid;
    }
    final changes = <String, Object?>{};
    for (final e in desired.entries) {
      final value = e.value;
      if (e.key == 'cores' && (value is! int || value < 1 || value > 128) ||
          e.key == 'memory' &&
              (value is! int ||
                  value < (target.kind == GuestKind.vm ? 128 : 16) ||
                  value > 1048576) ||
          e.key == nameKey &&
              (value is! String ||
                  !RegExp(
                    r'^[A-Za-z0-9][A-Za-z0-9_.-]{0,62}$',
                  ).hasMatch(value)) ||
          e.key == 'tags' &&
              (value is! String ||
                  value.length > 1024 ||
                  (value.isNotEmpty &&
                      !value
                          .split(';')
                          .every(
                            (t) => RegExp(
                              r'^[A-Za-z0-9_][A-Za-z0-9_.+-]{0,63}$',
                            ).hasMatch(t),
                          ))) ||
          e.key == 'startup' &&
              (value is! String ||
                  !RegExp(
                    r'^order=\d{1,6}(?:,up=\d{1,6})?(?:,down=\d{1,6})?$',
                  ).hasMatch(value)) ||
          e.key == 'onboot' && value != 0 && value != 1) {
        throw managementInvalid;
      }
      if ((config[e.key] ?? (e.key == 'onboot' ? 0 : '')).toString() !=
          value.toString()) {
        changes[e.key] = value;
      }
    }
    return changes;
  }

  void authorize(GuestChangeKind kind, Map<String, Object?> body) {
    if (locked || template) {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'Locked guests and templates cannot be edited here.',
      );
    }
    if (kind == GuestChangeKind.rollback &&
        !permissions.contains('VM.Snapshot') &&
        !permissions.contains('VM.Snapshot.Rollback')) {
      throw const ConnectionFailure(
        ConnectionProblem.permission,
        'VM.Snapshot.Rollback permission is required for this guest.',
      );
    }
    final required = kind == GuestChangeKind.backup
        ? {'VM.Backup'}
        : kind == GuestChangeKind.rollback
        ? <String>{}
        : kind == GuestChangeKind.snapshot
        ? {'VM.Snapshot'}
        : kind == GuestChangeKind.grow
        ? {'VM.Config.Disk'}
        : {
            for (final key in body.keys)
              if (key != 'digest')
                switch (key) {
                  'cores' => 'VM.Config.CPU',
                  'memory' => 'VM.Config.Memory',
                  _ => 'VM.Config.Options',
                },
          };
    if (!permissions.containsAll(required)) {
      throw const ConnectionFailure(
        ConnectionProblem.permission,
        'The guest configuration permission for these fields is missing.',
      );
    }
  }

  bool matches(Map<String, Object?> expected) => expected.entries.every(
    (e) => (config[e.key] ?? '').toString() == e.value.toString(),
  );
}
