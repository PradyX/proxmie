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
import '../domain/second_factor.dart';
import 'headless_mode.dart';

final liveConnectionsSupportedProvider = Provider<bool>(
  (ref) =>
      !kIsWeb &&
      {
        TargetPlatform.macOS,
        TargetPlatform.android,
      }.contains(defaultTargetPlatform),
);
final connectionClockProvider = Provider<DateTime Function()>(
  (ref) => DateTime.now,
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
  RequestAuthentication? _sessionToken;
  ConnectionCredential? _sessionCredential;
  Future<RequestAuthentication>? _renewal;
  Object? _tokenOwner;
  _PendingSecondFactor? _pendingFactor;

  void _clearFactor(ConnectionFailure failure) {
    final pending = _pendingFactor;
    _pendingFactor = null;
    pending?.timer?.cancel();
    if (pending != null && !pending.result.isCompleted) {
      pending.result.completeError(failure);
    }
  }

  Future<TicketAuthentication> _awaitSecondFactor(
    int generation,
    ServerAddress address,
    SecondFactorChallenge challenge,
    CertificateDetails certificate,
  ) {
    if (ref.read(headlessModeProvider)) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Background sign-in requires a second factor. Open the app to complete sign-in, or use an API token for unattended reads.',
      );
    }
    if (!_current(generation) || _cancellation!.isCancelled) throw _cancelled;
    if (!challenge.usableAt(ref.read(connectionClockProvider)())) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'This two-factor prompt has expired. Start sign-in again.',
      );
    }
    final prompt = SecondFactorPrompt(
      username: challenge.username,
      url: address.url,
      factors: challenge.factors,
      expiresAt: challenge.expiresAt,
      hardwareKeyAvailable: challenge.hardwareKeyAvailable,
    );
    final pending = _PendingSecondFactor(
      generation,
      address,
      challenge,
      certificate,
      prompt,
      _cancellation!,
    );
    _pendingFactor = pending;
    state = LiveConnectionState(
      saved: state.saved,
      phase: LivePhase.secondFactor,
      secondFactor: prompt,
      backupNote: state.backupNote,
    );
    pending.timer = Timer(
      challenge.expiresAt.difference(ref.read(connectionClockProvider)()),
      () {
        if (identical(_pendingFactor, pending)) {
          _clearFactor(
            const ConnectionFailure(
              ConnectionProblem.authentication,
              'This two-factor prompt has expired. Start sign-in again.',
            ),
          );
          state = LiveConnectionState(
            saved: state.saved,
            phase: LivePhase.connecting,
          );
        }
      },
    );
    return pending.result.future;
  }

  void cancelSecondFactor(SecondFactorPrompt prompt) {
    if (!identical(_pendingFactor?.prompt, prompt)) return;
    _begin();
    _forgetToken();
    state = LiveConnectionState(
      saved: state.saved,
      phase: LivePhase.disconnected,
    );
  }

  Future<void> submitSecondFactor(
    SecondFactorPrompt prompt,
    SecondFactor factor,
    String code,
  ) async {
    final pending = _pendingFactor;
    if (pending == null ||
        !identical(pending.prompt, prompt) ||
        pending.submitting) {
      return;
    }
    pending.submitting = true;
    state = LiveConnectionState(
      saved: state.saved,
      phase: LivePhase.secondFactor,
      secondFactor: prompt,
      factorSubmitting: true,
      backupNote: state.backupNote,
    );
    try {
      // Validate locally as well as at the transport boundary.
      pending.challenge.responseForm(
        factor,
        code,
        ref.read(connectionClockProvider)(),
      );
      final auth = await ref
          .read(proxmoxClientProvider)
          .transport
          .completeSecondFactor(
            pending.address,
            pending.challenge,
            factor,
            code,
            pending.certificate,
            pending.cancellation,
          );
      if (!identical(_pendingFactor, pending) ||
          !_current(pending.generation)) {
        return;
      }
      if (!pending.challenge.usableAt(ref.read(connectionClockProvider)())) {
        throw const ConnectionFailure(
          ConnectionProblem.authentication,
          'This two-factor prompt has expired. Start sign-in again.',
        );
      }
      _pendingFactor = null;
      pending.timer?.cancel();
      state = LiveConnectionState(
        saved: state.saved,
        phase: LivePhase.connecting,
        backupNote: state.backupNote,
      );
      pending.result.complete(auth);
    } catch (error) {
      if (!identical(_pendingFactor, pending) ||
          !_current(pending.generation)) {
        return;
      }
      final failure = _safe(error);
      if (failure.problem == ConnectionProblem.authentication &&
          pending.challenge.usableAt(ref.read(connectionClockProvider)())) {
        pending.submitting = false;
        state = LiveConnectionState(
          saved: state.saved,
          phase: LivePhase.secondFactor,
          secondFactor: prompt,
          factorError:
              'The code was not accepted. Check it and try again, or cancel sign-in.',
          backupNote: state.backupNote,
        );
      } else {
        // Uncertain responses (including consumed recovery codes) are never retried.
        _clearFactor(failure);
        state = LiveConnectionState(
          saved: state.saved,
          phase: LivePhase.connecting,
        );
      }
    }
  }

  Object _ownerFor(SavedConnection saved) => (
    saved.id,
    saved.authenticationMethod,
    saved.credentialId,
    saved.primary.url,
    saved.primaryFingerprint,
    saved.localBackup?.url,
    saved.backupFingerprint,
  );
  void _forgetToken() {
    _sessionToken = null;
    _sessionCredential = null;
    _tokenOwner = null;
    _renewal = null;
  }

  void _rememberToken(
    SavedConnection saved,
    ConnectionCredential credential,
    RequestAuthentication auth,
  ) {
    _sessionCredential = credential;
    _sessionToken = auth;
    _tokenOwner = _ownerFor(saved);
  }

  Future<ConnectionCredential> _credentialFor(SavedConnection saved) async =>
      _sessionCredential != null && _tokenOwner == _ownerFor(saved)
      ? _sessionCredential!
      : await ref.read(connectionStoreProvider).credentialFor(saved);

  Future<RequestAuthentication> authenticationForRead(
    ConnectionVerification verification,
  ) => authenticationForRequest(verification);

  bool _owns(SavedConnection saved, ConnectionVerification verification) =>
      _alive &&
      state.connected &&
      identical(state.verification, verification) &&
      state.saved != null &&
      _ownerFor(state.saved!) == _ownerFor(saved);

  /// Renew before a request, never after a mutation or an uncertain response.
  /// One login serves concurrent reads; no timers or repeated Keychain access.
  Future<RequestAuthentication> authenticationForRequest(
    ConnectionVerification verification,
  ) async {
    final saved = state.saved;
    if (saved == null || !_owns(saved, verification)) throw _cancelled;
    if (_tokenOwner == _ownerFor(saved) &&
        _sessionToken?.usableAt(ref.read(connectionClockProvider)()) == true) {
      return _sessionToken!;
    }
    if (_renewal != null) return _renewal!;
    final future = _renewAuthentication(saved, verification);
    _renewal = future;
    try {
      return await future;
    } finally {
      if (identical(_renewal, future)) _renewal = null;
    }
  }

  static const _cancelled = ConnectionFailure(
    ConnectionProblem.cancelled,
    'Resource request cancelled.',
  );

  Future<RequestAuthentication> _renewAuthentication(
    SavedConnection saved,
    ConnectionVerification verification,
  ) async {
    try {
      final credential = await _credentialFor(saved);
      if (!_owns(saved, verification)) throw _cancelled;
      final previous = _tokenOwner == _ownerFor(saved) ? _sessionToken : null;
      final transport = ref.read(proxmoxClientProvider).transport;
      final address = ServerAddress.parse(verification.activeUrl);
      final auth = credential is ApiToken
          ? credential
          : previous is TicketAuthentication &&
                previous.canRenewAt(ref.read(connectionClockProvider)())
          ? await transport.renew(
              address,
              previous,
              verification.certificate,
              _cancellation!,
            )
          : await transport.login(
              address,
              credential as PasswordCredential,
              verification.certificate,
              _cancellation!,
            );
      if (!_owns(saved, verification)) throw _cancelled;
      _rememberToken(saved, credential, auth);
      return auth;
    } on SecondFactorRequired {
      const failure = ConnectionFailure(
        ConnectionProblem.authentication,
        'Your account requires two-factor authentication. Reconnect to verify sign-in.',
      );
      reportReadFailure(verification, failure);
      throw failure;
    } on ConnectionFailure catch (failure) {
      if (failure.problem != ConnectionProblem.cancelled) {
        reportReadFailure(verification, failure);
      }
      rethrow;
    }
  }

  @override
  LiveConnectionState build() {
    ref.onDispose(() {
      _alive = false;
      _clearFactor(_cancelled);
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
    _clearFactor(_cancelled);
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
        phase: saved == null
            ? LivePhase.idle
            : saved.autoConnect
            ? LivePhase.restoring
            : LivePhase.disconnected,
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
    required ConnectionCredential credential,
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
          'Real connections are available in the Android and macOS apps.',
        ),
      );
      return false;
    }
    final old = state.saved;
    final generation = _begin();
    state = LiveConnectionState(saved: old, phase: LivePhase.connecting);
    try {
      final connected = await ref
          .read(proxmoxClientProvider)
          .connect(
            primary,
            credential,
            _cancellation!,
            expectedFingerprint:
                approvedFingerprint ??
                (old?.primary.url == primary.url
                    ? old?.primaryFingerprint
                    : null),
            onSecondFactor: (challenge, certificate) =>
                _awaitSecondFactor(generation, primary, challenge, certificate),
          );
      final verification = connected.verification;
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
        tokenId: credential.method == AuthenticationMethod.apiToken
            ? credential.id
            : '',
        authenticationMethod: credential.method,
        username: credential.method == AuthenticationMethod.password
            ? credential.id
            : '',
        primaryFingerprint: verification.certificate.fingerprint,
        localBackup: localBackup,
        backupFingerprint: backupFingerprint,
      );
      _committing = true;
      await ref.read(connectionStoreProvider).save(saved, credential);
      if (!_current(generation)) return false;
      _rememberToken(saved, credential, connected.authentication);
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
      final credential = await _credentialFor(saved);
      if (!_current(generation)) return;
      late ({
        ConnectionVerification verification,
        RequestAuthentication authentication,
      })
      connected;
      try {
        connected = await ref
            .read(proxmoxClientProvider)
            .connect(
              saved.primary,
              credential,
              _cancellation!,
              expectedFingerprint: saved.primaryFingerprint,
              session: _tokenOwner == _ownerFor(saved) ? _sessionToken : null,
              onSecondFactor: (challenge, certificate) => _awaitSecondFactor(
                generation,
                saved.primary,
                challenge,
                certificate,
              ),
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
          connected = await ref
              .read(proxmoxClientProvider)
              .connect(
                saved.localBackup!,
                credential,
                _cancellation!,
                expectedFingerprint: saved.backupFingerprint,
                session: _tokenOwner == _ownerFor(saved) ? _sessionToken : null,
                onSecondFactor: (challenge, certificate) => _awaitSecondFactor(
                  generation,
                  saved.localBackup!,
                  challenge,
                  certificate,
                ),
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
        _rememberToken(updated, credential, connected.authentication);
        state = LiveConnectionState(
          saved: updated,
          phase: LivePhase.connected,
          verification: connected.verification,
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

class _PendingSecondFactor {
  _PendingSecondFactor(
    this.generation,
    this.address,
    this.challenge,
    this.certificate,
    this.prompt,
    this.cancellation,
  );
  final int generation;
  final ServerAddress address;
  final SecondFactorChallenge challenge;
  final CertificateDetails certificate;
  final SecondFactorPrompt prompt;
  final CancelToken cancellation;
  final result = Completer<TicketAuthentication>();
  Timer? timer;
  bool submitting = false;
}
