import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart'
    show companionPrefProvider;
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/guest_filters.dart';
import 'package:proxmie/features/inventory/domain/saved_guest_filter.dart';

import '../connections/helpers.dart';

class MemoryPrefStore implements CompanionPrefStore {
  MemoryPrefStore([Map<String, String>? seed]) : values = {...?seed};
  final Map<String, String> values;
  @override
  Future<String?> load(String key) async => values[key];
  @override
  Future<void> save(String key, String value) async => values[key] = value;
}

class FixedConnection extends LiveConnectionController {
  FixedConnection(this.value);
  final LiveConnectionState value;
  @override
  LiveConnectionState build() => value;
}

final saved = fixtureConnection();
final other = SavedConnection(
  id: 'server-${List.filled(32, 'b').join()}',
  name: 'Other server',
  primary: ServerAddress.parse('https://other.example:8006'),
  kind: AddressKind.other,
  localBackup: ServerAddress.parse('https://backup.example:8006'),
  tokenId: fixtureToken().id,
  primaryFingerprint: fixturePin,
);

String filtersPrefKey(String connectionId) =>
    'proxmie.guest.filters.v1.$connectionId';

String listPayload(Iterable<String> values) =>
    jsonEncode({'schemaVersion': 1, 'values': values.toList()});

ProviderContainer containerFor(
  SavedConnection connection,
  MemoryPrefStore store,
) {
  final container = ProviderContainer(
    overrides: [
      companionPrefProvider.overrideWithValue(store),
      liveConnectionProvider.overrideWith(
        () => FixedConnection(
          LiveConnectionState(saved: connection, phase: LivePhase.connected),
        ),
      ),
    ],
  );
  addTearDown(container.dispose);
  // Kick off the provider so its load is in flight before tests settle.
  container.read(guestFiltersProvider);
  return container;
}

