import 'dart:async';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../companion/domain/server_address.dart';
import '../../connections/application/live_connection_controller.dart';
import '../../companion/domain/companion_models.dart';
import '../../connections/domain/live_connection.dart';
import '../../inventory/application/live_inventory_controller.dart';
import '../../inventory/domain/live_inventory.dart';
import '../../scripts/application/catalog_controller.dart';
import '../../scripts/data/catalog_parser.dart';
import '../../scripts/domain/script_catalog.dart';
import '../data/guest_network_transport.dart';
import '../data/service_probe.dart';
import '../domain/service_discovery.dart';

final serviceProbeProvider = Provider<ServiceProbe>(
  (ref) => createServiceProbe(),
);
final serviceDiscoveryProvider =
    StateNotifierProvider.autoDispose<
      ServiceDiscoveryController,
      ServiceDiscoveryState
    >((ref) {
      final controller = ServiceDiscoveryController(ref);
      ref.listen(liveConnectionProvider, (previous, next) {
        if (previous?.saved?.id != next.saved?.id ||
            !identical(previous?.verification, next.verification)) {
          controller.cancel(clear: true);
        }
      });
      return controller;
    });

class ServiceDiscoveryState {
  const ServiceDiscoveryState({
    this.busy = false,
    this.checked = 0,
    this.total = 0,
    this.results = const [],
    this.notes = const [],
    this.message,
  });
  final bool busy;
  final int checked, total;
  final List<DiscoveredService> results;
  final List<String> notes;
  final String? message;
}

/// User-started, read-only discovery. Address reads use the verified Proxmox
/// connection; endpoint probes are separate and never receive its credentials.
class ServiceDiscoveryController extends StateNotifier<ServiceDiscoveryState> {
  ServiceDiscoveryController(this.ref) : super(const ServiceDiscoveryState());
  final Ref ref;
  CancelToken? _cancel;
  bool _alive = true;
  Timer? _deadline;
  static const ports = [
    80,
    443,
    81,
    3000,
    3001,
    5000,
    8000,
    8080,
    8081,
    8088,
    8096,
    8123,
    8181,
    8443,
    8920,
    9000,
    9090,
    9091,
    9443,
    19999,
    32400,
    2283,
    2342,
    1337,
    8384,
    8787,
  ];
  static const concurrency = 8;

  void cancel({bool clear = false}) {
    if (!clear && !state.busy) return;
    _cancel?.cancel();
    _deadline?.cancel();
    if (_alive) {
      state = clear
          ? const ServiceDiscoveryState()
          : ServiceDiscoveryState(
              results: state.results,
              notes: state.notes,
              message: 'Discovery stopped. Results are partial.',
            );
    }
  }

  @override
  void dispose() {
    _alive = false;
    _cancel?.cancel();
    _deadline?.cancel();
    super.dispose();
  }

  static CommunityScript? _catalogMatch(
    LiveGuest guest,
    ScriptCatalog? catalog,
  ) {
    final host = guest.name.toLowerCase();
    final matches =
        catalog?.scripts
            .where(
              (s) => [s.slug, s.name.toLowerCase().replaceAll(' ', '-')].any(
                (name) =>
                    name.length >= 3 &&
                    (host == name ||
                        host.startsWith('$name-') ||
                        host.startsWith('${name}_')),
              ),
            )
            .toList() ??
        <CommunityScript>[];
    return matches.length == 1 ? matches.single : null;
  }

  static String suggestedName(LiveGuest guest, ScriptCatalog? catalog) =>
      _catalogMatch(guest, catalog)?.name ?? guest.name;

  static List<int> catalogPortHints(LiveGuest guest, ScriptCatalog? catalog) {
    final description = _catalogMatch(guest, catalog)?.description ?? '';
    final hints = <int>{};
    for (final match in RegExp(
      r'''https?://[^\s<>"']+''',
    ).allMatches(description)) {
      final uri = Uri.tryParse(
        match.group(0)!.replaceAll(RegExp(r'[),.;]+$'), ''),
      );
      if (uri != null && uri.hasPort && uri.port > 0 && uri.port <= 65535) {
        hints.add(uri.port);
      }
    }
    // The catalog only suggests ports; its addresses are never contacted.
    return hints.take(8).toList();
  }

