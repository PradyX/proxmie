import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import '../domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

abstract interface class ProxmoxTransport {
  Future<CertificateDetails> inspect(
    ServerAddress address,
    CancelToken cancellation, {
    String? expectedFingerprint,
  });
  Future<TicketAuthentication> login(
    ServerAddress address,
    PasswordCredential credential,
    CertificateDetails certificate,
    CancelToken cancellation,
  );
  Future<Map<String, dynamic>> read(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  );

  /// Authenticated, read-only inventory. The origin and leaf are already verified.
  Future<Object?> resources(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  );

  /// Backup metadata only; no download, restore, delete or job initiation.
  Future<Object?> backups(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
  });
  Future<Object?> backupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  );

  Future<Object?> guestPreflight(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  );
  Future<Object?> guestAction(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestAction action,
  );
  Future<Object?> taskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestOperation operation,
  );
}

class ProxmoxClient {
  const ProxmoxClient(this.transport);
  final ProxmoxTransport transport;
  Future<CertificateDetails> inspect(
    ServerAddress address,
    CancelToken cancellation, {
    String? expectedFingerprint,
  }) => transport.inspect(
    address,
    cancellation,
    expectedFingerprint: expectedFingerprint,
  );

  Future<
    ({
      ConnectionVerification verification,
      RequestAuthentication authentication,
    })
  >
  connect(
    ServerAddress address,
    ConnectionCredential credential,
    CancelToken cancellation, {
    String? expectedFingerprint,
    RequestAuthentication? session,
  }) async {
    if (address.uri.scheme != 'https') {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Real connections require HTTPS.',
      );
    }
    final certificate = await inspect(
      address,
      cancellation,
      expectedFingerprint: expectedFingerprint,
    );
    final auth =
        session != null &&
            session.id == credential.id &&
            session.usableAt(DateTime.now())
        ? session
        : credential is ApiToken
        ? credential
        : await transport.login(
            address,
            credential as PasswordCredential,
            certificate,
            cancellation,
          );
    final data = await transport.read(address, auth, certificate, cancellation);
    return (
      verification: _verification(address, certificate, data),
      authentication: auth,
    );
  }

  Future<ConnectionVerification> verify(
    ServerAddress address,
    RequestAuthentication token,
    CancelToken cancellation, {
    String? expectedFingerprint,
  }) async {
    if (address.uri.scheme != 'https') {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Use HTTPS before entering real credentials. Include :8006 if your server uses that port.',
      );
    }
    final certificate = await inspect(
      address,
      cancellation,
      expectedFingerprint: expectedFingerprint,
    );
    final data = await transport.read(
      address,
      token,
      certificate,
      cancellation,
    );
    return _verification(address, certificate, data);
  }

  ConnectionVerification _verification(
    ServerAddress address,
    CertificateDetails certificate,
    Map<String, dynamic> data,
  ) {
    try {
      final version = data['version'] as Map;
      final fullVersion = version['version'] as String;
      final release = version['release'] as String;
      if (!RegExp(
            r'^\d+\.\d+(?:\.\d+)?(?:[-+][A-Za-z0-9.]+)?$',
          ).hasMatch(fullVersion) ||
          !RegExp(r'^\d+\.\d+(?:\.\d+)?$').hasMatch(release)) {
        throw const FormatException();
      }
      final raw = data['permissions'] as Map;
      final permissions = <String, Set<String>>{};
      for (final entry in raw.entries) {
        final path = entry.key as String;
        if (!path.startsWith('/')) throw const FormatException();
        final values = entry.value as Map;
        // A zero value means a granted privilege without propagation, not denial.
        for (final value in values.values) {
          if (value != 0 && value != 1 && value != false && value != true) {
            throw const FormatException();
          }
        }
        permissions[path] = Set.unmodifiable(values.keys.cast<String>());
      }
      return ConnectionVerification(
        version: fullVersion,
        release: release,
        permissions: Map.unmodifiable(permissions),
        checkedAt: DateTime.now(),
        activeUrl: address.url,
        certificate: certificate,
      );
    } catch (_) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'This address did not return the expected Proxmox VE information. Check the server and any reverse proxy.',
      );
    }
  }
}
