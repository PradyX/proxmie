import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import '../domain/live_connection.dart';
import '../domain/second_factor.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

/// A short-lived console proxy request. `terminal` is `termproxy`
/// (LXC terminal or configured VM serial console); `graphical` is
/// `vncproxy` (VM display). Both cost server work and are never cached.
enum ConsoleProxyMode { terminal, graphical }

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
  Future<TicketAuthentication> completeSecondFactor(
    ServerAddress address,
    SecondFactorChallenge challenge,
    SecondFactor factor,
    String code,
    CertificateDetails certificate,
    CancelToken cancellation,
  );
  Future<TicketAuthentication> renew(
    ServerAddress address,
    TicketAuthentication session,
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
  /// A [guestId] adds the server-supported `vmid` filter.
  Future<Object?> backups(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    int? guestId,
  });
  Future<Object?> backupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  );

  Future<Object?> backupNodePermissions(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  });

  /// Bounded node task reads; external tasks stay separate from mutations.
  Future<Object?> nodeBackupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String source,
    required int start,
    required int limit,
    required DateTime since,
    required DateTime until,
  });
  Future<Object?> backupTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  });

  /// Read-only node journal read. Bounded by JournalQuery; missing permission
  /// is surfaced as an honest "not monitored" state, never zero errors.
  Future<Object?> nodeJournal(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String query,
  });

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

  /// Cluster-wide suggested VMID. This is not an atomic reservation: VM and
  /// LXC IDs share one namespace and can race with another client.
  Future<Object?> nextId(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    int? assertId,
  });

  /// Storage content filtered to one category (`vztmpl`, `iso`). Read-only.
  Future<Object?> storageContent(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    required String content,
  });

  /// The physical disks one node reports. Needs an audit permission on the
  /// node, so a denial is surfaced as such rather than as an empty host.
  Future<Object?> nodeDisks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  });

  /// SMART health and attributes for one device path on one node. Read-only,
  /// one disk per request; the server runs its own smartctl.
  Future<Object?> diskSmart(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String disk,
  });

  /// Node network configuration, used to list real bridges/vnets.
  Future<Object?> nodeNetworks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  });

  /// Cluster backup job list/detail and resolved included volumes.
  Future<Object?> clusterBackupJobs(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  );
  Future<Object?> clusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  });
  Future<Object?> clusterBackupIncludedVolumes(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  });

  /// Bounded changed-fields-only update of one existing backup job.
  Future<Object?> updateClusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
    required Map<String, Object?> body,
  });

  /// One guest creation POST. The caller serializes attempts per VMID and
  /// reserves durably before calling; this method never retries.
  Future<Object?> createGuest(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required Map<String, Object?> body,
  });

  /// Status of any node task this connection started, including creation
  /// tasks. The task type vocabulary is validated by the caller's parser.
  Future<Object?> nodeTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  });

  /// One short-lived console proxy request. Not a WebSocket session.
  Future<Object?> consoleProxy(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required int guestId,
    required ConsoleProxyMode mode,
  });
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
    Future<TicketAuthentication> Function(
      SecondFactorChallenge challenge,
      CertificateDetails certificate,
    )?
    onSecondFactor,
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
    var challenged = false;
    try {
      final auth =
          session != null &&
              session.id == credential.id &&
              session.usableAt(DateTime.now())
          ? session
          : credential is ApiToken
          ? credential
          : session is TicketAuthentication &&
                session.id == credential.id &&
                session.canRenewAt(DateTime.now())
          ? await transport.renew(address, session, certificate, cancellation)
          : await _login(
              address,
              credential as PasswordCredential,
              certificate,
              cancellation,
              (challenge, certificate) {
                challenged = true;
                if (onSecondFactor == null) {
                  throw SecondFactorRequired(challenge);
                }
                return onSecondFactor(challenge, certificate);
              },
            );
      final data = await transport.read(
        address,
        auth,
        certificate,
        cancellation,
      );
      return (
        verification: _verification(address, certificate, data),
        authentication: auth,
      );
    } on ConnectionFailure catch (failure) {
      if (challenged && failure.problem == ConnectionProblem.unreachable) {
        // A one-time response may have been consumed. Never restart login on
        // the fallback route after a challenge begins, including later reads.
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'Two-factor sign-in could not finish. Start sign-in again; a submitted recovery key may already have been used.',
        );
      }
      rethrow;
    }
  }

  Future<TicketAuthentication> _login(
    ServerAddress address,
    PasswordCredential credential,
    CertificateDetails certificate,
    CancelToken cancellation,
    Future<TicketAuthentication> Function(
      SecondFactorChallenge,
      CertificateDetails,
    )?
    onSecondFactor,
  ) async {
    try {
      return await transport.login(
        address,
        credential,
        certificate,
        cancellation,
      );
    } on SecondFactorRequired catch (required) {
      if (onSecondFactor == null) rethrow;
      return onSecondFactor(required.challenge, certificate);
    }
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
