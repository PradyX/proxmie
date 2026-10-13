import 'package:proxmie/i18n/strings.g.dart';
import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/guest_clone.dart';
import '../domain/cloud_init_preset.dart';

class GuestReuseData {
  const GuestReuseData({this.records = const [], this.presets = const []});
  final List<CloneRecord> records;
  final List<CloudInitPreset> presets;
}

abstract interface class GuestReuseStore {
  Future<GuestReuseData> load();
  Future<void> save(GuestReuseData data);
}

class SecureGuestReuseStore implements GuestReuseStore {
  SecureGuestReuseStore({FlutterSecureStorage? storage})
    : _storage = storage ?? PlatformSecureStorage.connectionRecords;
  final FlutterSecureStorage _storage;
  static const key = 'proxmie.guest.reuse.v1';
  static ConnectionFailure get failure =>
      ConnectionFailure(ConnectionProblem.storage, t.guestReuse.storeFailure);
  static String encode(GuestReuseData data) => jsonEncode({
    'schema': 1,
    'presets': data.presets.map((p) => p.toJson()).toList(),
    'records': data.records
        .map(
          (r) => {
            'id': r.id,
            'request': r.request.toJson(),
            'sourceName': r.sourceName,
            'description': r.description,
            'digest': r.digest,
            'fingerprint': r.fingerprint,
            'route': r.route,
            'time': r.submittedAt.toUtc().toIso8601String(),
            'phase': r.phase.name,
            'stage': r.stage.name,
            'task': r.taskId,
            'disks': r.sourceDisks,
            'sizes': r.sizes,
            'expected': r.expected,
            'cloudInit': r.cloudInit,
          },
        )
        .toList(),
  });
  static GuestReuseData decode(String raw) {
    try {
      if (raw.length > 2 * 1024 * 1024) throw failure;
      final data = jsonDecode(raw) as Map;
      final rows = data['records'] as List,
          presetRows = data['presets'] as List;
      if (data['schema'] != 1 || rows.length > 50 || presetRows.length > 30) {
        throw failure;
      }
      final seen = <String>{};
      bool safe(String text) =>
          text.isNotEmpty &&
          text.length <= 256 &&
          !RegExp(r'[\x00-\x1f\x7f]').hasMatch(text);
      final presets = presetRows
          .map((r) => CloudInitPreset.fromJson(r as Map))
          .toList();
      for (final p in presets) {
        if (!seen.add(p.id)) throw failure;
      }
      final records = rows.map((row) {
        final r = CloneRecord(
          id: row['id'] as String,
          request: CloneRequest.fromJson(row['request'] as Map),
          sourceName: row['sourceName'] as String,
          description: row['description'] as String,
          digest: row['digest'] as String,
          fingerprint: row['fingerprint'] as String,
          route: row['route'] as String,
          submittedAt: DateTime.parse(row['time'] as String),
          phase: OperationPhase.values.byName(row['phase'] as String),
          stage: CloneStage.values.byName(row['stage'] as String),
          taskId: row['task'] as String?,
          sourceDisks: Map.unmodifiable(
            Map<String, String>.from(row['disks'] as Map),
          ),
          sizes: Map.unmodifiable(Map<String, int>.from(row['sizes'] as Map)),
          expected: Map.unmodifiable(
            Map<String, Object?>.from(row['expected'] as Map),
          ),
          cloudInit: Map.unmodifiable(
            Map<String, String>.from(row['cloudInit'] as Map),
          ),
        );
        if (!RegExp(r'^reuse-[a-f0-9]{32}$').hasMatch(r.id) ||
            !seen.add(r.id) ||
            !RegExp(
              r'^server-[a-f0-9]{32}$',
            ).hasMatch(r.request.source.connectionId) ||
            !safe(r.sourceName) ||
            !safe(r.description) ||
            !r.description.endsWith(r.id) ||
            !RegExp(r'^[a-fA-F0-9]{40}$').hasMatch(r.digest) ||
            !RegExp(r'^[a-f0-9]{64}$').hasMatch(r.fingerprint) ||
            ServerAddress.parse(r.route).uri.scheme != 'https' ||
            r.sourceDisks.isEmpty ||
            r.sourceDisks.length > 32 ||
            r.sourceDisks.keys.any(
              (k) => !RegExp(
                r'^(rootfs|mp\d+|(?:scsi|sata|ide|virtio|efidisk|tpmstate)\d+)$',
              ).hasMatch(k),
            ) ||
            r.sourceDisks.values.any(
              (v) =>
                  v.length > 1024 ||
                  !v.contains(':') ||
                  RegExp(r'[\x00-\x20\x7f]').hasMatch(v),
            ) ||
            r.sizes.length != r.sourceDisks.length ||
            r.sourceDisks.keys.any(
              (k) =>
                  r.sizes[k] == null ||
                  r.sizes[k]! <= 0 ||
                  r.sizes[k]! > 9007199254740991,
            ) ||
            r.expected.keys.any(
              (k) =>
                  !{'cores', 'memory', 'sockets'}.contains(k) &&
                  !RegExp(r'^net\d+$').hasMatch(k),
            ) ||
            r.expected.values.any(
              (v) => v == null || v.toString().length > 1024,
            ) ||
            r.cloudInit.keys.any((k) => !CloudInitPreset.fields.contains(k)) ||
            (r.stage == CloneStage.cloning &&
                {
                  OperationPhase.accepted,
                  OperationPhase.running,
                }.contains(r.phase) &&
                r.taskId == null) ||
            (r.stage != CloneStage.cloning && r.taskId == null)) {
          throw failure;
        }
        if (r.cloudInit.isNotEmpty) {
          if (r.request.source.apiKind != 'qemu' ||
              r.cloudInit['citype'] != 'nocloud') {
            throw failure;
          }
          final network = r.cloudInit['ipconfig0']!.split(',');
          final cloud = CloudInitPreset(
            id: 'preset-${'a' * 32}',
            connectionId: r.request.source.connectionId,
            name: 'Reviewed clone configuration',
            user: r.cloudInit['ciuser']!,
            sshKeys: Uri.decodeComponent(r.cloudInit['sshkeys']!),
            ipv4: network.first.replaceFirst('ip=', ''),
            gateway: network.length == 1
                ? ''
                : network[1].replaceFirst('gw=', ''),
            nameserver: r.cloudInit['nameserver'] ?? '',
            searchDomain: r.cloudInit['searchdomain'] ?? '',
          );
          if (cloud.configuration.length != r.cloudInit.length ||
              cloud.configuration.entries.any(
                (e) => r.cloudInit[e.key] != e.value,
              )) {
            throw failure;
          }
        }
        if (r.taskId != null) r.validateTask(r.taskId);
        return r.phase == OperationPhase.submitting
            ? r.copy(phase: OperationPhase.uncertain)
            : r;
      }).toList();
      return GuestReuseData(
        records: List.unmodifiable(records),
        presets: List.unmodifiable(presets),
      );
    } catch (_) {
      throw failure;
    }
  }

  Future<void> _writes = Future.value();
  @override
  Future<GuestReuseData> load() async {
    await _writes;
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? const GuestReuseData() : decode(raw);
    } catch (_) {
      throw failure;
    }
  }

  @override
  Future<void> save(GuestReuseData data) {
    final result = _writes.then((_) async {
      try {
        final raw = encode(data);
        decode(raw);
        await _storage.write(key: key, value: raw);
        if (await _storage.read(key: key) != raw) throw failure;
      } catch (_) {
        throw failure;
      }
    });
    _writes = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }
}
