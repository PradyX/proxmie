import 'package:proxmie/features/health/domain/health_policy.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

enum NoticeCategory { connection, resources, operations, backups }

enum NoticeSeverity { information, warning, critical }

enum EventEvidence {
  appObservation,
  inventoryObservation,
  taskResult,
  userReview,
  backupTask,
}

enum AlertDecision {
  allowed,
  baseline,
  categoryMuted,
  belowSeverity,
  snoozed,
  quietHours,
  maintenance,
  cooldown,
}

enum EventCode {
  connected,
  disconnected,
  connectionFailed,
  certificateReview,
  localRoute,
  primaryRoute,
  auditLimited,
  auditAvailable,
  backupUnverified,
  backupVerified,
  inventoryFailed,
  inventoryAvailable,
  inventoryStale,
  inventoryFresh,
  inventoryPartial,
  inventoryComplete,
  nodeOffline,
  nodeOnline,
  submitting,
  accepted,
  running,
  succeeded,
  failed,
  rejected,
  uncertain,
  resolved,
  reachabilityLost,
  reachabilityRecovered,
  guestRunning,
  guestStopped,
  guestUnknown,
  storageUnavailable,
  storageAvailable,
  storageUnknown,
  storagePressure,
  storageNormal,
  cpuPressure,
  cpuNormal,
  memoryPressure,
  memoryNormal,
  metricUnknown,
  backupStarted,
  backupSucceeded,
  backupWarning,
  backupFailed,
  backupUnknown,
  backupCoverageUnknown,
  backupCoverageAvailable,
  backupOverdue,
  backupRecent,
  backupAgeUnknown,
}

