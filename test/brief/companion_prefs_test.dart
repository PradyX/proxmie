import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/brief/application/service_icons.dart';
import 'package:proxmie/features/brief/application/service_links.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/brief/data/service_icon_store.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/features/brief/presentation/lab_brief_panel.dart';
import 'package:proxmie/shared/widgets/bento_layout.dart';
import 'package:proxmie/shared/widgets/home_style_scope.dart';
import 'package:proxmie/shared/widgets/rack_layout.dart';
import 'package:proxmie/features/brief/presentation/service_links_page.dart';
import 'package:proxmie/features/brief/presentation/service_icon_badge.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/rack_home.dart';
import 'package:proxmie/features/journal/application/node_journal_controller.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';

import '../connections/helpers.dart';

class MemoryPrefStore implements CompanionPrefStore {
  MemoryPrefStore([Map<String, String>? seed]) : values = {...?seed};
  final Map<String, String> values;
  @override
  Future<String?> load(String key) async => values[key];
  @override
  Future<void> save(String key, String value) async => values[key] = value;
}

const iconCatalogRef = '0123456789abcdef0123456789abcdef01234567';
const iconCatalogJson =
    '{"schemaVersion":1,"ref":"$iconCatalogRef","icons":['
    '{"s":"heimdall"},'
    '{"s":"jellyfin"},'
    '{"s":"plex","l":"plex-light"},'
    '{"s":"proxmox","a":["Virtualization Platform"],'
    '"l":"proxmox-light"}]}';

/// A 1×1 PNG, so stored icons are real decodable artwork in widget tests.
final Uint8List iconPngBytes = base64Decode(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8'
  'AAAAASUVORK5CYII=',
);

/// An in-memory icon library: no plugin channels, no network.
class FakeIconStore implements ServiceIconStore {
  FakeIconStore({this.fails = false, Map<String, Uint8List>? seed})
    : stored = {...?seed};
  final bool fails;
  final Map<String, Uint8List> stored;
  final List<(String, String)> downloads = [];

  @override
  Future<Map<String, Uint8List>> scan() async => {...stored};

  @override
  Future<Uint8List?> download(String fileSlug, {required String ref}) async {
    downloads.add((fileSlug, ref));
    if (fails) return null;
    stored[fileSlug] = iconPngBytes;
    return iconPngBytes;
  }
}

class FixedConnection extends LiveConnectionController {
  FixedConnection(this.value);
  final LiveConnectionState value;
  @override
  LiveConnectionState build() => value;
}

class FixedInventory extends LiveInventoryController {
  FixedInventory(this.value);
  final LiveInventoryState value;
  @override
  LiveInventoryState build() => value;
}

class FixedBackup extends BackupObserver {
  FixedBackup(this.value);
  final BackupObserverState value;
  @override
  BackupObserverState build() => value;
}

