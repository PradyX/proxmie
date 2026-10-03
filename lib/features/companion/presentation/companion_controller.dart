import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import '../domain/companion_models.dart';

/// Read-only UI context from the one securely saved server. Connection changes
/// belong to LiveConnectionController; this projection stores no separate state.
final companionProvider =
    NotifierProvider<CompanionController, CompanionSession>(
      CompanionController.new,
    );

class CompanionController extends Notifier<CompanionSession> {
  @override
  CompanionSession build() {
    // Notify resource/operation owners synchronously when secure metadata changes,
    // so removal or replacement cancels pending reads without a deferred frame.
    ref.listen(liveConnectionProvider.select((live) => live.saved), (_, saved) {
      state = CompanionSession(activeProfile: saved?.profile);
    });
    return CompanionSession(
      activeProfile: ref.read(liveConnectionProvider).saved?.profile,
    );
  }
}

class CompanionSession {
  const CompanionSession({this.activeProfile});
  final ServerProfile? activeProfile;
  String? get activeId => activeProfile?.id;
  List<ServerProfile> get profiles => [
    if (activeProfile != null) activeProfile!,
  ];
}
