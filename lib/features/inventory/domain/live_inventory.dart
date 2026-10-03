import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

enum NodeStatus { online, offline, unknown }

enum GuestStatus { running, stopped, unknown }

/// API values retain their units. Missing/invalid values never become zero.
class ResourceMetrics {
  const ResourceMetrics({
    this.cpu,
    this.cpus,
    this.memory,
    this.maxMemory,
    this.disk,
    this.maxDisk,
    this.uptime,
    this.netIn,
    this.netOut,
    this.diskRead,
    this.diskWrite,
  });
  final double? cpu;
  final int? cpus, memory, maxMemory, disk, maxDisk, uptime;

  /// Cumulative byte counters since start; these are not rates.
  final int? netIn, netOut, diskRead, diskWrite;
  double? get memoryFraction =>
      memory != null && maxMemory != null ? memory! / maxMemory! : null;
}

class LiveNode {
  const LiveNode({
    required this.name,
    required this.status,
    required this.metrics,
  });
  final String name;
  final NodeStatus status;
  final ResourceMetrics metrics;
}

class LiveGuest {
  const LiveGuest({
    required this.connectionId,
    required this.id,
    required this.kind,
    required this.node,
    required this.name,
    required this.status,
    required this.template,
    required this.metrics,
    this.lock,
    this.pool,
    this.tags = const [],
  });
  final String connectionId;
  final int id;
  final GuestKind kind;
  final String node, name;
  final GuestStatus status;
  final bool template;
  final ResourceMetrics metrics;
  final String? lock;
  final String? pool;
  final List<String> tags;
  String get routeId => '${kind.name}-$id';
  String get key => '$connectionId/$routeId';
}

class LiveInventory {
  const LiveInventory({
    required this.connectionId,
    required this.sourceUrl,
    required this.checkedAt,
    required this.nodes,
    required this.guests,
    this.storages = const [],
    this.skippedRows = 0,
    this.invalidMetrics = 0,
  });
  final String connectionId, sourceUrl;
  final DateTime checkedAt;
  final List<LiveNode> nodes;
  final List<LiveGuest> guests;
  final List<StorageMount> storages;
  final int skippedRows, invalidMetrics;
  bool get partial => skippedRows > 0 || invalidMetrics > 0;
  int get running => guests
      .where((g) => !g.template && g.status == GuestStatus.running)
      .length;
  int get stopped => guests
      .where((g) => !g.template && g.status == GuestStatus.stopped)
      .length;
  int get unknown => guests
      .where((g) => !g.template && g.status == GuestStatus.unknown)
      .length;

  /// Only aggregate complete metrics from the visible online nodes.
  ResourceMetrics get onlineTotals {
    final online = nodes.where((n) => n.status == NodeStatus.online).toList();
    if (online.isEmpty) return const ResourceMetrics();
    final cpuKnown = online.every(
      (n) => n.metrics.cpu != null && n.metrics.cpus != null,
    );
    final memoryKnown = online.every(
      (n) => n.metrics.memory != null && n.metrics.maxMemory != null,
    );
    final cpus = cpuKnown
        ? online.fold<int>(0, (s, n) => s + n.metrics.cpus!)
        : null;
    return ResourceMetrics(
      cpus: cpus,
      cpu: cpuKnown
          ? online.fold(0.0, (s, n) => s + n.metrics.cpu! * n.metrics.cpus!) /
                cpus!
          : null,
      memory: memoryKnown
          ? online.fold<int>(0, (s, n) => s + n.metrics.memory!)
          : null,
      maxMemory: memoryKnown
          ? online.fold<int>(0, (s, n) => s + n.metrics.maxMemory!)
          : null,
    );
  }
}