class FixedJournal extends NodeJournalController {
  FixedJournal(this.value);
  final JournalState value;
  @override
  JournalState build() => value;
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

String pinPrefKey(String connectionId) => 'proxmie.guest.pins.v1.$connectionId';
String linksPrefKey(String connectionId) =>
    'proxmie.service.links.v1.$connectionId';
String listPayload(Iterable<String> values) =>
    jsonEncode({'schemaVersion': 1, 'values': values.toList()});

/// The stored service links, decoded and in stored order.
List<Map<String, Object?>> _storedLinks(MemoryPrefStore store) {
  final raw = store.values[linksPrefKey(saved.id)];
  if (raw == null) return const [];
  final payload = jsonDecode(raw) as Map<String, Object?>;
  return [
    for (final value in payload['values']! as List)
      jsonDecode(value as String) as Map<String, Object?>,
  ];
}

LiveInventory inventoryFixture(String connectionId) => LiveInventory(
  connectionId: connectionId,
  sourceUrl: 'https://primary.example:8006',
  checkedAt: DateTime.utc(2026, 10, 5, 9),
  nodes: [
    const LiveNode(
      name: 'pve1',
      status: NodeStatus.online,
      metrics: ResourceMetrics(),
    ),
  ],
  guests: [
    LiveGuest(
      connectionId: connectionId,
      id: 100,
      kind: GuestKind.vm,
      node: 'pve1',
      name: 'alpha',
      status: GuestStatus.running,
      template: false,
      metrics: ResourceMetrics(),
    ),
    LiveGuest(
      connectionId: connectionId,
      id: 101,
      kind: GuestKind.container,
      node: 'pve1',
      name: 'beta',
      status: GuestStatus.stopped,
      template: false,
      metrics: ResourceMetrics(),
    ),
  ],
);

Future<void> settle() async {
  for (var i = 0; i < 8; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  group('pin key helpers', () {
    test('a valid key round-trips with its connection and route', () {
      final parsed = parsePinKey('${saved.id}/vm-100');
      expect(parsed, isNotNull);
      expect(parsed!.connectionId, saved.id);
      expect(parsed.routeId, 'vm-100');
      expect(pinKey(parsed.connectionId, parsed.routeId), '${saved.id}/vm-100');
    });

    test('malformed keys are rejected, not guessed', () {
      for (final key in [
        'vm-100',
        'server-tooshort/vm-100',
        '${saved.id}/',
        '${saved.id}/${'x' * 65}',
        'garbage',
      ]) {
        expect(parsePinKey(key), isNull, reason: key);
      }
    });
  });

  group('service link validation', () {
    test('accepts http and https addresses with a real host', () {
      for (final url in [
        'https://heimdall.lan',
        'http://media.lan:8096',
        'http://192.168.1.7:8096',
      ]) {
        final link = ServiceLink.parse(label: ' My service ', url: url);
        expect(link, isNotNull, reason: url);
        expect(link!.url, url);
        expect(link.label, 'My service');
        expect(link.id, isNotEmpty);
      }
    });

    test('cleans control characters out of the label', () {
      final link = ServiceLink.parse(label: 'he\ni\tm', url: 'https://a.lan');
      expect(link!.label, 'he i m');
    });

    test('rejects schemes, hosts and sizes the app must not guess around', () {
      for (final (label, url) in [
        ('x', 'ftp://files.lan'),
        ('x', 'javascript:alert(1)'),
        ('x', 'https://'),
        ('x', 'http://localhost'),
        ('x', 'https://host with space.lan'),
        ('x', 'https://ok.lan/\x00'),
        ('', 'https://ok.lan'),
        ('y' * 61, 'https://ok.lan'),
        ('x', 'z' * 501),
      ]) {
        expect(
          ServiceLink.parse(label: label, url: url),
          isNull,
          reason: '$label $url',
        );
      }
    });

    test('fromMap keeps the stored id and rejects invalid payloads', () {
      final link = ServiceLink(id: 'seed-1', label: 'A', url: 'https://a.lan');
      final restored = ServiceLink.fromMap(link.toMap());
      expect(restored!.id, 'seed-1');
      expect(restored.label, 'A');
      expect(ServiceLink.fromMap('nope'), isNull);
      expect(
        ServiceLink.fromMap({'id': '', 'label': 'A', 'url': 'https://a.lan'}),
        isNull,
      );
      expect(
        ServiceLink.fromMap({
          'id': 'seed-2',
          'label': 'A',
          'url': 'ftp://a.lan',
        }),
        isNull,
      );
    });
  });

  group('guest pins controller', () {
    test(
      'loads stored pins for the active connection and drops malformed keys',
      () async {
        final store = MemoryPrefStore({
          pinPrefKey(saved.id): listPayload([
            pinKey(saved.id, 'vm-100'),
            'garbage-key',
          ]),
        });
        final container = ProviderContainer(
          overrides: [
            companionPrefProvider.overrideWithValue(store),
            liveConnectionProvider.overrideWith(
              () => FixedConnection(
                LiveConnectionState(saved: saved, phase: LivePhase.connected),
              ),
            ),
          ],
        );
        addTearDown(container.dispose);
        expect(container.read(guestPinsProvider), isEmpty);
        await settle();
        expect(container.read(guestPinsProvider), {pinKey(saved.id, 'vm-100')});
      },
    );

    test('toggle adds, persists and then removes the pin', () async {
      final store = MemoryPrefStore();
      final container = ProviderContainer(
        overrides: [
          companionPrefProvider.overrideWithValue(store),
          liveConnectionProvider.overrideWith(
            () => FixedConnection(
              LiveConnectionState(saved: saved, phase: LivePhase.connected),
            ),
          ),
        ],
      );
      addTearDown(container.dispose);
      await settle();
      final controller = container.read(guestPinsProvider.notifier);
      await controller.toggle(saved.id, 'vm-100');
      expect(container.read(guestPinsProvider), {pinKey(saved.id, 'vm-100')});
      final stored = await StringListPref(
        store: store,
        key: pinPrefKey(saved.id),
      ).load();
      expect(stored, [pinKey(saved.id, 'vm-100')]);
      await controller.toggle(saved.id, 'vm-100');
      expect(container.read(guestPinsProvider), isEmpty);
      expect(
        await StringListPref(store: store, key: pinPrefKey(saved.id)).load(),
        isEmpty,
      );
    });

    test('pins never cross connections', () async {
      final store = MemoryPrefStore({
        pinPrefKey(saved.id): listPayload([pinKey(saved.id, 'vm-100')]),
        pinPrefKey(other.id): listPayload([pinKey(other.id, 'ct-101')]),
      });
      Future<Set<String>> pinsFor(SavedConnection connection) {
        final container = ProviderContainer(
          overrides: [
            companionPrefProvider.overrideWithValue(store),
            liveConnectionProvider.overrideWith(
              () => FixedConnection(
                LiveConnectionState(
                  saved: connection,
                  phase: LivePhase.connected,
                ),
              ),
            ),
          ],
        );
        addTearDown(container.dispose);
        container.read(guestPinsProvider);
        return settle().then((_) => container.read(guestPinsProvider));
      }

      expect(await pinsFor(saved), {pinKey(saved.id, 'vm-100')});
      expect(await pinsFor(other), {pinKey(other.id, 'ct-101')});
    });
  });

  group('service links controller', () {
    test('add rejects invalid input and never persists it', () async {
      final store = MemoryPrefStore();
      final container = _linksContainer(store);
      addTearDown(container.dispose);
      await container
          .read(serviceLinksProvider.notifier)
          .add(label: 'Broken', url: 'http://localhost');
      expect(container.read(serviceLinksProvider), isEmpty);
      expect(store.values[linksPrefKey(saved.id)], isNull);
    });

    test(
      'add and remove persist; a fresh container restores stored ids',
      () async {
        final store = MemoryPrefStore();
        final container = _linksContainer(store);
        addTearDown(container.dispose);
        await container
            .read(serviceLinksProvider.notifier)
            .add(label: 'Heimdall', url: 'https://heimdall.lan');
        final first = container.read(serviceLinksProvider).single;
        expect(first.label, 'Heimdall');
        await container
            .read(serviceLinksProvider.notifier)
            .add(label: 'Media', url: 'http://media.lan:8096');
        expect(container.read(serviceLinksProvider).length, 2);

        final restored = _linksContainer(store);
        addTearDown(restored.dispose);
        await settle();
        final links = restored.read(serviceLinksProvider);
        expect(links.map((link) => link.id), [first.id, isNot(first.id)]);
        expect(links.map((link) => link.url), [
          'https://heimdall.lan',
          'http://media.lan:8096',
        ]);

        await restored.read(serviceLinksProvider.notifier).remove(first.id);
        expect(restored.read(serviceLinksProvider).length, 1);
      },
    );

    test('move reorders the stored list and keeps every link', () async {
      final store = MemoryPrefStore();
      final container = _linksContainer(store);
      addTearDown(container.dispose);
      await container
          .read(serviceLinksProvider.notifier)
          .add(label: 'Heimdall', url: 'https://heimdall.lan');
      await container
          .read(serviceLinksProvider.notifier)
          .add(label: 'Media', url: 'http://media.lan:8096');
      await container
          .read(serviceLinksProvider.notifier)
          .add(label: 'Proxmox', url: 'https://pve.lan:8006');
      final ids = container.read(serviceLinksProvider).map((l) => l.id);

      await container.read(serviceLinksProvider.notifier).move(ids.last, 0);
      expect(container.read(serviceLinksProvider).map((l) => l.label), [
        'Proxmox',
        'Heimdall',
        'Media',
      ]);
      // Out-of-range targets are clamped, not dropped.
      await container.read(serviceLinksProvider.notifier).move(ids.last, 99);
      expect(container.read(serviceLinksProvider).map((l) => l.label), [
        'Heimdall',
        'Media',
        'Proxmox',
      ]);

      final restored = _linksContainer(store);
      addTearDown(restored.dispose);
      await settle();
      expect(restored.read(serviceLinksProvider).map((l) => l.label), [
        'Heimdall',
        'Media',
        'Proxmox',
      ]);
    });

    test('update edits in place and rejects input the model refuses', () async {
      final store = MemoryPrefStore();
      final container = _linksContainer(store);
      addTearDown(container.dispose);
      await container
          .read(serviceLinksProvider.notifier)
          .add(label: 'Media', url: 'http://media.lan:8096');
      final link = container.read(serviceLinksProvider).single;

      await container
          .read(serviceLinksProvider.notifier)
          .update(
            id: link.id,
            label: 'Media server',
            url: 'http://media.lan:8097',
          );
      final updated = container.read(serviceLinksProvider).single;
      expect(updated.id, link.id);
      expect(updated.label, 'Media server');
      expect(updated.url, 'http://media.lan:8097');

      await container
          .read(serviceLinksProvider.notifier)
          .update(id: link.id, label: 'Broken', url: 'http://localhost');
      expect(container.read(serviceLinksProvider).single.url, updated.url);
      await container
          .read(serviceLinksProvider.notifier)
          .update(id: 'gone', label: 'Nope', url: 'https://nope.lan');
      expect(container.read(serviceLinksProvider), hasLength(1));
    });

    testWidgets('open launches the configured URL in the system browser', (
      tester,
    ) async {
      final launched = <MethodCall>[];
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        const MethodChannel('plugins.flutter.io/url_launcher'),
        (call) async {
          launched.add(call);
          return true;
        },
      );
      addTearDown(
        () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
          const MethodChannel('plugins.flutter.io/url_launcher'),
          null,
        ),
      );
      final container = _linksContainer(MemoryPrefStore());
      addTearDown(container.dispose);
      final link = ServiceLink(
        id: 'x-1',
        label: 'Heimdall',
        url: 'https://heimdall.lan/dashboard',
      );
      expect(
        await container.read(serviceLinksProvider.notifier).open(link),
        isTrue,
      );
      expect(
        launched.single.arguments['url'],
        'https://heimdall.lan/dashboard',
      );
    });
  });

