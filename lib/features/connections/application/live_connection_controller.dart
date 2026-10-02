import 'dart:async';
import 'dart:math';
import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import '../data/connection_store.dart';
import '../data/proxmox_client.dart';
import '../data/proxmox_transport.dart';
import '../domain/live_connection.dart';

final liveConnectionsSupportedProvider = Provider<bool>(
  (ref) => !kIsWeb && defaultTargetPlatform == TargetPlatform.macOS,
);
final connectionStoreProvider = Provider<ConnectionStore>(
  (ref) => SecureConnectionStore(),
);
final proxmoxClientProvider = Provider<ProxmoxClient>(
  (ref) => ProxmoxClient(createProxmoxTransport()),
);
final liveConnectionProvider =
    NotifierProvider<LiveConnectionController, LiveConnectionState>(
      LiveConnectionController.new,
    );

class LiveConnectionController extends Notifier<LiveConnectionState> {
  int _generation = 0;
  bool _alive = true;
  bool _committing = false;
  CancelToken? _cancellation;
  ApiToken? _sessionToken;
  Object? _tokenOwner;
  Object _ownerFor(SavedConnection saved) =>
      (saved.id, saved.tokenId, saved.primary.url, saved.primaryFingerprint);
  void _forgetToken() {
    _sessionToken = null;
    _tokenOwner = null;
  }

  void _rememberToken(SavedConnection saved, ApiToken token) {
    _sessionToken = token;
    _tokenOwner = _ownerFor(saved);
  }

  Future<ApiToken> _tokenFor(SavedConnection saved) async =>
      _sessionToken != null && _tokenOwner == _ownerFor(saved)
      ? _sessionToken!
      : await ref.read(connectionStoreProvider).tokenFor(saved);

  Future<ApiToken> tokenForRead(ConnectionVerification verification) =>
      tokenForRequest(verification);