  Future<void> start() async {
    if (state.busy) return;
    final live = ref.read(liveConnectionProvider);
    final verification = live.verification;
    final inventory = ref.read(liveInventoryProvider);
    final transport = ref.read(proxmoxClientProvider).transport;
    if (!live.connected ||
        verification == null ||
        !inventory.fresh ||
        inventory.snapshot?.connectionId != live.saved?.id) {
      state = const ServiceDiscoveryState(
        message:
            'Reconnect and refresh Home before discovering guest services.',
      );
      return;
    }
    if (transport is! GuestNetworkTransport) {
      state = const ServiceDiscoveryState(
        message: 'Guest address discovery is unavailable on this platform.',
      );
      return;
    }
    final guests = inventory.snapshot!.guests
        .where((g) => g.status == GuestStatus.running && !g.template)
        .toList();
    _cancel?.cancel();
    final cancellation = CancelToken();
    _cancel = cancellation;
    bool current() =>
        _alive &&
        !cancellation.isCancelled &&
        identical(_cancel, cancellation) &&
        identical(ref.read(liveConnectionProvider).verification, verification);
    final found = <(String, int, String), DiscoveredService>{};
    var endpointsFound = 0;
    final notes = <String>[];
    void publish({
      int checked = 0,
      int total = 0,
      String? message,
      bool busy = true,
    }) {
      if (current()) {
        state = ServiceDiscoveryState(
          busy: busy,
          checked: checked,
          total: total,
          results: List.unmodifiable(found.values),
          notes: List.unmodifiable(notes),
          message: message,
        );
      }
    }

    publish(message: 'Reading guest IP addresses…', total: guests.length);
    _deadline = Timer(const Duration(minutes: 3), () => cancel());
    try {
      ScriptCatalog? catalog;
      // Read the existing local cache without fetching or altering its age.
      try {
        final raw = await ref.read(catalogStoreProvider).read();
        if (raw != null) catalog = CatalogParser.fromCache(raw);
      } catch (_) {
        /* Catalog labels are optional, never a scan prerequisite. */
      }
      if (!current()) return;
      final authentication = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRequest(verification);
      if (!current()) return;
      final jobs = <(LiveGuest, String, int)>[];
      final targets = <String>{};
      var guestsRead = 0;
      await _pool(guests.length, 4, (index) async {
        if (!current()) return;
        final guest = guests[index];
        try {
          final raw = await (transport as GuestNetworkTransport)
              .guestInterfaces(
                ServerAddress.parse(verification.activeUrl),
                authentication,
                verification.certificate,
                cancellation,
                guest,
              );
          if (!current()) return;
          final ips = guestAddresses(raw);
          if (ips.isEmpty) {
            notes.add(
              '${guest.kind.shortLabel} ${guest.id} · ${guest.name}: no usable IP reported. VMs need a running guest agent.',
            );
          }
          for (final ip in ips) {
            for (final port in {
              ...catalogPortHints(guest, catalog),
              ...ports,
            }) {
              if (jobs.length < 4096 && targets.add('$ip:$port')) {
                jobs.add((guest, ip, port));
              }
            }
          }
        } on ConnectionFailure catch (error) {
          if ({
            ConnectionProblem.authentication,
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
          }.contains(error.problem)) {
            rethrow;
          }
          if (current()) {
            notes.add(
              '${guest.kind.shortLabel} ${guest.id} · ${guest.name}: ${error.message}',
            );
          }
        } catch (_) {
          if (current()) {
            notes.add(
              '${guest.kind.shortLabel} ${guest.id} · ${guest.name}: addresses unavailable; check audit permission and guest-agent availability.',
            );
          }
        }
        publish(
          checked: ++guestsRead,
          total: guests.length,
          message: 'Reading guest IP addresses…',
        );
      });
      if (!current()) return;
      if (jobs.length == 4096) {
        notes.add(
          'The 4,096 endpoint limit was reached; this scan covers only part of the inventory.',
        );
      }
      var checked = 0;
      publish(total: jobs.length, message: 'Checking common web ports…');
      final probe = ref.read(serviceProbeProvider);
      await _pool(jobs.length, concurrency, (index) async {
        if (!current()) return;
        final (guest, host, port) = jobs[index];
        ServiceEndpoint? endpoint;
        try {
          endpoint = await probe.probe(host, port, cancellation);
        } catch (_) {
          /* A nonresponding port is not a server error. */
        }
        if (!current()) return;
        if (endpoint != null && endpointsFound < 512) {
          endpointsFound++;
          final key = (guest.key, endpoint.port, endpoint.scheme);
          final endpoints = [...?found[key]?.endpoints, endpoint]
            ..sort((a, b) {
              if (a.verified != b.verified) return a.verified ? -1 : 1;
              final aIPv6 = a.host.contains(':');
              final bIPv6 = b.host.contains(':');
              if (aIPv6 != bIPv6) return aIPv6 ? 1 : -1;
              return a.host.compareTo(b.host);
            });
          found[key] = DiscoveredService(
            guest,
            endpoints,
            suggestedName(guest, catalog),
          );
        }
        publish(
          checked: ++checked,
          total: jobs.length,
          message: 'Checking common web ports…',
        );
      });
      publish(
        checked: checked,
        total: jobs.length,
        busy: false,
        message: found.isEmpty
            ? 'No web endpoints found on the checked ports. Guest networks must be reachable from this device; custom ports can still be added manually.'
            : 'Choose a result to review its name and address before adding it. Names matched from the Scripts cache are suggestions.',
      );
    } catch (error) {
      publish(
        busy: false,
        message: error is ConnectionFailure
            ? error.message
            : 'Discovery could not finish. Check the connection and try again.',
      );
    } finally {
      if (identical(_cancel, cancellation)) _deadline?.cancel();
    }
  }
}

Future<void> _pool(
  int count,
  int workers,
  Future<void> Function(int) work,
) async {
  var next = 0;
  await Future.wait(
    List.generate(workers, (_) async {
      while (next < count) {
        final index = next++;
        await work(index);
      }
    }),
  );
}