  group('lab brief companion sections', () {
    for (final (width, columns) in [
      (320.0, 4),
      (390.0, 4),
      (600.0, 6),
      (800.0, 6),
      (960.0, 8),
      (1280.0, 8),
    ]) {
      for (final scale in [1.0, 2.0]) {
        testWidgets(
          'service canvas wraps 19 services into $columns columns at $width, text $scale',
          (tester) async {
            tester.view.devicePixelRatio = 1;
            tester.view.physicalSize = Size(width, 1200);
            tester.platformDispatcher.textScaleFactorTestValue = scale;
            addTearDown(() {
              tester.view.resetPhysicalSize();
              tester.view.resetDevicePixelRatio();
              tester.platformDispatcher.clearTextScaleFactorTestValue();
            });
            final store = MemoryPrefStore({
              linksPrefKey(saved.id): listPayload([
                for (var i = 0; i < 19; i++)
                  jsonEncode(
                    ServiceLink(
                      id: 'grid-$i',
                      label: i.isEven
                          ? 'Home Assistant service $i'
                          : 'AdGuard $i',
                      url: 'https://service-$i.lan',
                    ).toMap(),
                  ),
              ]),
            });
            await tester.pumpWidget(_harness(store));
            await tester.pumpAndSettle();
            expect(tester.takeException(), isNull);
            Rect tile(int index) =>
                tester.getRect(find.byKey(Key('service-tile-grid-$index')));
            expect(tile(0).top, tile(columns - 1).top);
            expect(tile(columns).top, greaterThan(tile(0).bottom));
            expect(tile(columns).left, tile(0).left);
            expect(tile(0).width, greaterThanOrEqualTo(48));
            expect(tile(columns - 1).right, lessThanOrEqualTo(width + .01));
            final badge = find.byType(ServiceIconBadge).first;
            final badgeSize = tester.getSize(badge);
            expect(badgeSize.width, greaterThanOrEqualTo(58));
            expect(badgeSize.width, lessThanOrEqualTo(64));
            expect(badgeSize.height, badgeSize.width);
            expect(badgeSize.width, lessThanOrEqualTo(tile(0).width - 8));
            if (width >= 390) expect(badgeSize, const Size(64, 64));
            for (var i = 1; i < columns; i++) {
              expect(
                tester.getTopLeft(find.byType(ServiceIconBadge).at(i)).dy,
                tester.getTopLeft(badge).dy,
                reason: 'artwork aligns even when labels wrap differently',
              );
            }
            expect(find.byTooltip('Home Assistant service 0'), findsOneWidget);
            // The last row is reachable even beyond a nominal 4x4 grid.
            final last = find.byKey(const Key('service-tile-grid-18'));
            await tester.ensureVisible(last);
            await tester.pumpAndSettle();
            expect(last.hitTestable(), findsOneWidget);
            expect(tester.takeException(), isNull);
          },
        );
      }
    }

    testWidgets('renders pinned guests and service tiles from stored prefs', (
      tester,
    ) async {
      final store = MemoryPrefStore({
        pinPrefKey(saved.id): listPayload([
          pinKey(saved.id, 'vm-100'),
          pinKey(saved.id, 'vm-999'),
        ]),
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'seed-1',
              label: 'Heimdall',
              url: 'https://heimdall.lan',
              icon: 'heimdall',
            ).toMap(),
          ),
          jsonEncode(
            ServiceLink(
              id: 'seed-2',
              label: 'Media',
              url: 'http://media.lan:8096',
            ).toMap(),
          ),
        ]),
      });
      await tester.pumpWidget(
        _harness(
          store,
          inventory: inventoryFixture(saved.id),
          icons: FakeIconStore(seed: {'heimdall': iconPngBytes}),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Pinned guests'), findsOneWidget);
      expect(find.text('alpha · VM 100 on pve1'), findsOneWidget);
      expect(
        find.text(
          'A pinned VM or LXC is not visible in the current inventory. It may '
          'have been removed or its permissions changed.',
        ),
        findsOneWidget,
      );

      // Pinned rows keep the brief row's geometry: the pin sits on the text's
      // line and starts it 30px in (icon 20 + gap 10), and the trailing action
      // centers on the row's text.
      final pinnedRect = tester.getRect(find.text('alpha · VM 100 on pve1'));
      final pinIcon = tester.getRect(find.byIcon(Icons.push_pin).first);
      expect(
        (pinIcon.center.dy - pinnedRect.center.dy).abs(),
        lessThan(1.5),
        reason: 'the pin icon must sit on the pinned row text line',
      );
      expect((pinIcon.left + 30 - pinnedRect.left).abs(), lessThan(0.5));
      final pinOpen = tester.getRect(find.text('Open').first);
      expect(
        (pinOpen.center.dy - pinnedRect.center.dy).abs(),
        lessThan(1.5),
        reason: 'the trailing action must center on the pinned row text',
      );

      // Services are launcher tiles: artwork (or a monogram) and a name, so
      // more of them fit. No address, no per-tile actions, no add tile.
      expect(find.text('Your services'), findsOneWidget);
      expect(find.text('Heimdall'), findsOneWidget);
      expect(find.text('Media'), findsOneWidget);
      expect(find.text('heimdall.lan'), findsNothing);
      expect(find.text('media.lan:8096'), findsNothing);
      expect(find.byTooltip('Remove Heimdall'), findsNothing);
      expect(find.byKey(const Key('service-link-add')), findsNothing);
      // The stored icon is drawn; the link without one falls back to its
      // first letter.
      expect(find.byType(Image), findsOneWidget);
      expect(find.text('M'), findsOneWidget);
      final nameRect = tester.getRect(find.text('Heimdall'));
      final badge = tester.getRect(find.byType(Image));
      expect(
        badge.bottom,
        lessThanOrEqualTo(nameRect.top),
        reason: 'the icon sits above the name',
      );
      expect(
        (badge.center.dx - nameRect.center.dx).abs(),
        lessThan(1.5),
        reason: 'icon and name share the tile centre',
      );
      // The service grid sits closer than the metric grid: the space to the
      // right of each tile is halved (16 → 8).
      final heimdallTile = tester.getRect(
        find.byKey(const Key('service-tile-seed-1')),
      );
      final mediaTile = tester.getRect(
        find.byKey(const Key('service-tile-seed-2')),
      );
      expect(
        (mediaTile.left - heimdallTile.right - 8).abs(),
        lessThan(0.5),
        reason: 'service tiles keep the halved right-hand gap',
      );
      // Managing lives behind the panel's pencil.
      expect(find.byKey(const Key('service-links-edit')), findsOneWidget);
      expect(find.byTooltip('Edit services'), findsOneWidget);
      // Services sit above the pinned section (2026-10-05 user request).
      expect(
        tester.getRect(find.text('Your services')).top,
        lessThan(tester.getRect(find.text('Pinned guests')).top),
        reason: 'the services panel sits above the pinned guests section',
      );
    });

