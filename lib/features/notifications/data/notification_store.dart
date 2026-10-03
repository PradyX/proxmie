import 'dart:convert';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/notification_history.dart';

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
      'Notification history couldn’t be verified in secure storage. Existing records are preserved. Current attention still works; retry after checking Keychain access.';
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
  static const key = 'proxmie.notification.history.v1';
  Future<void> _tail = Future.value();
  Future<T> _serial<T>(Future<T> Function() work) {
    final result = _tail.then((_) => work());
    _tail = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  static String encode(NotificationLedger ledger) => jsonEncode({
    'schemaVersion': 1,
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
        },
    ],
    'preferences': {
      for (final entry in ledger.preferences.entries)
        entry.key: {
          'muted': entry.value.muted.map((c) => c.name).toList(),
          'minimum': entry.value.minimum.name,
          'snoozedUntil': entry.value.snoozedUntil?.toUtc().toIso8601String(),
          'maintenanceUntil': entry.value.maintenanceUntil
              ?.toUtc()
              .toIso8601String(),
          'quietHours': entry.value.quietHours,
          'quietStart': entry.value.quietStart,
          'quietEnd': entry.value.quietEnd,
          'criticalBypass': entry.value.criticalBypass,
          'retentionDays': entry.value.retentionDays,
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
          (decoded['schemaVersion'] as int) > 1) {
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
      if (root['schemaVersion'] != 1) throw const FormatException();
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
        final s = _map(m['scope'], {'node', 'kind', 'guestId', 'action'});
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
        final operation = source.startsWith('operation:');
        if (operation
            ? node == null ||
                  kind == null ||
                  action == null ||
                  guestId == null ||
                  guestId <= 0 ||
                  guestId > 999999999
            : kind != null ||
                  action != null ||
                  guestId != null ||
                  (source.startsWith('node:')
                      ? source != 'node:$node'
                      : node != null)) {
          throw const FormatException();
        }
        final evidence = EventEvidence.values.byName(m['evidence'] as String);
        if ((evidence == EventEvidence.taskResult) !=
                (code == EventCode.succeeded || code == EventCode.failed) ||
            (evidence == EventEvidence.userReview) !=
                (code == EventCode.resolved)) {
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
            });
            final code = EventCode.values.byName(m['code'] as String);
            return SourceCheckpoint(
              connectionId: _connection(m['connectionId']),
              source: _source(m['source'], code),
              code: code,
              observedAt: _date(m['observedAt']),
              revision: _date(m['revision']),
            );
          }).toList();
      final p = root['preferences'];
      if (p is! Map || p.length > 8) throw const FormatException();
      final preferences = <String, AlertPreferences>{};
      for (final entry in p.entries) {
        final m = _map(entry.value, {
          'muted',
          'minimum',
          'snoozedUntil',
          'maintenanceUntil',
          'quietHours',
          'quietStart',
          'quietEnd',
          'criticalBypass',
          'retentionDays',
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
            3,
          ).map((e) => NoticeCategory.values.byName(e as String)).toSet(),
          minimum: NoticeSeverity.values.byName(m['minimum'] as String),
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
      _ =>
        RegExp(r'^node:[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$').hasMatch(v)
            ? {EventCode.nodeOffline, EventCode.nodeOnline}.contains(code)
            : RegExp(r'^operation:op-[a-f0-9]{32}$').hasMatch(v) &&
                  code.category == NoticeCategory.operations,
    };
    if (!valid) throw const FormatException();
    return v;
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
