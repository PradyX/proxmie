import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/guest_configuration.dart';
import '../domain/guest_change.dart';

abstract interface class GuestChangeStore {
  Future<List<GuestChange>> load();
  Future<void> save(List<GuestChange> entries);
}

class SecureGuestChangeStore implements GuestChangeStore {
  SecureGuestChangeStore({FlutterSecureStorage? storage})
    : _storage = storage ?? PlatformSecureStorage.connectionRecords;
  final FlutterSecureStorage _storage;
  static const key = 'proxmie.guest.changes.v1';
  static const failure = ConnectionFailure(
    ConnectionProblem.storage,
    'Guest operation records could not be verified. Reload them before another change.',
  );
  static String encode(List<GuestChange> entries) => jsonEncode({
    'schema': 1,
    'entries': entries
        .map(
          (e) => {
            'id': e.id,
            'connection': e.target.connectionId,
            'node': e.target.node,
            'guest': e.target.id,
            'type': e.target.kind.name,
            'name': e.name,
            'kind': e.kind.name,
            'phase': e.phase.name,
            'time': e.submittedAt.toUtc().toIso8601String(),
            'fingerprint': e.fingerprint,
            'route': e.route,
            'expected': e.expected,
            'task': e.taskId,
            'message': e.message,
          },
        )
        .toList(),
  });
  static List<GuestChange> decode(String raw) {
    try {
      if (raw.length > 256 * 1024) throw failure;
      final data = jsonDecode(raw) as Map;
      final rows = data['entries'] as List;
      if (data['schema'] != 1 || rows.length > 50) throw failure;
      final ids = <String>{};
      return List.unmodifiable(
        rows.map((r) {
          final target = GuestTarget(
            r['connection'] as String,
            r['node'] as String,
            GuestKind.values.byName(r['type'] as String),
            r['guest'] as int,
          );
          final e = GuestChange(
            id: r['id'] as String,
            target: target,
            name: r['name'] as String,
            kind: GuestChangeKind.values.byName(r['kind'] as String),
            phase: OperationPhase.values.byName(r['phase'] as String),
            submittedAt: DateTime.parse(r['time'] as String),
            fingerprint: r['fingerprint'] as String,
            route: r['route'] as String,
            expected: Map.unmodifiable(
              Map<String, Object?>.from(r['expected'] as Map),
            ),
            taskId: r['task'] as String?,
            message: r['message'] as String?,
          );
          if (!target.valid ||
              !RegExp(r'^server-[a-f0-9]{32}$').hasMatch(target.connectionId) ||
              !RegExp(r'^change-[a-f0-9]{32}$').hasMatch(e.id) ||
              !ids.add(e.id) ||
              !RegExp(r'^[a-f0-9]{64}$').hasMatch(e.fingerprint) ||
              ServerAddress.parse(e.route).uri.scheme != 'https' ||
              e.name.isEmpty ||
              e.name.length > 256 ||
              RegExp(r'[\x00-\x1f\x7f]').hasMatch(e.name) ||
              (e.message != null &&
                  (e.message!.length > 2048 ||
                      RegExp(r'[\x00-\x1f\x7f]').hasMatch(e.message!))) ||
              e.expected.isEmpty ||
              e.expected.keys.any(
                (k) => !{
                  'cores',
                  'memory',
                  'name',
                  'hostname',
                  'tags',
                  'startup',
                  'onboot',
                  'disk',
                  'size',
                  'snapname',
                  'description',
                  'vmstate',
                  'start',
                  'vmid',
                  'storage',
                  'mode',
                  'compress',
                  'remove',
                }.contains(k),
              )) {
            throw failure;
          }
          if (e.taskId != null) e.validateTask(e.taskId);
          return e.phase == OperationPhase.submitting
              ? e.copy(phase: OperationPhase.uncertain)
              : e;
        }),
      );
    } catch (_) {
      throw failure;
    }
  }

  @override
  Future<List<GuestChange>> load() async {
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? [] : decode(raw);
    } catch (_) {
      throw failure;
    }
  }

  @override
  Future<void> save(List<GuestChange> entries) async {
    try {
      final raw = encode(entries);
      decode(raw);
      await _storage.write(key: key, value: raw);
      if (await _storage.read(key: key) != raw) throw failure;
    } catch (_) {
      throw failure;
    }
  }
}