  /// Credentials remain application-owned; widgets and snapshots never contain
  /// them. A stale verification cannot borrow another connection's token.
  Future<ApiToken> tokenForRequest(ConnectionVerification verification) async {
    if (!_alive ||
        !state.connected ||
        !identical(state.verification, verification)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Resource read cancelled.',
      );
    }
    final saved = state.saved!;
    final token = await _tokenFor(saved);
    if (!_alive ||
        !state.connected ||
        !identical(state.verification, verification) ||
        _ownerFor(state.saved!) != _ownerFor(saved)) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Resource read cancelled.',
      );
    }
    _rememberToken(saved, token);
    return token;
  }

  @override
  LiveConnectionState build() {
    ref.onDispose(() {
      _alive = false;
      _forgetToken();
      _generation++;
      _cancellation?.cancel();
    });
    if (ref.read(liveConnectionsSupportedProvider)) {
      unawaited(
        Future.microtask(() async {
          if (_generation == 0 && _alive) await restore();
        }),
      );
    }
    return const LiveConnectionState();
  }

  bool _current(int generation) => _alive && generation == _generation;
  int _begin() {
    _cancellation?.cancel();
    _cancellation = CancelToken();
    return ++_generation;
  }

  ConnectionFailure _safe(Object error) => error is ConnectionFailure
      ? error
      : const ConnectionFailure(
          ConnectionProblem.response,
          'The connection check could not finish. Retry when you’re ready.',
        );
  void pause() {
    if (_committing) return;
    _forgetToken();
    _begin();
    state = LiveConnectionState(
      saved: state.saved,
      phase: LivePhase.disconnected,
    );
  }

  /// A failed authenticated read invalidates the toolbar's connection claim.
  /// The caller must still own this exact verification (old reads cannot win).
  void reportReadFailure(
    ConnectionVerification verification,
    ConnectionFailure failure,
  ) {
    if (_committing ||
        !state.connected ||
        !identical(state.verification, verification)) {
      return;
    }
    _begin();
    if (failure.problem != ConnectionProblem.unreachable) _forgetToken();
    state = LiveConnectionState(
      saved: state.saved,
      phase: LivePhase.failed,
      failure: failure,
    );
  }

  Future<void> restore() async {
    if (_committing) return;
    _forgetToken();
    final generation = _begin();
    state = const LiveConnectionState(phase: LivePhase.restoring);
    try {
      final saved = await ref.read(connectionStoreProvider).load();
      if (!_current(generation)) return;
      state = LiveConnectionState(
        saved: saved,
        phase: saved == null ? LivePhase.idle : LivePhase.disconnected,
      );
      if (saved?.autoConnect == true) await reconnect();
    } catch (error) {
      if (_current(generation)) {
        state = LiveConnectionState(
          phase: LivePhase.failed,
          failure: _safe(error),
        );
      }
    }
  }

  Future<bool> connectAndSave({
    required String name,
    required ServerAddress primary,
    required AddressKind kind,
    ServerAddress? localBackup,
    required ApiToken token,
    String? approvedFingerprint,
  }) async {
    if (_committing) return false;
    _forgetToken();
    if (!ref.read(liveConnectionsSupportedProvider)) {
      state = LiveConnectionState(
        saved: state.saved,
        phase: LivePhase.failed,
        failure: const ConnectionFailure(
          ConnectionProblem.unsupported,
          'Real connections are currently available in the macOS app.',
        ),
      );
      return false;
    }
    final old = state.saved;
    final generation = _begin();
    state = LiveConnectionState(saved: old, phase: LivePhase.connecting);
    try {
      final verification = await ref
          .read(proxmoxClientProvider)
          .verify(
            primary,
            token,
            _cancellation!,
            expectedFingerprint:
                approvedFingerprint ??
                (old?.primary.url == primary.url
                    ? old?.primaryFingerprint
                    : null),
          );
      if (!_current(generation)) return false;
      String? backupFingerprint;
      String? backupNote;
      if (localBackup != null) {
        try {
          final cert = await ref
              .read(proxmoxClientProvider)
              .inspect(
                localBackup,
                _cancellation!,
                expectedFingerprint: verification.certificate.fingerprint,
              );
          if (cert.fingerprint != verification.certificate.fingerprint) {
            throw const ConnectionFailure(
              ConnectionProblem.certificateChanged,
              'Different certificate.',
            );
          }
          backupFingerprint = cert.fingerprint;
        } catch (_) {
          backupNote =
              'Local backup is saved but unverified. Automatic fallback is off until its certificate matches the primary.';
        }
      }
      if (!_current(generation)) return false;
      final random = Random.secure();
      final id =
          old?.id ??
          'server-${List.generate(16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0')).join()}';
      final saved = SavedConnection(
        id: id,
        name: name,
        primary: primary,
        kind: kind,
        tokenId: token.id,
        primaryFingerprint: verification.certificate.fingerprint,
        localBackup: localBackup,
        backupFingerprint: backupFingerprint,
      );
      _committing = true;
      await ref.read(connectionStoreProvider).save(saved, token);
      if (!_current(generation)) return false;
      _rememberToken(saved, token);
      state = LiveConnectionState(
        saved: saved,
        phase: LivePhase.connected,
        verification: verification,
        backupNote: backupNote,
      );
      return true;
    } catch (error) {
      if (_current(generation)) {
        state = LiveConnectionState(
          saved: old,
          phase: LivePhase.failed,
          failure: _safe(error),
        );
      }
      return false;
    } finally {
      if (_current(generation)) _committing = false;
    }
  }

  Future<void> reconnect() async {
    final saved = state.saved;
    if (saved == null || _committing) return;
    final generation = _begin();
    state = LiveConnectionState(saved: saved, phase: LivePhase.connecting);
    try {
      final token = await _tokenFor(saved);
      if (!_current(generation)) return;
      ConnectionVerification result;
      try {
        result = await ref
            .read(proxmoxClientProvider)
            .verify(
              saved.primary,
              token,
              _cancellation!,
              expectedFingerprint: saved.primaryFingerprint,
            );
      } on ConnectionFailure catch (error) {
        if (error.problem != ConnectionProblem.unreachable ||
            !saved.backupVerified ||
            !_current(generation)) {
          rethrow;
        }
        state = LiveConnectionState(
          saved: saved,
          phase: LivePhase.connecting,
          backupNote:
              'The primary address isn’t responding. Trying your verified local backup…',
        );
        try {
          result = await ref
              .read(proxmoxClientProvider)
              .verify(
                saved.localBackup!,
                token,
                _cancellation!,
                expectedFingerprint: saved.backupFingerprint,
              );
        } on ConnectionFailure catch (backupError) {
          if (backupError.problem == ConnectionProblem.unreachable) {
            throw const ConnectionFailure(
              ConnectionProblem.unreachable,
              'Neither your primary address nor your verified local backup is reachable. Check your network and server, then retry.',
            );
          }
          rethrow;
        }
      }
      if (!_current(generation)) return;
      final updated = saved.copyWith(autoConnect: true);
      _committing = true;
      await ref.read(connectionStoreProvider).saveMetadata(updated);
      if (_current(generation)) {
        _rememberToken(updated, token);
        state = LiveConnectionState(
          saved: updated,
          phase: LivePhase.connected,
          verification: result,
          backupNote: saved.localBackup != null && !saved.backupVerified
              ? 'Local backup is unverified. Automatic fallback is off.'
              : null,
        );
      }
    } catch (error) {
      if (_current(generation)) {
        if (error is ConnectionFailure &&
            error.problem != ConnectionProblem.unreachable) {
          _forgetToken();
        }
        state = LiveConnectionState(
          saved: saved,
          phase: LivePhase.failed,
          failure: _safe(error),
        );
      }
    } finally {
      if (_current(generation)) _committing = false;
    }
  }

  Future<void> verifyBackup() async {
    final saved = state.saved;
    if (saved == null || saved.localBackup == null || _committing) return;
    final generation = _begin();
    final previous = state.verification;
    state = LiveConnectionState(saved: saved, phase: LivePhase.connecting);
    try {
      final cert = await ref
          .read(proxmoxClientProvider)
          .inspect(
            saved.localBackup!,
            _cancellation!,
            expectedFingerprint: saved.primaryFingerprint,
          );
      if (cert.fingerprint != saved.primaryFingerprint) {
        throw const ConnectionFailure(
          ConnectionProblem.certificateChanged,
          'The backup certificate does not match the primary. No credentials were sent.',
        );
      }
      if (!_current(generation)) return;
      final updated = saved.copyWith(backupFingerprint: cert.fingerprint);
      _committing = true;
      await ref.read(connectionStoreProvider).saveMetadata(updated);
      if (_current(generation)) {
        state = LiveConnectionState(
          saved: updated,
          phase: previous == null
              ? LivePhase.disconnected
              : LivePhase.connected,
          verification: previous,
          backupNote: 'Local backup certificate verified.',
        );
      }
    } catch (error) {
      if (_current(generation)) {
        state = LiveConnectionState(
          saved: saved,
          phase: LivePhase.failed,
          failure: _safe(error),
        );
      }
    } finally {
      if (_current(generation)) _committing = false;
    }
  }

  Future<void> disconnect() async {
    final saved = state.saved;
    if (saved == null || _committing) return;
    _forgetToken();
    final generation = _begin();
    state = LiveConnectionState(saved: saved, phase: LivePhase.disconnected);
    try {
      _committing = true;
      final updated = saved.copyWith(autoConnect: false);
      await ref.read(connectionStoreProvider).saveMetadata(updated);
      if (_current(generation)) {
        state = LiveConnectionState(
          saved: updated,
          phase: LivePhase.disconnected,
        );
      }
    } catch (error) {
      if (_current(generation)) {
        state = LiveConnectionState(
          saved: saved,
          phase: LivePhase.failed,
          failure: _safe(error),
        );
      }
    } finally {
      if (_current(generation)) _committing = false;
    }
  }

  Future<void> remove() async {
    final saved = state.saved;
    if (saved == null || _committing) return;
    _forgetToken();
    final generation = _begin();
    state = LiveConnectionState(saved: saved, phase: LivePhase.disconnected);
    try {
      _committing = true;
      await ref.read(connectionStoreProvider).remove(saved.id);
      if (_current(generation)) state = const LiveConnectionState();
    } catch (error) {
      if (_current(generation)) {
        state = LiveConnectionState(
          saved: saved,
          phase: LivePhase.failed,
          failure: _safe(error),
        );
      }
    } finally {
      if (_current(generation)) _committing = false;
    }
  }
}
