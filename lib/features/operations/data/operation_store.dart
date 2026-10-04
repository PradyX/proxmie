import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import '../domain/guest_operation.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'operation_parser.dart';

abstract interface class OperationStore {
  Future<List<GuestOperation>> load();
  Future<void> save(List<GuestOperation> operations);
}

class SecureOperationStore implements OperationStore {
  SecureOperationStore({FlutterSecureStorage? storage})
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
  static const key = 'proxmie.operation.journal.v1';
  static const failure = ConnectionFailure(
    ConnectionProblem.storage,
    'The operation journal could not be verified in secure storage. Existing records were preserved. Power actions are disabled until it can be read and saved.',
  );
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) => work());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static String encode(List<GuestOperation> entries) => jsonEncode({
    'schemaVersion': 1,
    'operations': entries
        .map(
          (e) => {
            'id': e.id,
            'connectionId': e.target.connectionId,
            'node': e.target.node,
            'kind': e.target.kind.name,
            'guestId': e.target.id,
            'guestName': e.guestName,
            'serverName': e.serverName,
            'action': e.action.name,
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
  static List<GuestOperation> decode(String raw) {
    try {
      final json = jsonDecode(raw) as Map;
      if (json['schemaVersion'] != 1 ||
          json['operations'] is! List ||
          (json['operations'] as List).length > 50) {
        throw failure;
      }
      final seen = <String>{};
      return List.unmodifiable(
        (json['operations'] as List).map((row) {
          final target = GuestTarget(
            row['connectionId'] as String,
            row['node'] as String,
            GuestKind.values.byName(row['kind'] as String),
            row['guestId'] as int,
          );
          final entry = GuestOperation(
            id: row['id'] as String,
            target: target,
            guestName: row['guestName'] as String,
            serverName: row['serverName'] as String,
            action: GuestAction.values.byName(row['action'] as String),
            phase: OperationPhase.values.byName(row['phase'] as String),
            fingerprint: row['fingerprint'] as String,
            routes: List<String>.from(row['routes'] as List),
            submittedAt: DateTime.parse(row['submittedAt'] as String),
            taskId: row['taskId'] as String?,
            checkedAt: row['checkedAt'] == null
                ? null
                : DateTime.parse(row['checkedAt'] as String),
          );
          bool safe(String text) =>
              text.isNotEmpty &&
              text.length <= 256 &&
              !RegExp(r'[\x00-\x1f\x7f]').hasMatch(text);
          if (!target.valid ||
              !RegExp(r'^server-[a-f0-9]{32}$').hasMatch(target.connectionId) ||
              !RegExp(r'^op-[a-f0-9]{32}$').hasMatch(entry.id) ||
              !seen.add(entry.id) ||
              !safe(entry.guestName) ||
              !safe(entry.serverName) ||
              !RegExp(r'^[a-f0-9]{64}$').hasMatch(entry.fingerprint) ||
              entry.routes.isEmpty ||
              entry.routes.length > 2 ||
              !entry.routes.every(
                (r) => ServerAddress.parse(r).uri.scheme == 'https',
              ) ||
              (entry.tracking && entry.taskId == null)) {
            throw failure;
          }
          if (entry.taskId != null) {
            OperationParser.taskId(entry.taskId, target, entry.action);
          }
          return entry.phase == OperationPhase.submitting
              ? entry.copyWith(phase: OperationPhase.uncertain)
              : entry;
        }),
      );
    } catch (_) {
      throw failure;
    }
  }

  @override
  Future<List<GuestOperation>> load() => _serial(() async {
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? const [] : decode(raw);
    } catch (_) {
      throw failure;
    }
  });
  @override
  Future<void> save(List<GuestOperation> operations) => _serial(() async {
    try {
      final raw = encode(operations);
      decode(raw);
      await _storage.write(key: key, value: raw);
      if (await _storage.read(key: key) != raw) throw failure;
    } catch (_) {
      throw failure;
    }
  });
}
