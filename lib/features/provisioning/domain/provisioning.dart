import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

enum ProvisionKind { lxc, vm }

extension ProvisionKindDescription on ProvisionKind {
  GuestKind get guestKind =>
      this == ProvisionKind.vm ? GuestKind.vm : GuestKind.container;
  String get label =>
      this == ProvisionKind.vm ? 'Virtual machine' : 'LXC container';
  String get tenseLabel => this == ProvisionKind.vm ? 'VM' : 'LXC';

  /// Contradictory flags for the reviewed non-start defaults, kept in one place.
  static String get defaultTitle => 'Create a new guest';
}

/// Documented contract this first wizard is written against. Proxmox moves;
/// the deployed server is rechecked at the transport boundary.
abstract final class ProvisioningContract {
  /// `cluster/nextid`, `nodes/{node}/network`, storage content, and the
  /// create endpoints below are stable from PVE 7 onward. The designated
  /// server is VE 9.2.3.
  static const minimumMajor = 7;

  /// First-wizard field sets. Anything outside these bounds is excluded on
  /// purpose and is documented in Road Map 4.
  static const lxcFields = {
    'vmid',
    'hostname',
    'ostemplate',
    'storage',
    'rootfs',
    'cores',
    'memory',
    'swap',
    'net0',
    'nameserver',
    'password',
    'ssh-public-keys',
    'unprivileged',
    'start',
    'onboot',
  };
  static const vmFields = {
    'vmid',
    'name',
    'scsi0',
    'ide2',
    'cores',
    'memory',
    'net0',
    'ostype',
    'scsihw',
    'bios',
    'machine',
    'vga',
    'boot',
    'start',
    'onboot',
  };
  static bool supports(String release) {
    final match = RegExp(r'^(\d+)').firstMatch(release.trim());
    final major = match == null ? null : int.tryParse(match.group(1)!);
    return major != null && major >= minimumMajor;
  }
}

/// One template or ISO volume visible to this sign-in on one mount.
class MediaVolume {
  const MediaVolume({
    required this.volid,
    required this.node,
    required this.storage,
    required this.content,
    this.size,
    this.format,
  });
  final String volid, node, storage, content;
  final int? size;
  final String? format;
  String get label => volid.contains('/') ? volid.split('/').last : volid;
}

/// A bridge or SDN vnet that can carry a guest NIC. Only active links are
/// offered; a missing list never invents `vmbr0`.
class NodeLink {
  const NodeLink({
    required this.iface,
    required this.type,
    required this.active,
  });
  final String iface, type;
  final bool active;
}

/// Bounded per-node discovery for the creation wizards.
class NodeDiscovery {
  const NodeDiscovery({
    required this.node,
    required this.templates,
    required this.isos,
    required this.links,
    required this.checkedAt,
    this.failedReads = 0,
  });
  final String node;
  final List<MediaVolume> templates, isos;
  final List<NodeLink> links;
  final DateTime checkedAt;
  final int failedReads;
  bool get partial => failedReads > 0;
  List<String> get bridges =>
      List.unmodifiable(links.where((l) => l.active).map((l) => l.iface));
}

/// A reviewed, still-unsubmitted creation. [payload] contains the root
/// password for an LXC and lives in memory only; it is never persisted.
class PreparedProvision {
  const PreparedProvision({
    required this.kind,
    required this.node,
    required this.vmid,
    required this.name,
    required this.payload,
    required this.review,
    required this.verification,
    required this.createdAt,
    required this.serverName,
    required this.mediaStorage,
    required this.mediaVolid,
  });
  final ProvisionKind kind;
  final String node;
  final int vmid;
  final String name;
  final Map<String, Object?> payload;

  /// Non-secret, ordered lines describing exactly what will be sent.
  final List<String> review;

  /// The selected template/ISO source, re-verified as still visible on the
  /// selected mount immediately before the single POST.
  final String mediaStorage, mediaVolid;
  final ConnectionVerification verification;
  final DateTime createdAt;
  final String serverName;
  String get key => verification.activeUrl;
}

/// A durable local record of a submitted creation attempt. It never carries a
/// password or the raw payload: a lost response cannot be replayed from it.
class ProvisionRecord {
  const ProvisionRecord({
    required this.id,
    required this.connectionId,
    required this.node,
    required this.kind,
    required this.vmid,
    required this.name,
    required this.serverName,
    required this.phase,
    required this.submittedAt,
    required this.fingerprint,
    required this.routes,
    this.taskId,
    this.checkedAt,
    this.message,
  });
  final String id, connectionId, node, name, serverName;
  final ProvisionKind kind;
  final int vmid;
  final OperationPhase phase;
  final DateTime submittedAt;
  final DateTime? checkedAt;
  final String fingerprint;
  final List<String> routes;

  /// Opaque UPID. Kept out of logs and never rendered raw.
  final String? taskId, message;
  String get key => '$connectionId/${kind.name}/$vmid';
  bool get tracking =>
      phase == OperationPhase.accepted || phase == OperationPhase.running;
  bool get blocks => {
    OperationPhase.submitting,
    OperationPhase.accepted,
    OperationPhase.running,
    OperationPhase.uncertain,
  }.contains(phase);
  ProvisionRecord copyWith({
    OperationPhase? phase,
    String? taskId,
    DateTime? checkedAt,
    String? message,
  }) => ProvisionRecord(
    id: id,
    connectionId: connectionId,
    node: node,
    kind: kind,
    vmid: vmid,
    name: name,
    serverName: serverName,
    phase: phase ?? this.phase,
    submittedAt: submittedAt,
    fingerprint: fingerprint,
    routes: routes,
    taskId: taskId ?? this.taskId,
    checkedAt: checkedAt ?? this.checkedAt,
    message: message,
  );
}

/// A discovered cluster-wide suggestion. Never treated as a reservation.
class NextIdSuggestion {
  const NextIdSuggestion({
    required this.suggested,
    required this.confirmedFree,
    required this.sourceUrl,
    required this.checkedAt,
  });
  final int suggested;
  final bool confirmedFree;
  final String sourceUrl;
  final DateTime checkedAt;
}

/// Parses one storage's role for the wizard. A mount can serve both a
/// template/ISO source and a guest root disk, but they are chosen separately.
class MediaRole {
  const MediaRole._();
  static bool isTemplateSource(StorageMount mount) =>
      mount.content.contains('vztmpl');
  static bool isIsoSource(StorageMount mount) => mount.content.contains('iso');
  static bool isRootDisk(StorageMount mount) =>
      mount.content.contains('rootdir') &&
      mount.status == StorageStatus.available;
  static bool isVmDisk(StorageMount mount) =>
      mount.content.contains('images') &&
      mount.status == StorageStatus.available;
}
