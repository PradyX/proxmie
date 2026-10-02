import '../domain/storage.dart';

/// Session-only examples, never merged into a real profile's inventory.
abstract class DemoStorage {
  static BackupSnapshot activity(StorageTarget target) => BackupSnapshot(
    target: target,
    sourceUrl: 'Demo only',
    checkedAt: DateTime.utc(2026, 10, 2, 8),
    files: const [],
    activities: [
      BackupActivity(
        taskId: 'UPID:synthetic:1',
        node: 'cedar',
        guestId: 100,
        outcome: BackupOutcome.reportedOk,
        startedAt: DateTime.utc(2026, 10, 2, 2),
        endedAt: DateTime.utc(2026, 10, 2, 2, 5),
      ),
      BackupActivity(
        taskId: 'UPID:synthetic:2',
        node: 'cedar',
        guestId: 101,
        outcome: BackupOutcome.reportedError,
        startedAt: DateTime.utc(2026, 10, 1, 2),
        endedAt: DateTime.utc(2026, 10, 1, 2, 1),
      ),
    ],
  );
  static List<StorageMount> mounts(String connectionId) => [
    StorageMount(
      target: StorageTarget(connectionId, 'cedar', 'local'),
      status: StorageStatus.available,
      backend: 'dir',
      shared: false,
      content: const {'iso', 'vztmpl', 'backup'},
      used: 32 * 1073741824,
      total: 100 * 1073741824,
    ),
    StorageMount(
      target: StorageTarget(connectionId, 'cedar', 'local-lvm'),
      status: StorageStatus.available,
      backend: 'lvmthin',
      shared: false,
      content: const {'images', 'rootdir'},
      used: 180 * 1073741824,
      total: 500 * 1073741824,
    ),
    StorageMount(
      target: StorageTarget(connectionId, 'cedar', 'archive'),
      status: StorageStatus.unknown,
      backend: 'pbs',
      shared: true,
      content: const {'backup'},
    ),
  ];
  static BackupSnapshot backups(StorageTarget target) => BackupSnapshot(
    target: target,
    sourceUrl: 'Demo only',
    checkedAt: DateTime.utc(2026, 10, 2, 8),
    files: [
      BackupFile(
        volumeId: '${target.storage}:backup/vzdump-qemu-100-demo.vma.zst',
        guestId: 100,
        createdAt: DateTime.utc(2026, 10, 2, 2),
        size: 4 * 1073741824,
        format: 'vma.zst',
        protected: true,
      ),
      BackupFile(
        volumeId: '${target.storage}:backup/vzdump-lxc-101-demo.tar.zst',
        guestId: 101,
        createdAt: DateTime.utc(2026, 10, 1, 2),
        size: 600 * 1048576,
        format: 'tar.zst',
        protected: false,
      ),
    ],
  );
}
