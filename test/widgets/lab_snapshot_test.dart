import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/widgets/domain/lab_snapshot.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/data/resource_parser.dart';
import '../inventory/fixtures.dart';

void main() {
  const id = 'server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
  final saved = SavedConnection(
    id: id,
    name: 'Lab\nname',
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
  final certificate = CertificateDetails(
    fingerprint: 'a' * 64,
    subject: 'private subject',
    issuer: 'private issuer',
    validFrom: now,
    validUntil: now.add(const Duration(days: 1)),
  );
  final verification = ConnectionVerification(
    version: '9',
    release: 'x',
    permissions: const {},
    checkedAt: now,
    activeUrl: saved.primary.url,
    certificate: certificate,
  );
  final live = LiveConnectionState(
    saved: saved,
    phase: LivePhase.connected,
    verification: verification,
  );
  final inventory = LiveInventoryState(snapshot: snapshot, fresh: true);

  test(
    'display projection whitelists values and excludes credentials/routes',
    () {
      final result = labSnapshot(live, inventory, 3)!;
      expect(result['status'], 'observed');
      expect(result['running'], 1);
      expect(result['stopped'], 1);
      expect(result['unknown'], 1);
      expect(result['attention'], 3);
      expect(result['name'], 'Labname');
      expect(result.keys.toSet(), {
        'schema',
        'connectionId',
        'name',
        'status',
        'checkedAt',
        'running',
        'stopped',
        'unknown',
        'partial',
        'attention',
        'guests',
        'guestsTruncated',
        'backup',
      });
      expect(result['schema'], 3);
      final encoded = jsonEncode(result);
      // Schema 2 carries the favorites projection; only guest identity,
      // status and current usage are included, never secrets or pools/tags.
      for (final value in [
        'private.example',
        'private@pve',
        'private subject',
        'Services',
      ]) {
        expect(encoded, isNot(contains(value)));
      }
      expect(encoded, contains('Atlas'));
      expect(encoded, contains('Garden'));
    },
  );
  test('stale/offline does not project current attention', () {
    final result = labSnapshot(
      LiveConnectionState(saved: saved, phase: LivePhase.disconnected),
      inventory,
      3,
    )!;
    expect(result['status'], 'lastKnown');
    expect(result['running'], 1);
    expect(result['attention'], isNull);
  });
  test('unverified route cannot claim observed connection', () {
    final other = ConnectionVerification(
      version: '9',
      release: 'x',
      permissions: const {},
      checkedAt: now,
      activeUrl: 'https://other:8006',
      certificate: certificate,
    );
    expect(
      labSnapshot(
        LiveConnectionState(
          saved: saved,
          phase: LivePhase.connected,
          verification: other,
        ),
        inventory,
        1,
      )!['status'],
      'lastKnown',
    );
  });
  test(
    'auth, trust, access failures and disabled connections suppress data',
    () {
      for (final problem in [
        ConnectionProblem.authentication,
        ConnectionProblem.certificate,
        ConnectionProblem.certificateChanged,
        ConnectionProblem.permission,
      ]) {
        final result = labSnapshot(
          LiveConnectionState(
            saved: saved,
            failure: ConnectionFailure(problem, 'PRIVATE RAW ERROR'),
          ),
          inventory,
          3,
        )!;
        expect(result['status'], 'unavailable');
        expect(result['running'], isNull);
        expect(result['checkedAt'], isNull);
        expect(result['guests'], isNull);
        expect(result['guestsTruncated'], false);
        expect(jsonEncode(result), isNot(contains('PRIVATE')));
      }
      expect(
        labSnapshot(
          LiveConnectionState(saved: saved.copyWith(autoConnect: false)),
          inventory,
          3,
        )!['running'],
        isNull,
      );
    },
  );
  test('removed and different connections never leak previous counts', () {
    expect(labSnapshot(const LiveConnectionState(), inventory, 3), isNull);
    final other = ResourceParser().parse(
      resourceFixture(),
      connectionId: 'other',
      sourceUrl: saved.primary.url,
      checkedAt: now,
    );
    expect(
      labSnapshot(
        live,
        LiveInventoryState(snapshot: other, fresh: true),
        3,
      )!['running'],
      isNull,
    );
  });
  test('data-less fresh-session placeholder is detected for skipping', () {
    // A fresh session that has observed nothing yet: identity without data.
    final emptySession = labSnapshot(
      LiveConnectionState(saved: saved, phase: LivePhase.connecting),
      const LiveInventoryState(),
      0,
    );
    expect(emptySession!['status'], 'lastKnown');
    expect(emptySession['checkedAt'], isNull);
    expect(
      labSnapshotIsPlaceholder(emptySession, const LiveInventoryState()),
      isTrue,
    );
    // Observed data is never a placeholder.
    expect(
      labSnapshotIsPlaceholder(labSnapshot(live, inventory, 0), inventory),
      isFalse,
    );
    // lastKnown with real observation data (disconnected after a read) keeps
    // publishing so the store keeps its timestamps.
    final stale = labSnapshot(
      LiveConnectionState(saved: saved, phase: LivePhase.disconnected),
      inventory,
      0,
    )!;
    expect(stale['status'], 'lastKnown');
    expect(stale['checkedAt'], isNotNull);
    expect(labSnapshotIsPlaceholder(stale, inventory), isFalse);
    // Blocked connections must still publish their honest unavailable state.
    final blocked = labSnapshot(
      LiveConnectionState(
        saved: saved,
        failure: ConnectionFailure(
          ConnectionProblem.authentication,
          'PRIVATE RAW ERROR',
        ),
      ),
      const LiveInventoryState(),
      0,
    )!;
    expect(blocked['status'], 'unavailable');
    expect(
      labSnapshotIsPlaceholder(blocked, const LiveInventoryState()),
      isFalse,
    );
    // A snapshot observed for a different connection is a real switch: publish.
    final other = ResourceParser().parse(
      resourceFixture(),
      connectionId: 'other',
      sourceUrl: saved.primary.url,
      checkedAt: now,
    );
    final switched = labSnapshot(
      live,
      LiveInventoryState(snapshot: other, fresh: true),
      0,
    )!;
    expect(switched['status'], 'lastKnown');
    expect(
      labSnapshotIsPlaceholder(switched, LiveInventoryState(snapshot: other)),
      isFalse,
    );
    // No saved connection clears the store and is never a placeholder.
    expect(labSnapshotIsPlaceholder(null, const LiveInventoryState()), isFalse);
  });
  test('widget links cannot inject routes or select a different server', () {
    expect(
      labWidgetRoute({
        'connectionId': id,
        'route': '/guests/ct-100',
        'action': 'shutdown',
      }, id),
      '/home',
    );
    expect(labWidgetRoute({'connectionId': 'other'}, id), '/connections');
    expect(labWidgetRoute({'connectionId': id}, null), '/connections');
    expect(labWidgetRoute('bad', id), '/connections');
  });
}