extension EventDescription on EventCode {
  NoticeCategory get category => switch (this) {
    EventCode.backupStarted ||
    EventCode.backupSucceeded ||
    EventCode.backupWarning ||
    EventCode.backupFailed ||
    EventCode.backupUnknown ||
    EventCode.backupCoverageUnknown ||
    EventCode.backupCoverageAvailable ||
    EventCode.backupOverdue ||
    EventCode.backupRecent ||
    EventCode.backupAgeUnknown => NoticeCategory.backups,
    EventCode.guestRunning ||
    EventCode.guestStopped ||
    EventCode.guestUnknown ||
    EventCode.storageUnavailable ||
    EventCode.storageAvailable ||
    EventCode.storageUnknown ||
    EventCode.storagePressure ||
    EventCode.storageNormal ||
    EventCode.cpuPressure ||
    EventCode.cpuNormal ||
    EventCode.memoryPressure ||
    EventCode.memoryNormal ||
    EventCode.metricUnknown ||
    EventCode.inventoryFailed ||
    EventCode.inventoryAvailable ||
    EventCode.inventoryStale ||
    EventCode.inventoryFresh ||
    EventCode.inventoryPartial ||
    EventCode.inventoryComplete ||
    EventCode.nodeOffline ||
    EventCode.nodeOnline => NoticeCategory.resources,
    EventCode.submitting ||
    EventCode.accepted ||
    EventCode.running ||
    EventCode.succeeded ||
    EventCode.failed ||
    EventCode.rejected ||
    EventCode.uncertain ||
    EventCode.resolved => NoticeCategory.operations,
    _ => NoticeCategory.connection,
  };
  NoticeSeverity get severity => switch (this) {
    EventCode.certificateReview ||
    EventCode.uncertain => NoticeSeverity.critical,
    EventCode.reachabilityLost ||
    EventCode.storageUnavailable ||
    EventCode.storagePressure ||
    EventCode.cpuPressure ||
    EventCode.memoryPressure ||
    EventCode.backupWarning ||
    EventCode.backupFailed ||
    EventCode.backupUnknown ||
    EventCode.backupCoverageUnknown ||
    EventCode.backupOverdue ||
    EventCode.disconnected ||
    EventCode.connectionFailed ||
    EventCode.auditLimited ||
    EventCode.backupUnverified ||
    EventCode.inventoryFailed ||
    EventCode.inventoryStale ||
    EventCode.inventoryPartial ||
    EventCode.nodeOffline ||
    EventCode.failed ||
    EventCode.rejected => NoticeSeverity.warning,
    _ => NoticeSeverity.information,
  };
  String get title => switch (this) {
    EventCode.reachabilityLost => 'Server address is unreachable from this app',
    EventCode.reachabilityRecovered => 'Server reachability recovered',
    EventCode.guestRunning => 'VM/LXC observed running',
    EventCode.guestStopped => 'VM/LXC observed stopped',
    EventCode.guestUnknown => 'VM/LXC state is unknown',
    EventCode.storageUnavailable => 'Storage reported unavailable',
    EventCode.storageAvailable => 'Storage reported available',
    EventCode.storageUnknown => 'Storage state is unknown',
    EventCode.storagePressure => 'Storage is nearly full',
    EventCode.storageNormal => 'Storage pressure recovered',
    EventCode.cpuPressure => 'Sustained CPU pressure',
    EventCode.cpuNormal => 'CPU pressure recovered',
    EventCode.memoryPressure => 'Sustained memory pressure',
    EventCode.memoryNormal => 'Memory pressure recovered',
    EventCode.metricUnknown => 'Resource metric is unavailable',
    EventCode.backupStarted => 'Backup first observed running',
    EventCode.backupSucceeded => 'Backup task finished successfully',
    EventCode.backupWarning => 'Backup task finished with warnings',
    EventCode.backupFailed => 'Backup task failed',
    EventCode.backupUnknown => 'Backup task outcome is unknown',
    EventCode.backupCoverageUnknown => 'Backup history coverage is unknown',
    EventCode.backupCoverageAvailable => 'Backup task history is readable',
    EventCode.backupOverdue => 'Selected backup expectation is overdue',
    EventCode.backupRecent => 'Selected backup expectation has recent evidence',
    EventCode.backupAgeUnknown => 'Selected backup coverage is unknown',
    EventCode.connected => 'Connected to your server',
    EventCode.disconnected => 'Server connection disconnected',
    EventCode.connectionFailed => 'Server connection needs attention',
    EventCode.certificateReview => 'Server certificate needs review',
    EventCode.localRoute => 'Using the verified local backup',
    EventCode.primaryRoute => 'Using the primary address',
    EventCode.auditLimited => 'Inventory access is limited',
    EventCode.auditAvailable => 'Inventory audit access is available',
    EventCode.backupUnverified => 'Local backup needs verification',
    EventCode.backupVerified => 'Local backup is verified',
    EventCode.inventoryFailed => 'Resources couldn’t refresh',
    EventCode.inventoryAvailable => 'Resource reads are available again',
    EventCode.inventoryStale => 'Resource data became last-known',
    EventCode.inventoryFresh => 'Fresh resource data is available',
    EventCode.inventoryPartial => 'Some resource information is unavailable',
    EventCode.inventoryComplete => 'Resource information is readable again',
    EventCode.nodeOffline => 'Node reported offline',
    EventCode.nodeOnline => 'Node reported online',
    EventCode.submitting => 'Power request submitting',
    EventCode.accepted => 'Power request accepted',
    EventCode.running => 'Power task in progress',
    EventCode.succeeded => 'Power task completed successfully',
    EventCode.failed => 'Power task failed',
    EventCode.rejected => 'Power request rejected',
    EventCode.uncertain => 'Power outcome is unknown',
    EventCode.resolved => 'Power outcome reviewed by you',
  };
  String get message => switch (category) {
    NoticeCategory.backups => switch (this) {
      EventCode.backupStarted =>
        'This device first saw an active server task. Its start time may precede this observation.',
      EventCode.backupSucceeded =>
        'The matching exact task status returned stopped/OK. A successful task does not prove restorability or the outcome of every guest in a multi-VM job.',
      EventCode.backupOverdue =>
        'No successful task naming this guest ID was visible within your selected interval and fully read audited task window. This is task-history guidance, not proof that no backup file exists.',
      EventCode.backupRecent =>
        'A recent successful task naming this guest ID is visible. Task evidence does not verify a restorable backup.',
      EventCode.backupAgeUnknown || EventCode.backupCoverageUnknown =>
        'Permissions, task retention, unread pages or missing evidence limit coverage. Missing history does not mean no backup.',
      EventCode.backupUnknown =>
        'No authoritative terminal result is available. A missing task or a limited list cannot verify success.',
      _ =>
        'Observed from allowed server tasks. Logs and raw error text are not saved; inspect Proxmox for details.',
    },
    NoticeCategory.connection =>
      'Open Servers to inspect the connection, trust and permissions. This records what Proxmie observed, not an exact server outage time.',
    NoticeCategory.resources =>
      'Open the resource screen to inspect the latest read. Missing or stale data does not prove a server outage.',
    NoticeCategory.operations => switch (this) {
      EventCode.succeeded =>
        'The matching server task finished stopped with an OK result.',
      EventCode.resolved =>
        'You explicitly reviewed the uncertain outcome. Successful completion was not verified.',
      EventCode.uncertain =>
        'Review Activity before another action. Proxmie will not resubmit this request.',
      _ =>
        'Follow this request in Activity. Acceptance and progress do not verify successful completion.',
    },
  };
}

