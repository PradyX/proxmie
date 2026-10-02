import 'server_address.dart';

class ServerProfile {
  const ServerProfile({
    required this.id,
    required this.name,
    required this.primary,
    required this.kind,
    this.localBackup,
    this.isDemo = true,
  });
  final String id;
  final String name;
  final ServerAddress primary;
  final AddressKind kind;
  final ServerAddress? localBackup;
  final bool isDemo;
}

enum GuestKind { vm, container }

extension GuestKindLabel on GuestKind {
  String get label =>
      this == GuestKind.vm ? 'Virtual machine' : 'LXC container';
  String get shortLabel => this == GuestKind.vm ? 'VM' : 'LXC';
  String get pluralLabel => this == GuestKind.vm ? 'VMs' : 'LXCs';
}

class NodeResource {
  const NodeResource({
    required this.id,
    required this.name,
    required this.cpu,
    required this.memoryUsedGiB,
    required this.memoryTotalGiB,
    required this.storageUsedGiB,
    required this.storageTotalGiB,
    required this.uptime,
    required this.version,
  });
  final String id;
  final String name;
  final double cpu;
  final double memoryUsedGiB;
  final double memoryTotalGiB;
  final double storageUsedGiB;
  final double storageTotalGiB;
  final String uptime;
  final String version;
}

class GuestResource {
  const GuestResource({
    required this.id,
    required this.name,
    required this.kind,
    required this.nodeId,
    required this.running,
    required this.cpu,
    required this.memoryUsedGiB,
    required this.memoryTotalGiB,
    required this.diskGiB,
    required this.address,
    required this.uptime,
  });
  final int id;
  final String name;
  final GuestKind kind;
  final String nodeId;
  final bool running;
  final double cpu;
  final double memoryUsedGiB;
  final double memoryTotalGiB;
  final double diskGiB;
  final String? address;
  final String uptime;
  String get routeId => '${kind.name}-$id';
  double get memoryFraction =>
      memoryTotalGiB == 0 ? 0 : memoryUsedGiB / memoryTotalGiB;
  bool get hasMemoryHeadsUp => running && memoryFraction >= .85;
}

/// Deterministic preview states only: none causes a network request.
enum DemoScenario {
  connected('Connected', 'Your primary address is available.'),
  loading('Loading', 'Gathering your server’s latest information…'),
  empty(
    'Empty inventory',
    'Your server is connected. There are no resources to show yet.',
  ),
  failed(
    'Refresh failed',
    'I couldn’t refresh your server information. Try again when you’re ready.',
  ),
  primaryUnavailable(
    'Primary unreachable',
    'Your primary address is unreachable. A local backup can help when you’re on that network.',
  ),
  tryingLocal(
    'Trying local backup',
    'Your primary address is unreachable. Trying your local backup…',
  ),
  localConnected(
    'Local backup connected',
    'Your primary address is unreachable. Your local backup is keeping you connected.',
  ),
  offline(
    'Both addresses unavailable',
    'I can’t reach either address. Check your network and server, then try again.',
  ),
  stale(
    'Offline with last-known data',
    'These are last-known values. I can’t confirm how your server is doing right now.',
  ),
  authenticationFailed(
    'Sign-in expired',
    'Your server sign-in needs attention before I can continue.',
  ),
  permissionDenied(
    'Permission denied',
    'Your server account doesn’t have permission to read these resources.',
  ),
  trustFailed(
    'Address identity needs review',
    'I couldn’t verify this address belongs to your server. Review it before continuing.',
  );

  const DemoScenario(this.label, this.message);
  final String label;
  final String message;
  bool get showsInventory =>
      this == connected || this == localConnected || this == stale;
  bool get isCurrent =>
      this == connected || this == localConnected || this == empty;
}

class DemoInventory {
  const DemoInventory({
    required this.nodes,
    required this.guests,
    required this.sampleTime,
  });
  final List<NodeResource> nodes;
  final List<GuestResource> guests;
  final String sampleTime;
  double get memoryUsedGiB =>
      nodes.fold(0, (sum, node) => sum + node.memoryUsedGiB);
  double get memoryTotalGiB =>
      nodes.fold(0, (sum, node) => sum + node.memoryTotalGiB);
  double get averageCpu => nodes.isEmpty
      ? 0
      : nodes.fold<double>(0, (sum, node) => sum + node.cpu) / nodes.length;
  int get runningGuests => guests.where((guest) => guest.running).length;
  GuestResource? get memoryHeadsUp {
    final attention = guests.where((guest) => guest.hasMemoryHeadsUp).toList()
      ..sort((a, b) => b.memoryFraction.compareTo(a.memoryFraction));
    return attention.isEmpty ? null : attention.first;
  }
}

abstract interface class CompanionRepository {
  DemoInventory inventoryFor(String profileId);
}
