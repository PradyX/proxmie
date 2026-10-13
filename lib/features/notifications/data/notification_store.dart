import 'package:proxmie/features/health/domain/health_policy.dart';
import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/notification_history.dart';
import 'cross_process_lock.dart';

abstract interface class NotificationStore {
  Future<NotificationLedger> load();
  Future<void> save(NotificationLedger ledger);
}

enum NotificationStorageProblem { access, corrupt, newer }

class NotificationStorageFailure implements Exception {
  const NotificationStorageFailure([
    this.problem = NotificationStorageProblem.access,
  ]);
  final NotificationStorageProblem problem;
  static const message =
      'Notification history couldn’t be verified in secure storage. Existing records are preserved. Current attention still works; retry after checking device secure-storage access.';
  String get explanation => switch (problem) {
    NotificationStorageProblem.access => message,
    NotificationStorageProblem.corrupt =>
      'Saved notification history contains invalid data and has been preserved. Current attention still works. Retry after recovering the saved history; Proxmie will not reset it automatically.',
    NotificationStorageProblem.newer =>
      'This history was saved by a newer version of Proxmie. Use that version to read it. Existing records are preserved and current attention still works.',
  };
}

class SecureNotificationStore implements NotificationStore {
  SecureNotificationStore({FlutterSecureStorage? storage})
    : _storage = storage ?? PlatformSecureStorage.connectionRecords;
  final FlutterSecureStorage _storage;
  static const key = 'proxmie.notification.history.v1';
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) async {
      final lock = CrossProcessLock();
      await lock.acquire();
      try {
        return await work();
      } finally {
        await lock.release();
      }
    });
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static String encode(NotificationLedger ledger) => jsonEncode({
    'schemaVersion': 3,
    'events': [
      for (final e in ledger.events)
        {
          'id': e.id,
          'connectionId': e.connectionId,
          'source': e.source,
          'code': e.code.name,
          'observedAt': e.observedAt.toUtc().toIso8601String(),
          'occurredAt': e.occurredAt?.toUtc().toIso8601String(),
          'evidence': e.evidence.name,
          'decision': e.decision.name,
          'gap': e.gap,
          'read': e.read,
          'scope': {
            'node': e.scope.node,
            'kind': e.scope.kind?.name,
            'guestId': e.scope.guestId,
            'action': e.scope.action?.name,
            'storage': e.scope.storage,
            'durationSeconds': e.scope.durationSeconds,
          },
        },
    ],
    'checkpoints': [
      for (final c in ledger.checkpoints)
        {
          'connectionId': c.connectionId,
          'source': c.source,
          'code': c.code.name,
          'observedAt': c.observedAt.toUtc().toIso8601String(),
          'revision': c.revision.toUtc().toIso8601String(),
          'candidate': c.candidate?.name,
          'samples': c.samples,
          'lastEventAt': c.lastEventAt?.toUtc().toIso8601String(),
        },
    ],
    'preferences': {
      for (final entry in ledger.preferences.entries)
        entry.key: {
          'muted': entry.value.muted.map((c) => c.name).toList(),
          'minimum': entry.value.minimum.name,
          'backupResults': entry.value.backupResults,
          'snoozedUntil': entry.value.snoozedUntil?.toUtc().toIso8601String(),
          'maintenanceUntil': entry.value.maintenanceUntil
              ?.toUtc()
              .toIso8601String(),
          'quietHours': entry.value.quietHours,
          'quietStart': entry.value.quietStart,
          'quietEnd': entry.value.quietEnd,
          'criticalBypass': entry.value.criticalBypass,
          'retentionDays': entry.value.retentionDays,
          'health': {
            'storagePressure': entry.value.health.storagePressure,
            'resourcePressure': entry.value.health.resourcePressure,
            'storagePercent': entry.value.health.storagePercent,
            'cpuPercent': entry.value.health.cpuPercent,
            'memoryPercent': entry.value.health.memoryPercent,
            'samples': entry.value.health.samples,
            'cooldownMinutes': entry.value.health.cooldownMinutes,
            'stateGuests': entry.value.health.stateGuests.toList(),
            'protectedGuests': entry.value.health.protectedGuests.toList(),
            'backupAgeDays': entry.value.health.backupAgeDays,
          },
        },
    },
    'operationBaselines': ledger.operationBaselines.toList(),
  });
  static NotificationLedger decode(String raw) {
    try {
      if (raw.length > 256 * 1024) throw const FormatException();
      final decoded = jsonDecode(raw);
      if (decoded is Map &&
          decoded['schemaVersion'] is int &&
          (decoded['schemaVersion'] as int) > 3) {
        throw const NotificationStorageFailure(
          NotificationStorageProblem.newer,
        );
      }
      final root = _map(decoded, {
        'schemaVersion',
        'events',
        'checkpoints',
        'preferences',
        'operationBaselines',
      });
      final legacy = root['schemaVersion'] == 1;
      if (!legacy && root['schemaVersion'] != 2 && root['schemaVersion'] != 3) {
        throw const FormatException();
      }
      final events = _list(root['events'], NotificationLedger.maxEvents).map((
        value,
      ) {
        final m = _map(value, {
          'id',
          'connectionId',
          'source',
          'code',
          'observedAt',
          'occurredAt',
          'evidence',
          'decision',
          'gap',
          'read',
          'scope',
        });
        final id = m['id'] as String;
        if (!RegExp(r'^event-[a-f0-9]{64}$').hasMatch(id)) {
          throw const FormatException();
        }
        final code = EventCode.values.byName(m['code'] as String);
        final source = _source(m['source'], code);
        final s = _map(m['scope'], {
          'node',
          'kind',
          'guestId',
          'action',
          if (!legacy) ...{'storage', 'durationSeconds'},
        });
        final node = s['node'] as String?;
        if (node != null &&
            !RegExp(r'^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$').hasMatch(node)) {
          throw const FormatException();
        }
        final kind = s['kind'] == null
            ? null
            : GuestKind.values.byName(s['kind'] as String);
        final action = s['action'] == null
            ? null
            : GuestAction.values.byName(s['action'] as String);
        final guestId = s['guestId'] as int?;
        final storage = s['storage'] as String?;
        final duration = s['durationSeconds'] as int?;
        final operation = source.startsWith('operation:');
        final backup = source.startsWith('backup:');
        final guest = source.startsWith('guest:') || source.startsWith('age:');
        final mount = source.startsWith('storage:');
        final metric =
            source.startsWith('cpu:') || source.startsWith('memory:');
        if (guestId != null && (guestId <= 0 || guestId > 999999999) ||
            duration != null && (duration < 0 || duration > 31536000) ||
            storage != null &&
                !RegExp(
                  r'^[A-Za-z0-9][A-Za-z0-9_.-]{0,255}$',
                ).hasMatch(storage)) {
          throw const FormatException();
        }
        if (operation) {
          if (node == null ||
              kind == null ||
              action == null ||
              guestId == null ||
              storage != null ||
              duration != null) {
            throw const FormatException();
          }
        } else if (backup) {
          if (node == null ||
              kind != null ||
              action != null ||
              storage != null) {
            throw const FormatException();
          }
        } else if (guest) {
          if (kind == null ||
              guestId == null ||
              node == null ||
              action != null ||
              storage != null ||
              duration != null ||
              source != '${source.split(':').first}:${kind.name}-$guestId') {
            throw const FormatException();
          }
        } else if (mount) {
          if (node == null ||
              storage == null ||
              kind != null ||
              guestId != null ||
              action != null ||
              duration != null ||
              source != 'storage:$node:$storage:${source.split(':').last}') {
            throw const FormatException();
          }
        } else if (metric) {
          if (action != null ||
              storage != null ||
              duration != null ||
              node == null ||
              ((kind == null) != (guestId == null)) ||
              source !=
                  '${source.split(':').first}:${kind == null ? 'node:$node' : '${kind.name}-$guestId'}') {
            throw const FormatException();
          }
        } else if (kind != null ||
            action != null ||
            guestId != null ||
            storage != null ||
            duration != null ||
            (source.startsWith('node:') || source.startsWith('coverage:')
                ? source != '${source.split(':').first}:$node'
                : node != null)) {
          throw const FormatException();
        }
        final evidence = EventEvidence.values.byName(m['evidence'] as String);
        if ((evidence == EventEvidence.taskResult) !=
                (code == EventCode.succeeded || code == EventCode.failed) ||
            (evidence == EventEvidence.userReview) !=
                (code == EventCode.resolved) ||
            (evidence == EventEvidence.backupTask) != backup) {
          throw const FormatException();
        }
        return NoticeEvent(
          id: id,
          connectionId: _connection(m['connectionId']),
          source: source,
          code: code,
          observedAt: _date(m['observedAt']),
          occurredAt: m['occurredAt'] == null ? null : _date(m['occurredAt']),
          evidence: evidence,
          decision: AlertDecision.values.byName(m['decision'] as String),
          scope: EventScope(
            node: node,
            kind: kind,
            guestId: guestId,
            action: action,
            storage: storage,
            durationSeconds: duration,
          ),
          gap: m['gap'] as bool,
          read: m['read'] as bool,
        );
      }).toList();
      final checkpoints =
          _list(root['checkpoints'], NotificationLedger.maxCheckpoints).map((
            value,
          ) {
            final m = _map(value, {
              'connectionId',
              'source',
              'code',
              'observedAt',
              'revision',
              if (!legacy) ...{'candidate', 'samples', 'lastEventAt'},
            });
            final code = EventCode.values.byName(m['code'] as String);
            final candidate = m['candidate'] == null
                ? null
                : EventCode.values.byName(m['candidate'] as String);
            if (candidate != null) _source(m['source'], candidate);
            final samples = legacy ? 0 : m['samples'] as int;
            if (samples < 0 ||
                samples > 5 ||
                (candidate == null && samples != 0)) {
              throw const FormatException();
            }
            return SourceCheckpoint(
              connectionId: _connection(m['connectionId']),
              source: _source(m['source'], code),
              code: code,
              observedAt: _date(m['observedAt']),
              revision: _date(m['revision']),
              candidate: candidate,
              samples: samples,
              lastEventAt: m['lastEventAt'] == null
                  ? null
                  : _date(m['lastEventAt']),
            );
          }).toList();
      final p = root['preferences'];
      if (p is! Map || p.length > 8) throw const FormatException();
      final preferences = <String, AlertPreferences>{};
      for (final entry in p.entries) {
        final m = _map(entry.value, {
          'muted',
          'minimum',
          if (root['schemaVersion'] == 3) 'backupResults',
          'snoozedUntil',
          'maintenanceUntil',
          'quietHours',
          'quietStart',
          'quietEnd',
          'criticalBypass',
          'retentionDays',
          if (!legacy) 'health',
        });
        final start = m['quietStart'] as int,
            end = m['quietEnd'] as int,
            days = m['retentionDays'] as int;
        if (start < 0 ||
            start >= 1440 ||
            end < 0 ||
            end >= 1440 ||
            start == end ||
            !{7, 30, 90}.contains(days)) {
          throw const FormatException();
        }
        preferences[_connection(entry.key)] = AlertPreferences(
          muted: _list(
            m['muted'],
            4,
          ).map((e) => NoticeCategory.values.byName(e as String)).toSet(),
          minimum: NoticeSeverity.values.byName(m['minimum'] as String),
          backupResults: root['schemaVersion'] == 3
              ? m['backupResults'] as bool
              : false,
          snoozedUntil: m['snoozedUntil'] == null
              ? null
              : _date(m['snoozedUntil']),
          maintenanceUntil: m['maintenanceUntil'] == null
              ? null
              : _date(m['maintenanceUntil']),
          quietHours: m['quietHours'] as bool,
          quietStart: start,
          quietEnd: end,
          criticalBypass: m['criticalBypass'] as bool,
          retentionDays: days,
          health: legacy ? const HealthPolicy() : _health(m['health']),
        );
      }
      final baselines = _list(
        root['operationBaselines'],
        8,
      ).map(_connection).toSet();
      if (events.map((e) => e.id).toSet().length != events.length ||
          checkpoints.map((c) => c.key).toSet().length != checkpoints.length ||
          {
                ...events.map((e) => e.connectionId),
                ...checkpoints.map((c) => c.connectionId),
                ...preferences.keys,
                ...baselines,
              }.length >
              8) {
        throw const FormatException();
      }
      return NotificationLedger(
        events: List.unmodifiable(events),
        checkpoints: List.unmodifiable(checkpoints),
        preferences: Map.unmodifiable(preferences),
        operationBaselines: Set.unmodifiable(baselines),
      );
    } on NotificationStorageFailure {
      rethrow;
    } catch (_) {
      throw const NotificationStorageFailure(
        NotificationStorageProblem.corrupt,
      );
    }
  }

  static Map _map(Object? value, Set<String> keys) {
    if (value is! Map ||
        value.length != keys.length ||
        !value.keys.every(keys.contains)) {
      throw const FormatException();
    }
    return value;
  }

  static List _list(Object? value, int max) {
    if (value is! List || value.length > max) throw const FormatException();
    return value;
  }

  static String _connection(Object? v) {
    if (v is! String || !RegExp(r'^server-[a-f0-9]{32}$').hasMatch(v)) {
      throw const FormatException();
    }
    return v;
  }

  static DateTime _date(Object? v) {
    if (v is! String || !v.endsWith('Z')) throw const FormatException();
    final date = DateTime.parse(v);
    if (date.year < 2000 || date.year > 2200) throw const FormatException();
    return date;
  }

  static String _source(Object? v, EventCode code) {
    if (v is! String) throw const FormatException();
    final valid = switch (v) {
      'connection' => {
        EventCode.connected,
        EventCode.disconnected,
        EventCode.connectionFailed,
        EventCode.certificateReview,
      }.contains(code),
      'route' => {EventCode.localRoute, EventCode.primaryRoute}.contains(code),
      'audit' => {
        EventCode.auditLimited,
        EventCode.auditAvailable,
      }.contains(code),
      'fallback' => {
        EventCode.backupUnverified,
        EventCode.backupVerified,
      }.contains(code),
      'inventory' => {
        EventCode.inventoryFailed,
        EventCode.inventoryAvailable,
      }.contains(code),
      'freshness' => {
        EventCode.inventoryStale,
        EventCode.inventoryFresh,
      }.contains(code),
      'completeness' => {
        EventCode.inventoryPartial,
        EventCode.inventoryComplete,
      }.contains(code),
      'reachability' => {
        EventCode.reachabilityLost,
        EventCode.reachabilityRecovered,
      }.contains(code),
      _ =>
        _extendedSource(v, code) ||
            (RegExp(r'^node:[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$').hasMatch(v)
                ? {EventCode.nodeOffline, EventCode.nodeOnline}.contains(code)
                : RegExp(r'^operation:op-[a-f0-9]{32}$').hasMatch(v) &&
                      code.category == NoticeCategory.operations),
    };
    if (!valid) throw const FormatException();
    return v;
  }

  static bool _extendedSource(String source, EventCode code) {
    const node = r'[A-Za-z0-9][A-Za-z0-9_.-]{0,63}';
    const guest = r'(vm|container)-[1-9][0-9]{0,8}';
    if (RegExp(r'^backup:[a-f0-9]{64}$').hasMatch(source)) {
      return {
        EventCode.backupStarted,
        EventCode.backupSucceeded,
        EventCode.backupWarning,
        EventCode.backupFailed,
        EventCode.backupUnknown,
      }.contains(code);
    }
    if (RegExp('^coverage:$node\$').hasMatch(source)) {
      return {
        EventCode.backupCoverageUnknown,
        EventCode.backupCoverageAvailable,
      }.contains(code);
    }
    if (RegExp('^guest:$guest\$').hasMatch(source)) {
      return {
        EventCode.guestRunning,
        EventCode.guestStopped,
        EventCode.guestUnknown,
      }.contains(code);
    }
    if (RegExp('^age:$guest\$').hasMatch(source)) {
      return {
        EventCode.backupOverdue,
        EventCode.backupRecent,
        EventCode.backupAgeUnknown,
      }.contains(code);
    }
    if (RegExp(
      '^storage:$node:[A-Za-z0-9][A-Za-z0-9_.-]{0,255}:availability\$',
    ).hasMatch(source)) {
      return {
        EventCode.storageUnavailable,
        EventCode.storageAvailable,
        EventCode.storageUnknown,
      }.contains(code);
    }
    if (RegExp(
      '^storage:$node:[A-Za-z0-9][A-Za-z0-9_.-]{0,255}:pressure\$',
    ).hasMatch(source)) {
      return {
        EventCode.storagePressure,
        EventCode.storageNormal,
        EventCode.metricUnknown,
      }.contains(code);
    }
    for (final metric in ['cpu', 'memory']) {
      if (RegExp('^$metric:(node:$node|$guest)\$').hasMatch(source)) {
        return {
          if (metric == 'cpu') ...{
            EventCode.cpuPressure,
            EventCode.cpuNormal,
          } else ...{
            EventCode.memoryPressure,
            EventCode.memoryNormal,
          },
          EventCode.metricUnknown,
        }.contains(code);
      }
    }
    return false;
  }

  static HealthPolicy _health(Object? value) {
    final m = _map(value, {
      'storagePressure',
      'resourcePressure',
      'storagePercent',
      'cpuPercent',
      'memoryPercent',
      'samples',
      'cooldownMinutes',
      'stateGuests',
      'protectedGuests',
      'backupAgeDays',
    });
    for (final key in ['storagePercent', 'cpuPercent', 'memoryPercent']) {
      if (m[key] is! int || !{80, 90, 95}.contains(m[key])) {
        throw const FormatException();
      }
    }
    if (!{2, 3, 5}.contains(m['samples']) ||
        !{15, 30, 60}.contains(m['cooldownMinutes']) ||
        !{1, 3, 7}.contains(m['backupAgeDays'])) {
      throw const FormatException();
    }
    Set<String> guests(Object? v) => _list(v, 64).map((g) {
      if (g is! String ||
          !RegExp(r'^(vm|container)-[1-9][0-9]{0,8}$').hasMatch(g)) {
        throw const FormatException();
      }
      return g;
    }).toSet();
    return HealthPolicy(
      storagePressure: m['storagePressure'] as bool,
      resourcePressure: m['resourcePressure'] as bool,
      storagePercent: m['storagePercent'] as int,
      cpuPercent: m['cpuPercent'] as int,
      memoryPercent: m['memoryPercent'] as int,
      samples: m['samples'] as int,
      cooldownMinutes: m['cooldownMinutes'] as int,
      stateGuests: guests(m['stateGuests']),
      protectedGuests: guests(m['protectedGuests']),
      backupAgeDays: m['backupAgeDays'] as int,
    );
  }

  @override
  Future<NotificationLedger> load() => _serial(() async {
    try {
      final raw = await _storage.read(key: key);
      return raw == null ? const NotificationLedger() : decode(raw);
    } on NotificationStorageFailure {
      rethrow;
    } catch (_) {
      throw const NotificationStorageFailure();
    }
  });
  @override
  Future<void> save(NotificationLedger ledger) => _serial(() async {
    try {
      final raw = encode(ledger);
      decode(raw);
      final existing = await _storage.read(key: key);
      if (existing != null) decode(existing);
      await _storage.write(key: key, value: raw);
      if (await _storage.read(key: key) != raw) {
        throw const NotificationStorageFailure();
      }
    } on NotificationStorageFailure {
      rethrow;
    } catch (_) {
      throw const NotificationStorageFailure();
    }
  });
}
