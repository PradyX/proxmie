import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/domain/lab_brief.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/storage/domain/observed_backup.dart';

void main() {
  final now = DateTime.utc(2026, 10, 5, 10, 0);

  group('lab brief backup line', () {
    test('reports the newest backup in the window with duration', () {
      final brief = buildLabBrief(
        backupCheckedAt: now,
        backupFresh: true,
        backupTasks: [
          ObservedBackup(
            taskId: 'UPID:pve1:0001:0002:0003:vzdump:101:root@pam:',
            node: 'pve1',
            guestId: 101,
            startedAt: now.subtract(const Duration(hours: 8, minutes: 43)),
            endedAt: now.subtract(const Duration(hours: 8)),
            result: ObservedBackupResult.succeeded,
          ),
        ],
        now: now,
      );
      final line = brief.entries.first;
      expect(line.kind, BriefKind.backup);
      expect(line.headline, 'Backup finished OK');
      expect(line.detail, contains('pve1'));
      expect(line.detail, contains('43m'));
      expect(line.lastKnown, isFalse);
      expect(line.route, '/home/storage');
    });

    test('missing evidence stays unknown, never proof of none', () {
      final brief = buildLabBrief(
        backupCheckedAt: now,
        backupTasks: [
          ObservedBackup(
            taskId: 'UPID:pve1:0001:0002:0003:vzdump:101:root@pam:',
            node: 'pve1',
            startedAt: now.subtract(const Duration(hours: 40)),
            result: ObservedBackupResult.succeeded,
          ),
        ],
        now: now,
      );
      final line = brief.entries.first;
      expect(line.headline, 'No backup evidence in the last day');
      expect(line.detail.toLowerCase(), contains('unknown'));
      expect(line.lastKnown, isTrue);
    });

    test('failed tasks group into a low-noise count line', () {
      final brief = buildLabBrief(
        backupCheckedAt: now,
        backupTasks: [
          for (var i = 0; i < 3; i++)
            ObservedBackup(
              taskId: 'UPID:pve1:000$i:0002:0003:vzdump:10$i:root@pam:',
              node: 'pve1',
              guestId: 100 + i,
              startedAt: now.subtract(Duration(hours: 2 + i)),
              endedAt: now.subtract(Duration(hours: 1 + i)),
              result: ObservedBackupResult.failed,
            ),
        ],
        now: now,
      );
      expect(
        brief.entries.any((e) => e.headline.contains('3 more backup tasks')),
        isTrue,
      );
    });

    test('partial coverage marks the line last-known', () {
      final brief = buildLabBrief(
        backupCheckedAt: now,
        backupFresh: true,
        backupCoverage: [
          BackupCoverage(
            node: 'pve1',
            from: now.subtract(const Duration(hours: 8)),
            through: now,
            complete: false,
          ),
        ],
        backupTasks: [
          ObservedBackup(
            taskId: 'UPID:pve1:0001:0002:0003:vzdump:101:root@pam:',
            node: 'pve1',
            startedAt: now.subtract(const Duration(hours: 8)),
            result: ObservedBackupResult.succeeded,
          ),
        ],
        now: now,
      );
      expect(brief.entries.first.lastKnown, isTrue);
      expect(brief.entries.first.detail, contains('coverage partial'));
    });

    test('an observer that never ran contributes no backup line', () {
      final brief = buildLabBrief(now: now);
      expect(brief.entries.where((e) => e.kind == BriefKind.backup), isEmpty);
    });
  });

  group('lab brief attention line', () {
    LiveInventory inventory({
      required List<LiveNode> nodes,
      required List<LiveGuest> guests,
    }) => LiveInventory(
      connectionId: 'server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
      sourceUrl: 'https://lab.example:8006',
      checkedAt: now,
      nodes: nodes,
      guests: guests,
    );

    test('offline nodes and flagged memory surface with a route', () {
      final brief = buildLabBrief(
        inventory: inventory(
          nodes: [
            LiveNode(
              name: 'pve1',
              status: NodeStatus.offline,
              metrics: const ResourceMetrics(),
            ),
            LiveNode(
              name: 'pve2',
              status: NodeStatus.online,
              metrics: const ResourceMetrics(),
            ),
          ],
          guests: [
            LiveGuest(
              connectionId: 'server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
              id: 104,
              kind: GuestKind.container,
              node: 'pve2',
              name: 'ubuntu',
              status: GuestStatus.running,
              template: false,
              metrics: const ResourceMetrics(memory: 9, maxMemory: 10),
            ),
          ],
        ),
        inventoryFresh: true,
        now: now,
      );
      final line = brief.entries.singleWhere(
        (e) => e.kind == BriefKind.attention,
      );
      expect(line.headline, contains('1 node not online'));
      expect(line.headline, contains('1 guest at high memory'));
      expect(line.detail, contains('ubuntu'));
      expect(line.route, '/guests');
      expect(line.lastKnown, isFalse);
    });

    test('a fresh quiet inventory may say quiet, with provenance', () {
      final brief = buildLabBrief(
        inventory: inventory(
          nodes: [
            LiveNode(
              name: 'pve1',
              status: NodeStatus.online,
              metrics: const ResourceMetrics(),
            ),
          ],
          guests: const [],
        ),
        inventoryFresh: true,
        now: now,
      );
      final line = brief.entries.singleWhere(
        (e) => e.kind == BriefKind.attention,
      );
      expect(line.headline, 'All visible nodes online, no flagged guests');
      expect(line.why, contains('heads-up, not a diagnosis'));
    });

    test('a stale inventory never claims quiet, it marks last-known', () {
      final brief = buildLabBrief(
        inventory: inventory(
          nodes: [
            LiveNode(
              name: 'pve1',
              status: NodeStatus.online,
              metrics: const ResourceMetrics(),
            ),
          ],
          guests: const [],
        ),
        inventoryFresh: false,
        now: now,
      );
      expect(
        brief.entries.where((e) => e.kind == BriefKind.attention),
        isEmpty,
      );
    });
  });

  group('lab brief journal line', () {
    test('unread journals render as not monitored, never zero errors', () {
      final brief = buildLabBrief(now: now);
      final line = brief.entries.single;
      expect(line.kind, BriefKind.journal);
      expect(line.headline, 'Node journals are not monitored yet');
      expect(line.why.toLowerCase(), contains('not monitored'));
    });

    test('monitored reads report a grouped account only', () {
      final brief = buildLabBrief(
        journalSources: [
          BriefJournalSource(
            node: 'pve1',
            monitored: true,
            findings: 4,
            permissionChecked: true,
            checkedAt: now.subtract(const Duration(minutes: 5)),
          ),
          BriefJournalSource(node: 'pve2', monitored: false, findings: 0),
        ],
        now: now,
      );
      final line = brief.entries.single;
      expect(line.headline, '4 journal findings on 1 node');
      expect(line.why, contains('Nodes without a read are not monitored'));
      expect(line.lastKnown, isFalse);
    });

    test('stale journal reads mark the line last-known', () {
      final brief = buildLabBrief(
        journalSources: [
          BriefJournalSource(
            node: 'pve1',
            monitored: true,
            findings: 0,
            checkedAt: now.subtract(const Duration(hours: 3)),
          ),
        ],
        now: now,
      );
      expect(brief.entries.single.lastKnown, isTrue);
    });
  });
}