Future<void> settle() async {
  for (var i = 0; i < 8; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  group('saved guest filter model', () {
    test('parse validates the name and keeps the chosen filters', () {
      final filter = SavedGuestFilter.parse(
        name: '  DB nodes  ',
        kindName: 'container',
        stateName: 'running',
      );
      expect(filter, isNotNull);
      expect(filter!.name, 'DB nodes');
      expect(filter.kind, GuestKind.container);
      expect(filter.state, GuestStateFilter.running);
      expect(filter.id, isNotEmpty);
    });

    test('defaults to every type and all states', () {
      final filter = SavedGuestFilter.parse(name: 'Everything');
      expect(filter!.kind, isNull);
      expect(filter.state, GuestStateFilter.all);
    });

    test('rejects names that cannot identify a preset', () {
      for (final name in ['', '   ', 'x' * 41, null, 7]) {
        expect(SavedGuestFilter.parse(name: name), isNull, reason: '$name');
      }
    });

    test('cleans control characters out of the name', () {
      final filter = SavedGuestFilter.parse(name: 'a\nb\tc');
      expect(filter!.name, 'a b c');
    });

    test('unknown kinds or states are rejected, never widened to all', () {
      expect(
        SavedGuestFilter.parse(name: 'x', kindName: 'lxc'),
        isNull,
        reason: 'an unknown kind must not silently become "every type"',
      );
      expect(
        SavedGuestFilter.parse(name: 'x', stateName: 'paused'),
        isNull,
        reason: 'an unknown state must not silently become "all"',
      );
    });

    test('fromMap keeps the stored id and round-trips', () {
      final filter = SavedGuestFilter(
        id: 'seed-1',
        name: 'Windows',
        kind: GuestKind.vm,
        state: GuestStateFilter.stopped,
      );
      final restored = SavedGuestFilter.fromMap(filter.toMap());
      expect(restored!.id, 'seed-1');
      expect(restored.name, 'Windows');
      expect(restored.kind, GuestKind.vm);
      expect(restored.state, GuestStateFilter.stopped);
      expect(SavedGuestFilter.fromMap('nope'), isNull);
      expect(SavedGuestFilter.fromMap({'id': '', 'name': 'x'}), isNull);
      expect(
        SavedGuestFilter.fromMap({'id': 'a-1', 'name': 'x', 'state': 'zzz'}),
        isNull,
      );
    });
  });

  group('guest filters controller', () {
    test(
      'loads this connection’s presets and drops malformed entries',
      () async {
        final store = MemoryPrefStore({
          filtersPrefKey(saved.id): listPayload([
            jsonEncode({
              'id': 'seed-1',
              'name': 'Running DBs',
              'kind': 'container',
              'state': 'running',
            }),
            'not-json',
            jsonEncode({'id': 'seed-2', 'name': '', 'state': 'all'}),
          ]),
        });
        final container = containerFor(saved, store);
        expect(container.read(guestFiltersProvider), isEmpty);
        await settle();
        final filters = container.read(guestFiltersProvider);
        expect(filters.length, 1);

        expect(filters.single.id, 'seed-1');
        expect(filters.single.name, 'Running DBs');
        expect(filters.single.kind, GuestKind.container);
        expect(filters.single.state, GuestStateFilter.running);
      },
    );

    test(
      'add and remove persist; a fresh container restores stored ids',
      () async {
        final store = MemoryPrefStore();
        final container = containerFor(saved, store);
        await container
            .read(guestFiltersProvider.notifier)
            .add(
              name: 'Stopped LXCs',
              kind: GuestKind.container,
              state: GuestStateFilter.stopped,
            );
        final first = container.read(guestFiltersProvider).single;
        expect(first.name, 'Stopped LXCs');

        final restored = containerFor(saved, store);
        await settle();
        final filters = restored.read(guestFiltersProvider);
        expect(filters.map((f) => f.id).toList(), [first.id]);
        expect(filters.single.kind, GuestKind.container);
        expect(filters.single.state, GuestStateFilter.stopped);

        await restored.read(guestFiltersProvider.notifier).remove(first.id);
        expect(restored.read(guestFiltersProvider), isEmpty);
        expect(await store.load(filtersPrefKey(saved.id)), isNotNull);
        expect(
          await StringListPref(
            store: store,
            key: filtersPrefKey(saved.id),
          ).load(),
          isEmpty,
        );
      },
    );

    test('a fresh add wins over a load that was already in flight', () async {
      final store = MemoryPrefStore();
      final container = containerFor(saved, store);
      // The helper's read left the load in flight; add before it completes.
      await container
          .read(guestFiltersProvider.notifier)
          .add(
            name: 'Running VMs',
            kind: GuestKind.vm,
            state: GuestStateFilter.running,
          );
      await settle();
      final filters = container.read(guestFiltersProvider);
      expect(filters.map((f) => f.name).toList(), ['Running VMs']);
    });

    test('presets never cross connections', () async {
      final store = MemoryPrefStore({
        filtersPrefKey(saved.id): listPayload([
          jsonEncode({'id': 'a-1', 'name': 'A', 'state': 'running'}),
        ]),
        filtersPrefKey(other.id): listPayload([
          jsonEncode({'id': 'b-1', 'name': 'B', 'state': 'stopped'}),
        ]),
      });
      final first = containerFor(saved, store);
      await settle();
      expect(first.read(guestFiltersProvider).single.id, 'a-1');
      final second = containerFor(other, store);
      await settle();
      expect(second.read(guestFiltersProvider).single.id, 'b-1');
    });

    test('the shortlist is capped', () async {
      final store = MemoryPrefStore();
      final container = containerFor(saved, store);
      final controller = container.read(guestFiltersProvider.notifier);
      for (var i = 0; i < 25; i++) {
        await controller.add(
          name: 'Filter $i',
          kind: null,
          state: GuestStateFilter.all,
        );
      }
      expect(container.read(guestFiltersProvider).length, 20);
    });
  });
}
