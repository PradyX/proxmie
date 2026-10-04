import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/widgets/domain/lab_snapshot.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import '../inventory/fixtures.dart';

void main() {
  const id = 'server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  final saved = SavedConnection(
    id: id,
    name: 'Lab',
    primary: ServerAddress.parse('https://private.example:8006'),
    kind: AddressKind.other,
    tokenId: 'private@pve!secret-id',
    primaryFingerprint: 'a' * 64,
  );
  final now = DateTime.utc(2026, 10, 4);
  final snapshot = ResourceParser().parse(
    resourceFixture(),
    connectionId: id,
    sourceUrl: saved.primary.url,
    checkedAt: now,
  );
  final inventory = LiveInventoryState(snapshot: snapshot, fresh: true);
  final live = LiveConnectionState(saved: saved, phase: LivePhase.disconnected);

  List<Map<String, Object?>> guests(Map<String, Object?> result) =>
      (result['guests']! as List).cast<Map<String, Object?>>();

  test('guest projection is whitelisted, ordered and excludes templates', () {
    final result = labSnapshot(live, inventory, 0)!;
    final projected = guests(result);
    expect(projected.map((g) => g['id']), [
      'container-101',
      'container-103',
      'vm-100',
    ]);
    expect(projected.first.keys.toSet(), {
      'id',
      'kind',
      'name',
      'status',
      'cpu',
      'memory',
      'maxMemory',
    });
    for (final guest in projected) {
      expect(guest['id'], matches(RegExp(r'^(vm|container)-\d+$')));
      expect(guest['kind'], anyOf('vm', 'container'));
      expect(guest['status'], anyOf('running', 'stopped', 'unknown'));
    }
    expect(result['guestsTruncated'], false);
    final encoded = jsonEncode(result);
    for (final secret in ['private.example', 'private@pve', 'a' * 64]) {
      expect(encoded, isNot(contains(secret)));
    }
  });

  test('current usage is projected only for running guests', () {
    final projected = guests(labSnapshot(live, inventory, 0)!);
    final running = projected.singleWhere((g) => g['id'] == 'vm-100');
    expect(running['cpu'], 0.1);
    expect(running['memory'], 3 * 1073741824);
    expect(running['maxMemory'], 4 * 1073741824);
    for (final stopped in projected.where((g) => g['id'] != 'vm-100')) {
      expect(stopped['cpu'], isNull);
      expect(stopped['memory'], isNull);
      expect(stopped['maxMemory'], isNull);
    }
  });
  test('guest names are sanitized and capped', () {
    final guest = LiveGuest(
      connectionId: id,
      id: 200,
      kind: GuestKind.container,
      node: 'alpha',
      name: 'Priv\nate\u0000 ${'x' * 200}',
      status: GuestStatus.stopped,
      template: false,
      metrics: const ResourceMetrics(),
    );
    final dirty = LiveInventory(
      connectionId: id,
      sourceUrl: saved.primary.url,
      checkedAt: now,
      nodes: const [],
      guests: [guest],
    );
    final name =
        guests(
              labSnapshot(
                live,
                LiveInventoryState(snapshot: dirty, fresh: true),
                0,
              )!,
            ).single['name']!
            as String;
    expect(name.length, 80);
    expect(name, startsWith('Private '));
    expect(name, isNot(contains('\n')));
    expect(name, isNot(contains('\u0000')));
  });

  test('guest list is bounded and marks truncation', () {
    final many = ResourceParser().parse(
      [
        for (var i = 0; i < 200; i++)
          {
            'id': 'lxc/${1000 + i}',
            'type': 'lxc',
            'vmid': 1000 + i,
            'node': 'alpha',
            'name': 'guest$i',
            'status': 'stopped',
          },
      ],
      connectionId: id,
      sourceUrl: saved.primary.url,
      checkedAt: now,
    );
    final result = labSnapshot(
      live,
      LiveInventoryState(snapshot: many, fresh: true),
      0,
    )!;
    expect(guests(result).length, labSnapshotGuestLimit);
    expect(result['guestsTruncated'], true);
  });

  test('blocked, removed and different connections never leak guests', () {
    final other = ResourceParser().parse(
      resourceFixture(),
      connectionId: 'other',
      sourceUrl: saved.primary.url,
      checkedAt: now,
    );
    final mismatched = labSnapshot(
      live,
      LiveInventoryState(snapshot: other, fresh: true),
      0,
    )!;
    expect(mismatched['guests'], isNull);
    expect(mismatched['guestsTruncated'], false);
    expect(labSnapshot(const LiveConnectionState(), inventory, 0), isNull);
    final blocked = labSnapshot(
      LiveConnectionState(
        saved: saved,
        failure: const ConnectionFailure(
          ConnectionProblem.authentication,
          'PRIVATE RAW ERROR',
        ),
      ),
      inventory,
      0,
    )!;
    expect(blocked['guests'], isNull);
    expect(jsonEncode(blocked), isNot(contains('PRIVATE')));
  });

  test('favorites rows open the matching detail route only', () {
    expect(
      favoriteWidgetRoute({'connectionId': id, 'guest': 'lxc-101'}, id),
      '/connections',
    );
    expect(
      favoriteWidgetRoute({'connectionId': id, 'guest': 'container-101'}, id),
      '/guests/container-101',
    );
    expect(
      favoriteWidgetRoute({'connectionId': id, 'guest': 'vm-100'}, id),
      '/guests/vm-100',
    );
    for (final hostile in [
      {'connectionId': id, 'guest': '/guests/vm-100'},
      {'connectionId': id, 'guest': 'vm-100/../settings'},
      {'connectionId': id, 'guest': 'vm-100?x=1'},
      {'connectionId': id, 'guest': 'vm-100\n'},
      {'connectionId': id, 'guest': 'vm'},
      {'connectionId': id},
      {'connectionId': 'other', 'guest': 'vm-100'},
      'vm-100',
      null,
    ]) {
      expect(favoriteWidgetRoute(hostile, id), '/connections');
    }
    expect(
      favoriteWidgetRoute({'connectionId': id, 'guest': 'vm-100'}, null),
      '/connections',
    );
  });
}