class EventScope {
  const EventScope({
    this.node,
    this.kind,
    this.guestId,
    this.action,
    this.storage,
    this.durationSeconds,
  });
  final String? node, storage;
  final GuestKind? kind;
  final int? guestId, durationSeconds;
  final GuestAction? action;
  String? get detail {
    final parts = <String>[
      if (action != null) action!.label,
      if (guestId != null) '${kind?.shortLabel ?? 'Guest ID'} $guestId',
      if (storage != null) storage!,
      if (node != null) node!,
      if (durationSeconds != null)
        'Duration ${_durationLabel(durationSeconds!)}',
    ];
    return parts.isEmpty ? null : parts.join(' · ');
  }

  static String _durationLabel(int seconds) => [
    if (seconds >= 3600) '${seconds ~/ 3600} hr',
    if ((seconds % 3600) ~/ 60 > 0) '${(seconds % 3600) ~/ 60} min',
    if (seconds % 60 > 0 || seconds == 0) '${seconds % 60} sec',
  ].join(' ');
  String? get guestRoute =>
      guestId == null || kind == null ? null : '/guests/${kind!.name}-$guestId';
  String? get guestLabel => kind?.shortLabel;
  String route(EventCode code) => code.category == NoticeCategory.operations
      ? '/guests/activity'
      : storage != null
      ? '/home/storage/$node/$storage'
      : guestRoute != null
      ? guestRoute!
      : code.category == NoticeCategory.backups
      ? '/home/storage'
      : node != null
      ? '/nodes/$node'
      : code.category == NoticeCategory.resources
      ? '/home'
      : '/connections';
}

/// A closed vocabulary and validated resource scope: no raw payloads/messages.
class NoticeEvent {
  const NoticeEvent({
    required this.id,
    required this.connectionId,
    required this.source,
    required this.code,
    required this.observedAt,
    required this.evidence,
    required this.decision,
    this.occurredAt,
    this.scope = const EventScope(),
    this.gap = false,
    this.read = false,
  });
  final String id, connectionId, source;
  final EventCode code;
  final DateTime observedAt;
  final DateTime? occurredAt;
  final EventEvidence evidence;
  final AlertDecision decision;
  final EventScope scope;
  final bool gap, read;
  NoticeEvent markRead() => NoticeEvent(
    id: id,
    connectionId: connectionId,
    source: source,
    code: code,
    observedAt: observedAt,
    occurredAt: occurredAt,
    evidence: evidence,
    decision: decision,
    scope: scope,
    gap: gap,
    read: true,
  );
}

class SourceCheckpoint {
  const SourceCheckpoint({
    required this.connectionId,
    required this.source,
    required this.code,
    required this.observedAt,
    required this.revision,
    this.candidate,
    this.samples = 0,
    this.lastEventAt,
  });
  final String connectionId, source;
  final EventCode code;
  final DateTime observedAt, revision;
  final EventCode? candidate;
  final int samples;
  final DateTime? lastEventAt;
  String get key => '$connectionId/$source';
}

