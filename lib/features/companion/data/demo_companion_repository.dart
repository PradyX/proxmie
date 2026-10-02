import '../domain/companion_models.dart';

/// Synthetic resources. No HTTP client, credentials, or server-side operations.
class DemoCompanionRepository implements CompanionRepository {
  const DemoCompanionRepository();

  @override
  DemoInventory inventoryFor(String profileId) => const DemoInventory(
    sampleTime: '10:42 · sample snapshot',
    nodes: [
      NodeResource(
        id: 'pve-01',
        name: 'pve-01',
        cpu: .24,
        memoryUsedGiB: 21.6,
        memoryTotalGiB: 32,
        storageUsedGiB: 318,
        storageTotalGiB: 512,
        uptime: '12 days, 6 hours',
        version: 'Proxmox VE · demo version',
      ),
      NodeResource(
        id: 'pve-02',
        name: 'pve-02',
        cpu: .12,
        memoryUsedGiB: 9.2,
        memoryTotalGiB: 32,
        storageUsedGiB: 146,
        storageTotalGiB: 512,
        uptime: '8 days, 2 hours',
        version: 'Proxmox VE · demo version',
      ),
    ],
    guests: [
      GuestResource(
        id: 100,
        name: 'Home Assistant',
        kind: GuestKind.vm,
        nodeId: 'pve-01',
        running: true,
        cpu: .08,
        memoryUsedGiB: 2.1,
        memoryTotalGiB: 4,
        diskGiB: 32,
        address: '192.168.1.30',
        uptime: '4 days, 3 hours',
      ),
      GuestResource(
        id: 101,
        name: 'Ubuntu workspace',
        kind: GuestKind.vm,
        nodeId: 'pve-01',
        running: false,
        cpu: 0,
        memoryUsedGiB: 0,
        memoryTotalGiB: 8,
        diskGiB: 64,
        address: null,
        uptime: 'Not running',
      ),
      GuestResource(
        id: 200,
        name: 'Immich',
        kind: GuestKind.container,
        nodeId: 'pve-02',
        running: true,
        cpu: .18,
        memoryUsedGiB: 3.5,
        memoryTotalGiB: 4,
        diskGiB: 24,
        address: '192.168.1.40',
        uptime: '8 days, 2 hours',
      ),
      GuestResource(
        id: 201,
        name: 'AdGuard Home',
        kind: GuestKind.container,
        nodeId: 'pve-02',
        running: true,
        cpu: .02,
        memoryUsedGiB: .3,
        memoryTotalGiB: 1,
        diskGiB: 8,
        address: '192.168.1.41',
        uptime: '8 days, 2 hours',
      ),
    ],
  );
}