    testWidgets('the panel pencil opens the manage page and adds a service', (
      tester,
    ) async {
      final store = MemoryPrefStore();
      final icons = FakeIconStore();
      await tester.pumpWidget(_harness(store, icons: icons));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('service-links-edit')));
      await tester.pumpAndSettle();
      expect(find.text('Your services.'), findsOneWidget);
      expect(find.textContaining('No services yet'), findsOneWidget);

      await tester.tap(find.byKey(const Key('service-links-add')));
      await tester.pumpAndSettle();
      // Adding has nothing to delete.
      expect(find.byKey(const Key('service-link-delete')), findsNothing);

      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Jellyfin',
      );
      await tester.pumpAndSettle();
      await tester.enterText(
        find.byKey(const Key('service-link-port')),
        '8096',
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('service-link-error')), findsNothing);
      expect(find.text('Jellyfin'), findsOneWidget);
      expect(find.text('jellyfin.example:8096'), findsOneWidget);
      final entries = _storedLinks(store);
      expect(entries, hasLength(1));
      expect(entries.single['label'], 'Jellyfin');
    });

    testWidgets('editing resumes the same form, and only there can delete', (
      tester,
    ) async {
      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'seed-1',
              label: 'Heimdall',
              url: 'https://heimdall.lan:8443',
              icon: 'heimdall',
            ).toMap(),
          ),
          jsonEncode(
            ServiceLink(
              id: 'seed-2',
              label: 'Media',
              url: 'http://media.lan:8096',
            ).toMap(),
          ),
        ]),
      });
      await tester.pumpWidget(
        _harness(store, icons: FakeIconStore(seed: {'heimdall': iconPngBytes})),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-links-edit')));
      await tester.pumpAndSettle();

      await tester.tap(find.byTooltip('Edit Heimdall'));
      await tester.pumpAndSettle();
      expect(find.text('Edit service'), findsOneWidget);
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-name')))
            .controller!
            .text,
        'Heimdall',
      );
      expect(find.text('8443'), findsOneWidget);
      expect(
        tester.widget<Text>(find.byKey(const Key('service-link-preview'))).data,
        'https://heimdall.lan:8443',
      );
      // The stored icon is adopted, and deleting is offered here.
      expect(
        tester
            .widget<Text>(find.byKey(const Key('service-link-icon-name')))
            .data,
        'Heimdall',
      );
      expect(find.byKey(const Key('service-link-delete')), findsOneWidget);

      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Heimdall dashboard',
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();
      expect(find.text('Heimdall dashboard'), findsOneWidget);
      final entries = _storedLinks(store);
      expect(entries, hasLength(2));
      // Editing keeps the stored id and position.
      expect(entries.first['id'], 'seed-1');
      expect(entries.first['label'], 'Heimdall dashboard');
      expect(entries.first['icon'], 'heimdall');
      expect(entries.last['id'], 'seed-2');

      await tester.tap(find.byTooltip('Edit Heimdall dashboard'));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-link-delete')));
      await tester.pumpAndSettle();
      expect(find.text('Heimdall dashboard'), findsNothing);
      expect(find.text('Media'), findsOneWidget);
      expect(_storedLinks(store).single['id'], 'seed-2');
    });

    testWidgets('dragging a handle reorders the services and persists', (
      tester,
    ) async {
      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'seed-1',
              label: 'Heimdall',
              url: 'https://heimdall.lan',
            ).toMap(),
          ),
          jsonEncode(
            ServiceLink(
              id: 'seed-2',
              label: 'Media',
              url: 'http://media.lan:8096',
            ).toMap(),
          ),
        ]),
      });
      await tester.pumpWidget(_harness(store));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-links-edit')));
      await tester.pumpAndSettle();

      final handles = find.byIcon(Icons.drag_handle);
      expect(handles, findsNWidgets(2));
      // A real drag: the reorder follows the pointer, so it has to move in
      // steps the way a finger does.
      final drag = await tester.startGesture(tester.getCenter(handles.first));
      await tester.pump(const Duration(milliseconds: 100));
      for (var step = 0; step < 6; step++) {
        await drag.moveBy(const Offset(0, 26));
        await tester.pump(const Duration(milliseconds: 20));
      }
      await drag.up();
      await tester.pumpAndSettle();

      expect(_storedLinks(store).map((entry) => entry['label']), [
        'Media',
        'Heimdall',
      ]);
      // Home follows the stored order.
      GoRouter.of(tester.element(find.text('Your services.'))).pop();
      await tester.pumpAndSettle();
      final media = tester.getRect(
        find.byKey(const Key('service-tile-seed-2')),
      );
      final heimdall = tester.getRect(
        find.byKey(const Key('service-tile-seed-1')),
      );
      final sameRow = (media.top - heimdall.top).abs() < 1;
      expect(
        media.top < heimdall.top - 1 || (sameRow && media.left < heimdall.left),
        isTrue,
        reason: 'Media must now read before Heimdall on Home',
      );
    });

    testWidgets('tapping a service tile opens exactly the stored URL', (
      tester,
    ) async {
      final launched = <MethodCall>[];
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        const MethodChannel('plugins.flutter.io/url_launcher'),
        (call) async {
          launched.add(call);
          return true;
        },
      );
      addTearDown(
        () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
          const MethodChannel('plugins.flutter.io/url_launcher'),
          null,
        ),
      );
      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'seed-1',
              label: 'Heimdall',
              url: 'https://heimdall.lan/dashboard',
            ).toMap(),
          ),
        ]),
      });
      await tester.pumpWidget(_harness(store));
      await tester.pumpAndSettle();

      await tester.tap(find.text('Heimdall'));
      await tester.pumpAndSettle();
      expect(launched, hasLength(1));
      expect(
        launched.single.arguments['url'],
        'https://heimdall.lan/dashboard',
      );
    });

    testWidgets('the add dialog starts from the connection and matches icons', (
      tester,
    ) async {
      final store = MemoryPrefStore();
      final icons = FakeIconStore();
      await tester.pumpWidget(_harness(store, icons: icons));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('service-links-edit')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-links-add')));
      await tester.pumpAndSettle();

      // The address is already the active connection's and keeps its port,
      // while the port box itself starts empty for the service's own port.
      expect(find.text('primary.example'), findsOneWidget);
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-port')))
            .controller!
            .text,
        isEmpty,
      );
      expect(
        tester.widget<Text>(find.byKey(const Key('service-link-preview'))).data,
        'https://primary.example:8006',
      );

      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Jellyfin',
      );
      await tester.pumpAndSettle();
      // The exact name match is fetched once, from the pinned revision.
      expect(
        tester
            .widget<Text>(find.byKey(const Key('service-link-icon-name')))
            .data,
        'Jellyfin',
      );
      expect(icons.downloads, [('jellyfin', iconCatalogRef)]);
      expect(find.textContaining('icon ready'), findsOneWidget);
      // The name has taken the connection host's first word, and the address
      // still opens with the connection's port while the box stays empty.
      expect(
        tester
            .widget<TextField>(find.byKey(const Key('service-link-url')))
            .controller!
            .text,
        'jellyfin.example',
      );
      expect(
        tester.widget<Text>(find.byKey(const Key('service-link-preview'))).data,
        'https://jellyfin.example:8006',
      );

      await tester.enterText(
        find.byKey(const Key('service-link-port')),
        '8096',
      );
      await tester.pumpAndSettle();
      expect(
        tester.widget<Text>(find.byKey(const Key('service-link-preview'))).data,
        'https://jellyfin.example:8096',
      );

      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('service-link-error')), findsNothing);
      expect(find.text('Jellyfin'), findsOneWidget);
      expect(find.text('jellyfin.example:8096'), findsOneWidget);
      final payload =
          jsonDecode(store.values[linksPrefKey(saved.id)]!)
              as Map<String, Object?>;
      final entries = [
        for (final value in payload['values']! as List)
          jsonDecode(value as String) as Map<String, Object?>,
      ];
      expect(entries, hasLength(1));
      expect(entries.single['icon'], 'jellyfin');
      expect(entries.single['url'], 'https://jellyfin.example:8096');
    });

    testWidgets('the address follows the name until it is edited by hand', (
      tester,
    ) async {
      final store = MemoryPrefStore();
      await tester.pumpWidget(_harness(store));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('service-links-edit')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-links-add')));
      await tester.pumpAndSettle();

      final url = find.byKey(const Key('service-link-url'));
      final preview = find.byKey(const Key('service-link-preview'));
      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Home Assistant',
      );
      await tester.pumpAndSettle();
      // A multi-word name becomes one DNS label rather than an invalid host.
      expect(
        tester.widget<TextField>(url).controller!.text,
        'home-assistant.example',
      );
      expect(
        tester.widget<Text>(preview).data,
        'https://home-assistant.example:8006',
      );

      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Plex',
      );
      await tester.pumpAndSettle();
      expect(tester.widget<TextField>(url).controller!.text, 'plex.example');

      // The user's own edit ends the following: from here the address is
      // theirs and later name edits leave it alone.
      await tester.enterText(url, 'media.lan');
      await tester.pumpAndSettle();
      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Jellyfin',
      );
      await tester.pumpAndSettle();
      expect(tester.widget<TextField>(url).controller!.text, 'media.lan');
      expect(tester.widget<Text>(preview).data, 'https://media.lan:8006');
    });

    testWidgets('the add dialog validates before saving', (tester) async {
      final store = MemoryPrefStore();
      await tester.pumpWidget(_harness(store));
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('service-links-edit')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('service-links-add')));
      await tester.pumpAndSettle();
      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Jellyfin',
      );
      await tester.enterText(
        find.byKey(const Key('service-link-url')),
        'http://localhost:8096',
      );
      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('service-link-error')), findsOneWidget);
      // The dialog stays open, holding the user's input for a fix.
      expect(find.byKey(const Key('service-link-name')), findsOneWidget);
      expect(store.values[linksPrefKey(saved.id)], isNull);

      await tester.enterText(
        find.byKey(const Key('service-link-url')),
        'http://media.lan:8096',
      );
      await tester.tap(find.byKey(const Key('service-link-submit')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('service-link-error')), findsNothing);
      expect(find.text('Jellyfin'), findsOneWidget);
      expect(find.text('media.lan:8096'), findsOneWidget);
    });

    testWidgets('the section and its add dialog hold up at 200% text', (
      tester,
    ) async {
      tester.view.physicalSize = const Size(320, 900);
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);

      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'seed-1',
              label: 'Heimdall',
              url: 'https://heimdall.lan',
            ).toMap(),
          ),
        ]),
      });
      await tester.pumpWidget(_harness(store));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);

      final edit = find.byKey(const Key('service-links-edit'));
      await tester.ensureVisible(edit);
      await tester.pumpAndSettle();
      await tester.tap(edit);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final add = find.byKey(const Key('service-links-add'));
      await tester.ensureVisible(add);
      await tester.pumpAndSettle();
      await tester.tap(add);
      await tester.pumpAndSettle();
      await tester.enterText(
        find.byKey(const Key('service-link-name')),
        'Home Assistant',
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
    });

    testWidgets('unpin removes the row and keeps the section honest', (
      tester,
    ) async {
      final store = MemoryPrefStore({
        pinPrefKey(saved.id): listPayload([
          pinKey(saved.id, 'vm-100'),
          pinKey(saved.id, 'vm-999'),
        ]),
      });
      await tester.pumpWidget(
        _harness(store, inventory: inventoryFixture(saved.id)),
      );
      await tester.pumpAndSettle();

      final unpin = find.byTooltip('Unpin alpha');
      await tester.ensureVisible(unpin);
      await tester.pumpAndSettle();
      await tester.tap(unpin);
      await tester.pumpAndSettle();
      expect(find.text('alpha · VM 100 on pve1'), findsNothing);
      expect(
        find.textContaining('not visible in the current inventory'),
        findsOneWidget,
      );
      expect(
        store.values[pinPrefKey(saved.id)],
        listPayload([pinKey(saved.id, 'vm-999')]),
      );
    });
  });

  group('lab brief row alignment', () {
    testWidgets(
      'the icon centers with the headline and all text shares one left edge',
      (tester) async {
        await tester.pumpWidget(
          _harness(MemoryPrefStore(), inventory: inventoryFixture(saved.id)),
        );
        await tester.pumpAndSettle();

        final headline = find.text(
          'All visible nodes online, no flagged guests',
        );
        final icon = find.byIcon(Icons.flag_outlined);
        final detail = find.text(
          '1 running · 1 stopped · from the latest read',
        );
        expect(headline, findsOneWidget);
        expect(icon, findsOneWidget);
        expect(detail, findsOneWidget);

        final headlineRect = tester.getRect(headline);
        final iconRect = tester.getRect(icon);
        final detailRect = tester.getRect(detail);
        expect(
          (iconRect.center.dy - headlineRect.center.dy).abs(),
          lessThan(1.5),
          reason: 'the leading icon must sit on the headline line',
        );
        expect(
          (detailRect.left - headlineRect.left).abs(),
          lessThan(0.5),
          reason: 'detail text must start at the headline left edge',
        );

        // The attention and journal rows both link to their evidence.
        final seeDetails = find.text('See details');
        expect(seeDetails, findsNWidgets(2));
        final buttonRect = tester.getRect(seeDetails.first);
        expect(
          (buttonRect.left - headlineRect.left).abs(),
          lessThan(0.5),
          reason: 'the action label must start at the headline left edge',
        );
      },
    );

    testWidgets(
      'the help glyph carries the row ink, not an invisible default',
      (tester) async {
        await tester.pumpWidget(
          _harness(MemoryPrefStore(), inventory: inventoryFixture(saved.id)),
        );
        await tester.pumpAndSettle();
        final glyph = find.byIcon(Icons.help_outline).first;
        final scheme = Theme.of(tester.element(glyph)).colorScheme;
        expect(tester.widget<Icon>(glyph).color, scheme.onSurfaceVariant);
      },
    );
  });

  group('rack home style', () {
    testWidgets('renders Home sections as bands instead of bento tiles', (
      tester,
    ) async {
      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'rack-1',
              label: 'Home Assistant',
              url: 'https://home.lan:8123',
            ).toMap(),
          ),
        ]),
        pinPrefKey(saved.id): listPayload([pinKey(saved.id, 'vm-100')]),
      });
      await tester.pumpWidget(
        _harness(
          store,
          inventory: inventoryFixture(saved.id),
          style: HomeStyle.rack,
        ),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.byType(BentoGrid), findsNothing);
      expect(find.byType(BentoTile), findsNothing);
      expect(find.byType(RackBand), findsWidgets);
      expect(find.byType(RackRow), findsWidgets);
      expect(find.byType(RackLed), findsWidgets);
      expect(find.text('YOUR SERVICES'), findsOneWidget);
      expect(find.text('home.lan:8123'), findsOneWidget);
      expect(find.byKey(const Key('service-tile-rack-1')), findsOneWidget);
    });

    testWidgets('holds at 360px and 200 percent text', (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(360, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      });
      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          for (var i = 0; i < 5; i++)
            jsonEncode(
              ServiceLink(
                id: 'rack-$i',
                label: 'Service $i',
                url: 'https://service-$i.lan:8080',
              ).toMap(),
            ),
        ]),
        pinPrefKey(saved.id): listPayload([pinKey(saved.id, 'vm-100')]),
      });
      await tester.pumpWidget(
        _harness(
          store,
          inventory: inventoryFixture(saved.id),
          style: HomeStyle.rack,
        ),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.byKey(const Key('service-tile-rack-0')), findsOneWidget);
    });
  });

  group('rack home composition', () {
    testWidgets('renders the guest rail, vitals and the same sections', (
      tester,
    ) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 1600);
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });
      final store = MemoryPrefStore({
        linksPrefKey(saved.id): listPayload([
          jsonEncode(
            ServiceLink(
              id: 'rack-1',
              label: 'Home Assistant',
              url: 'https://home.lan:8123',
            ).toMap(),
          ),
        ]),
      });
      await tester.pumpWidget(_rackHarness(store, inventoryFixture(saved.id)));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.text('LOAD'), findsOneWidget);
      expect(find.text('MEMORY'), findsOneWidget);
      expect(find.text('GUESTS'), findsWidgets);
      expect(find.text('alpha'), findsOneWidget);
      expect(find.text('beta'), findsOneWidget);
      expect(find.text('STORAGE'), findsWidgets);
      expect(find.text('YOUR SERVICES'), findsOneWidget);
      expect(find.text(':8123'), findsOneWidget);

      // Wide Rack drops the page heading: the rail card already names the
      // server, so its facts become one caption spanning the page, with the
      // guest rail and the vitals band starting beneath it.
      expect(find.byKey(const Key('service-canvas-heading')), findsNothing);
      expect(find.byKey(const Key('rack-status-line')), findsOneWidget);
      expect(find.textContaining('READ '), findsOneWidget);
      final caption = tester.getTopLeft(
        find.byKey(const Key('rack-status-line')),
      );
      final rail = tester.getTopLeft(find.text('GUESTS').first);
      expect(caption.dx, lessThan(rail.dx));
      expect(caption.dy, lessThan(rail.dy));
    });

    testWidgets('fits a phone at 200 percent text', (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(360, 900);
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      });
      await tester.pumpWidget(
        _rackHarness(MemoryPrefStore(), inventoryFixture(saved.id)),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.text('alpha'), findsOneWidget);
      expect(find.text('LOAD'), findsOneWidget);
      // Narrow layouts keep the full heading; the rail card is out of sight.
      expect(find.byKey(const Key('service-canvas-heading')), findsOneWidget);
    });
  });
}