class AlertPreferences {
  const AlertPreferences({
    this.muted = const {},
    this.minimum = NoticeSeverity.warning,
    this.backupResults = false,
    this.snoozedUntil,
    this.maintenanceUntil,
    this.quietHours = false,
    this.quietStart = 22 * 60,
    this.quietEnd = 7 * 60,
    this.criticalBypass = false,
    this.retentionDays = 30,
    this.health = const HealthPolicy(),
  });
  final HealthPolicy health;
  final Set<NoticeCategory> muted;
  final NoticeSeverity minimum;
  final DateTime? snoozedUntil, maintenanceUntil;
  final bool quietHours, criticalBypass, backupResults;
  final int quietStart, quietEnd, retentionDays;
  AlertDecision decide(EventCode code, DateTime now) {
    if (muted.contains(code.category)) return AlertDecision.categoryMuted;
    if (code.severity.index < minimum.index &&
        !(backupResults && code == EventCode.backupSucceeded)) {
      return AlertDecision.belowSeverity;
    }
    if (code.severity == NoticeSeverity.critical && criticalBypass) {
      return AlertDecision.allowed;
    }
    if (maintenanceUntil?.isAfter(now) == true) {
      return AlertDecision.maintenance;
    }
    if (snoozedUntil?.isAfter(now) == true) return AlertDecision.snoozed;
    final local = now.toLocal();
    final minute = local.hour * 60 + local.minute;
    final inQuiet = quietStart < quietEnd
        ? minute >= quietStart && minute < quietEnd
        : minute >= quietStart || minute < quietEnd;
    if (quietHours && inQuiet) return AlertDecision.quietHours;
    return AlertDecision.allowed;
  }

  AlertPreferences copyWith({
    Set<NoticeCategory>? muted,
    NoticeSeverity? minimum,
    bool? backupResults,
    DateTime? snoozedUntil,
    DateTime? maintenanceUntil,
    bool clearSnooze = false,
    bool clearMaintenance = false,
    bool? quietHours,
    int? quietStart,
    int? quietEnd,
    bool? criticalBypass,
    int? retentionDays,
    HealthPolicy? health,
  }) => AlertPreferences(
    health: health ?? this.health,
    muted: muted ?? this.muted,
    minimum: minimum ?? this.minimum,
    backupResults: backupResults ?? this.backupResults,
    snoozedUntil: clearSnooze ? null : snoozedUntil ?? this.snoozedUntil,
    maintenanceUntil: clearMaintenance
        ? null
        : maintenanceUntil ?? this.maintenanceUntil,
    quietHours: quietHours ?? this.quietHours,
    quietStart: quietStart ?? this.quietStart,
    quietEnd: quietEnd ?? this.quietEnd,
    criticalBypass: criticalBypass ?? this.criticalBypass,
    retentionDays: retentionDays ?? this.retentionDays,
  );
}

class NotificationLedger {
  const NotificationLedger({
    this.events = const [],
    this.checkpoints = const [],
    this.preferences = const {},
    this.operationBaselines = const {},
  });
  static const maxEvents = 200, maxCheckpoints = 256;
  final List<NoticeEvent> events;
  final List<SourceCheckpoint> checkpoints;
  final Map<String, AlertPreferences> preferences;
  final Set<String> operationBaselines;
  NotificationLedger copyWith({
    List<NoticeEvent>? events,
    List<SourceCheckpoint>? checkpoints,
    Map<String, AlertPreferences>? preferences,
    Set<String>? operationBaselines,
  }) => NotificationLedger(
    events: List.unmodifiable(events ?? this.events),
    checkpoints: List.unmodifiable(checkpoints ?? this.checkpoints),
    preferences: Map.unmodifiable(preferences ?? this.preferences),
    operationBaselines: Set.unmodifiable(
      operationBaselines ?? this.operationBaselines,
    ),
  );
  NotificationLedger retained(DateTime now) {
    final kept =
        events
            .where(
              (e) => !e.observedAt.isBefore(
                now.subtract(
                  Duration(
                    days:
                        (preferences[e.connectionId] ??
                                const AlertPreferences())
                            .retentionDays,
                  ),
                ),
              ),
            )
            .toList()
          ..sort((a, b) => b.observedAt.compareTo(a.observedAt));
    return copyWith(events: kept.take(maxEvents).toList());
  }
}
