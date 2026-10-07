import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import '../domain/restore.dart';
import 'restore_parser.dart';

abstract interface class RestoreStore {
  Future<List<RestoreRecord>> load();
  Future<void> save(List<RestoreRecord> records);
}

/// A restore is the one action here that can replace a running guest, so its
/// record is written before the request leaves the device. A lost response is
/// then a record to reconcile, never a reason to send the same restore twice.
class SecureRestoreStore implements RestoreStore {
  SecureRestoreStore({FlutterSecureStorage? storage})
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
  static const key = 'proxmie.restore.journal.v1';
  static const failure = ConnectionFailure(
    ConnectionProblem.storage,
    'The restore journal could not be verified in secure storage. Existing records were preserved. Restores are disabled until it can be read and saved.',
  );
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) => work());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static String encode(List<RestoreRecord> entries) => jsonEncode({
    'schemaVersion': 1,
    'restores': entries
        .map(
          (e) => {
            'id': e.id,
            'connectionId': e.connectionId,
            'serverName': e.serverName,
            'node': e.node,
            'kind': e.kind.name,
            'volume': e.volume,
            'vmid': e.vmid,
            'storage': e.storage,
            'overwrite': e.overwrite,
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

  static List<RestoreRecord> decode(String raw) {
    try {
      final json = jsonDecode(raw) as Map;
      if (json['schemaVersion'] != 1 ||
          json['restores'] is! List ||
          (json['restores'] as List).length > 50) {
        throw failure;
      }
      final seen = <String>{};
      bool safe(String text, {int maximum = 256}) =>
          text.isNotEmpty &&
          text.length <= maximum &&
          !RegExp(r'[\x00-\x1f\x7f]').hasMatch(text);
      return List.unmodifiable(
        (json['restores'] as List).map((row) {
          final record = RestoreRecord(
            id: row['id'] as String,
            connectionId: row['connectionId'] as String,
            serverName: row['serverName'] as String,
            node: row['node'] as String,
            kind: RestoreKind.values.byName(row['kind'] as String),
            volume: row['volume'] as String,
            vmid: row['vmid'] as int,
            storage: row['storage'] as String,
            overwrite: row['overwrite'] == true,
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
              !RegExp(r'^restore-[a-f0-9]{32}$').hasMatch(record.id) ||
              !seen.add(record.id) ||
              !StorageTarget.validSegment(record.node) ||
              !StorageTarget.validSegment(record.storage) ||
              !safe(record.volume, maximum: 512) ||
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
            RestoreParser.taskId(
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
  Future<List<RestoreRecord>> load() => _serial(() async {
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? const [] : decode(raw);
    } catch (_) {
      throw failure;
    }
  });

  @override
  Future<void> save(List<RestoreRecord> records) => _serial(() async {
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
