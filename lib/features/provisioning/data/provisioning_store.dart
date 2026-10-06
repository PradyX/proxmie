import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/provisioning.dart';
import 'provisioning_parser.dart';

abstract interface class ProvisioningStore {
  Future<List<ProvisionRecord>> load();
  Future<void> save(List<ProvisionRecord> records);
}

/// A separate schema-1 key in the existing connection secure-storage
/// namespace. It never stores a password or the raw creation payload: an
/// uncertain request can only be reconciled, never reconstructed.
class SecureProvisioningStore implements ProvisioningStore {
  SecureProvisioningStore({FlutterSecureStorage? storage})
    : _storage =
          storage ??
          const FlutterSecureStorage(
            mOptions: MacOsOptions(
              accountName: 'proxmie.connections.v1',
              usesDataProtectionKeychain: false,
            ),
            aOptions: AndroidOptions(
              migrateWithBackup: true,
              resetOnError: false,
            ),
          );
  final FlutterSecureStorage _storage;
  static const key = 'proxmie.provisioning.journal.v1';
  static const failure = ConnectionFailure(
    ConnectionProblem.storage,
    'The provisioning journal could not be verified in secure storage. Existing records were preserved. Guest creation is disabled until it can be read and saved.',
  );

  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) => work());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static String encode(List<ProvisionRecord> entries) => jsonEncode({
    'schemaVersion': 1,
    'records': entries
        .map(
          (e) => {
            'id': e.id,
            'connectionId': e.connectionId,
            'node': e.node,
            'kind': e.kind.name,
            'vmid': e.vmid,
            'name': e.name,
            'serverName': e.serverName,
            'phase': e.phase.name,
            'submittedAt': e.submittedAt.toUtc().toIso8601String(),
            'taskId': e.taskId,
            'fingerprint': e.fingerprint,
            'routes': e.routes,
            'checkedAt': e.checkedAt?.toUtc().toIso8601String(),
          },
        )
        .toList(),
  });

  static List<ProvisionRecord> decode(String raw) {
    try {
      final json = jsonDecode(raw) as Map;
      if (json['schemaVersion'] != 1 ||
          json['records'] is! List ||
          (json['records'] as List).length > 50) {
        throw failure;
      }
      final seen = <String>{};
      bool safe(String text) =>
          text.isNotEmpty &&
          text.length <= 256 &&
          !RegExp(r'[\x00-\x1f\x7f]').hasMatch(text);
      return List.unmodifiable(
        (json['records'] as List).map((row) {
          final node = row['node'] as String;
          if (!safe(node)) throw failure;
          final record = ProvisionRecord(
            id: row['id'] as String,
            connectionId: row['connectionId'] as String,
            node: node,
            kind: ProvisionKind.values.byName(row['kind'] as String),
            vmid: row['vmid'] as int,
            name: row['name'] as String,
            serverName: row['serverName'] as String,
            phase: OperationPhase.values.byName(row['phase'] as String),
            submittedAt: DateTime.parse(row['submittedAt'] as String),
            fingerprint: row['fingerprint'] as String,
            routes: List<String>.from(row['routes'] as List),
            taskId: row['taskId'] as String?,
            checkedAt: row['checkedAt'] == null
                ? null
                : DateTime.parse(row['checkedAt'] as String),
          );
          if (!RegExp(r'^server-[a-f0-9]{32}$').hasMatch(record.connectionId) ||
              !RegExp(r'^prov-[a-f0-9]{32}$').hasMatch(record.id) ||
              !seen.add(record.id) ||
              !safe(record.name) ||
              !safe(record.serverName) ||
              record.vmid < 100 ||
              record.vmid > 999999999 ||
              !RegExp(r'^[a-f0-9]{64}$').hasMatch(record.fingerprint) ||
              record.routes.isEmpty ||
              record.routes.length > 2 ||
              !record.routes.every(
                (r) => ServerAddress.parse(r).uri.scheme == 'https',
              ) ||
              (record.tracking && record.taskId == null)) {
            throw failure;
          }
          if (record.taskId != null) {
            ProvisioningParser.createTaskId(
              record.taskId,
              node: record.node,
              kind: record.kind,
              vmid: record.vmid,
            );
          }
          return record.phase == OperationPhase.submitting
              ? record.copyWith(phase: OperationPhase.uncertain)
              : record;
        }),
      );
    } catch (_) {
      throw failure;
    }
  }

  @override
  Future<List<ProvisionRecord>> load() => _serial(() async {
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? const [] : decode(raw);
    } catch (_) {
      throw failure;
    }
  });

  @override
  Future<void> save(List<ProvisionRecord> records) => _serial(() async {
    try {
      final raw = encode(records);
      decode(raw);
      await _storage.write(key: key, value: raw);
      if (await _storage.read(key: key) != raw) throw failure;
    } catch (_) {
      throw failure;
    }
  });
}
