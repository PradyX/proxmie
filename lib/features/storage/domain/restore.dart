import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'storage.dart';

/// A Proxmox restore rebuilds a guest from one archive. Which endpoint serves
/// it is decided by the archive itself: a `vma` archive is a VM, a `tar`
/// archive is a container. Nothing else is offered, and an archive this app
/// cannot classify is never guessed at.
enum RestoreKind { vm, container }

extension RestoreKindDescription on RestoreKind {
  GuestKind get guestKind =>
      this == RestoreKind.vm ? GuestKind.vm : GuestKind.container;
  String get label => this == RestoreKind.vm ? 'VM' : 'LXC';
  String get what => this == RestoreKind.vm
      ? 'This archive holds a virtual machine, so the server creates a VM.'
      : 'This archive holds a container, so the server creates an LXC.';
  String get taskType => this == RestoreKind.vm ? 'qmrestore' : 'vzrestore';
}

/// The storage that holds an archive, read from its own volume ID:
/// `local:backup/x.vma.zst` lives on `local`. An empty answer means the ID
/// names no storage this app can use.
String archiveStorage(String volume) {
  final separator = volume.indexOf(':');
  if (separator <= 0) return '';
  final storage = volume.substring(0, separator);
  return StorageTarget.validSegment(storage) ? storage : '';
}

/// The archive's own format names its guest kind, or names nothing this app
/// can act on. Proxmox writes `vma*` for VMs and `tar*`/`tgz` for containers.
RestoreKind? restoreKindFor(BackupFile file) {
  final format = file.format?.toLowerCase();
  if (format == null || format.isEmpty) return null;
  if (format.startsWith('vma')) return RestoreKind.vm;
  if (format.startsWith('tar') || format == 'tgz') return RestoreKind.container;
  return null;
}

/// A reviewed restore that has not been submitted. It carries only what the
/// request needs and is held in memory until the user confirms it.
class PreparedRestore {
  const PreparedRestore({
    required this.connectionId,
    required this.serverName,
    required this.node,
    required this.kind,
    required this.volume,
    required this.archiveName,
    required this.vmid,
    required this.storage,
    required this.overwrite,
    required this.start,
    required this.archiveGuestId,
    required this.review,
    required this.verification,
    required this.createdAt,
  });
  final String connectionId, serverName, node;
  final RestoreKind kind;

  /// The archive's volume ID, as the server reported it.
  final String volume, archiveName;

  /// Where the restored guest is created: the ID to use, the storage that
  /// holds its disks, and whether an existing guest with that ID is replaced.
  final int vmid;
  final String storage;
  final bool overwrite, start;

  /// The ID the archive itself was taken from. It is context, not a promise:
  /// an ID can be reused after a deletion.
  final int? archiveGuestId;

  /// Non-secret, ordered lines describing exactly what will be sent.
  final List<String> review;
  final ConnectionVerification verification;
  final DateTime createdAt;
  String get key => '$connectionId/${kind.name}/$vmid';

  /// The one POST body. A VM restore passes the archive; a container restore
  /// passes it as `ostemplate` with `restore` set, which is how Proxmox
  /// documents a container restore on the create endpoint.
  Map<String, Object?> get body => {
    'vmid': vmid,
    if (kind == RestoreKind.vm)
      'archive': volume
    else ...{
      'ostemplate': volume,
      'restore': 1,
    },
    'storage': storage,
    if (overwrite) 'force': 1,
    if (start) 'start': 1,
  };
}

/// A durable local record of one submitted restore. It never carries the raw
/// request: a lost response can be reconciled with the server, never replayed.
class RestoreRecord {
  const RestoreRecord({
    required this.id,
    required this.connectionId,
    required this.serverName,
    required this.node,
    required this.kind,
    required this.volume,
    required this.vmid,
    required this.storage,
    required this.overwrite,
    required this.phase,
    required this.submittedAt,
    required this.fingerprint,
    required this.routes,
    this.taskId,
    this.checkedAt,
    this.message,
  });
  final String id, connectionId, serverName, node, volume, storage;
  final RestoreKind kind;
  final int vmid;
  final bool overwrite;
  final OperationPhase phase;
  final DateTime submittedAt;
  final DateTime? checkedAt;
  final String fingerprint;
  final List<String> routes;

  /// Opaque UPID. Kept out of logs and never rendered raw.
  final String? taskId, message;
  bool get tracking =>
      phase == OperationPhase.accepted || phase == OperationPhase.running;
  bool get blocks => {
    OperationPhase.submitting,
    OperationPhase.accepted,
    OperationPhase.running,
    OperationPhase.uncertain,
  }.contains(phase);
  RestoreRecord copyWith({
    OperationPhase? phase,
    String? taskId,
    DateTime? checkedAt,
    String? message,
  }) => RestoreRecord(
    id: id,
    connectionId: connectionId,
    serverName: serverName,
    node: node,
    kind: kind,
    volume: volume,
    vmid: vmid,
    storage: storage,
    overwrite: overwrite,
    phase: phase ?? this.phase,
    submittedAt: submittedAt,
    fingerprint: fingerprint,
    routes: routes,
    taskId: taskId ?? this.taskId,
    checkedAt: checkedAt ?? this.checkedAt,
    message: message,
  );
}