Widget _rackHarness(MemoryPrefStore store, LiveInventory inventory) =>
    ProviderScope(
      overrides: [
        companionPrefProvider.overrideWithValue(store),
        liveConnectionProvider.overrideWith(
          () => FixedConnection(
            LiveConnectionState(saved: saved, phase: LivePhase.connected),
          ),
        ),
        ..._iconOverrides(FakeIconStore()),
        liveInventoryProvider.overrideWith(
          () => FixedInventory(
            LiveInventoryState(snapshot: inventory, fresh: true),
          ),
        ),
        backupObserverProvider.overrideWith(
          () => FixedBackup(BackupObserverState(connectionId: saved.id)),
        ),
        nodeJournalProvider.overrideWith(
          () => FixedJournal(JournalState(connectionId: saved.id)),
        ),
      ],
      child: MaterialApp(
        home: HomeStyleScope(
          style: HomeStyle.rack,
          child: Scaffold(
            body: SingleChildScrollView(child: RackHome(data: inventory)),
          ),
        ),
      ),
    );

ProviderContainer _linksContainer(
  MemoryPrefStore store, {
  FakeIconStore? icons,
}) {
  final container = ProviderContainer(
    overrides: [
      companionPrefProvider.overrideWithValue(store),
      liveConnectionProvider.overrideWith(
        () => FixedConnection(
          LiveConnectionState(saved: saved, phase: LivePhase.connected),
        ),
      ),
      ..._iconOverrides(icons ?? FakeIconStore()),
    ],
  );
  container.read(serviceLinksProvider);
  return container;
}

