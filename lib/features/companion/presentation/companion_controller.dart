import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../data/demo_companion_repository.dart';
import '../domain/companion_models.dart';
import '../domain/server_address.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';

final companionRepositoryProvider = Provider<CompanionRepository>(
  (ref) => const DemoCompanionRepository(),
);
final companionProvider =
    NotifierProvider<CompanionController, CompanionSession>(
      CompanionController.new,
    );
final inventoryProvider = Provider<DemoInventory?>((ref) {
  final profile = ref.watch(
    companionProvider.select((session) => session.activeProfile),
  );
  return profile == null || !profile.isDemo
      ? null
      : ref.watch(companionRepositoryProvider).inventoryFor(profile.id);
});

class CompanionSession {
  const CompanionSession({
    this.profiles = const [],
    this.activeId,
    this.scenarios = const {},
  });
  final List<ServerProfile> profiles;
  final String? activeId;
  final Map<String, DemoScenario> scenarios;
  ServerProfile? get activeProfile {
    for (final profile in profiles) {
      if (profile.id == activeId) return profile;
    }
    return null;
  }

  DemoScenario get scenario => scenarios[activeId] ?? DemoScenario.connected;
}

/// Session-only metadata for the prototype. Persistence belongs to integration.
class CompanionController extends Notifier<CompanionSession> {
  int _sequence = 0;
  int _generation = 0;
  @override
  CompanionSession build() {
    ref.onDispose(() => _generation++);
    ref.listen(liveConnectionProvider.select((live) => live.saved), (_, saved) {
      final profiles = [
        ...state.profiles.where((p) => p.isDemo),
        if (saved != null) saved.profile,
      ];
      final activeId =
          state.activeId == null || !profiles.any((p) => p.id == state.activeId)
          ? saved?.id ?? (profiles.isEmpty ? null : profiles.first.id)
          : state.activeId;
      state = CompanionSession(
        profiles: List.unmodifiable(profiles),
        activeId: activeId,
        scenarios: state.scenarios,
      );
    });
    final saved = ref.read(liveConnectionProvider).saved;
    return CompanionSession(
      profiles: [if (saved != null) saved.profile],
      activeId: saved?.id,
    );
  }

  void save({
    String? id,
    required String name,
    required ServerAddress primary,
    required AddressKind kind,
    ServerAddress? localBackup,
  }) {
    _generation++;
    final profileId = id ?? 'demo-${++_sequence}';
    final profile = ServerProfile(
      id: profileId,
      name: name,
      primary: primary,
      kind: kind,
      localBackup: localBackup,
    );
    final profiles = [
      ...state.profiles.where((p) => p.id != profileId),
      profile,
    ];
    final scenarios = {...state.scenarios, profileId: DemoScenario.connected};
    state = CompanionSession(
      profiles: List.unmodifiable(profiles),
      activeId: profileId,
      scenarios: Map.unmodifiable(scenarios),
    );
  }

  void openSample() {
    ref.read(liveConnectionProvider.notifier).pause();
    save(
      name: 'Home lab',
      primary: ServerAddress.parse('https://pve.homelab.ts.net:8006'),
      kind: AddressKind.tailscale,
      localBackup: ServerAddress.parse('https://192.168.1.10:8006'),
    );
  }

  void select(String id) {
    if (!state.profiles.any((p) => p.id == id)) return;
    _generation++;
    if (state.profiles.firstWhere((p) => p.id == id).isDemo) {
      ref.read(liveConnectionProvider.notifier).pause();
    }
    state = CompanionSession(
      profiles: state.profiles,
      activeId: id,
      scenarios: state.scenarios,
    );
  }

  void remove(String id) {
    if (state.profiles.any((p) => p.id == id && !p.isDemo)) return;
    _generation++;
    final remaining = state.profiles.where((p) => p.id != id).toList();
    final scenarios = {...state.scenarios}..remove(id);
    state = CompanionSession(
      profiles: List.unmodifiable(remaining),
      activeId: state.activeId == id
          ? (remaining.isEmpty ? null : remaining.first.id)
          : state.activeId,
      scenarios: Map.unmodifiable(scenarios),
    );
  }

  void preview(DemoScenario scenario) {
    _generation++;
    final profile = state.activeProfile;
    if (profile == null || !profile.isDemo) return;
    if ((scenario == DemoScenario.localConnected ||
            scenario == DemoScenario.tryingLocal ||
            scenario == DemoScenario.offline) &&
        profile.localBackup == null) {
      scenario = DemoScenario.primaryUnavailable;
    }
    state = CompanionSession(
      profiles: state.profiles,
      activeId: state.activeId,
      scenarios: Map.unmodifiable({...state.scenarios, profile.id: scenario}),
    );
  }

  Future<void> tryLocalBackup() async {
    final profile = state.activeProfile;
    if (profile == null || profile.localBackup == null) return;
    preview(DemoScenario.tryingLocal);
    final generation = _generation;
    // A preview transition, never a probe of the supplied endpoint.
    await Future<void>.delayed(const Duration(milliseconds: 900));
    if (generation == _generation && state.activeId == profile.id) {
      preview(DemoScenario.localConnected);
    }
  }
}