List<Override> _iconOverrides(FakeIconStore icons) => [
  serviceIconCatalogProvider.overrideWithValue(() async => iconCatalogJson),
  serviceIconStoreProvider.overrideWithValue(icons),
];

Widget _harness(
  MemoryPrefStore store, {
  LiveInventory? inventory,
  FakeIconStore? icons,
  HomeStyle style = HomeStyle.bento,
}) {
  return ProviderScope(
    overrides: [
      companionPrefProvider.overrideWithValue(store),
      liveConnectionProvider.overrideWith(
        () => FixedConnection(
          LiveConnectionState(saved: saved, phase: LivePhase.connected),
        ),
      ),
      ..._iconOverrides(icons ?? FakeIconStore()),
      liveInventoryProvider.overrideWith(
        () => FixedInventory(
          LiveInventoryState(snapshot: inventory, fresh: inventory != null),
        ),
      ),
      backupObserverProvider.overrideWith(
        () => FixedBackup(BackupObserverState(connectionId: saved.id)),
      ),
      nodeJournalProvider.overrideWith(
        () => FixedJournal(JournalState(connectionId: saved.id)),
      ),
    ],
    child: HomeStyleScope(
      style: style,
      child: MaterialApp.router(
        routerConfig: GoRouter(
          initialLocation: '/home',
          routes: [
            GoRoute(
              path: '/home',
              builder: (context, state) => const Scaffold(
                body: SingleChildScrollView(child: LabBriefPanel()),
              ),
              routes: [
                GoRoute(
                  path: 'services',
                  builder: (context, state) => const Scaffold(
                    body: SingleChildScrollView(child: ServiceLinksPage()),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    ),
  );
}
