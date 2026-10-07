import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import '../domain/live_connection.dart';
import '../domain/second_factor.dart';
import 'proxmox_client.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

ProxmoxTransport createProxmoxTransport() => _UnsupportedTransport();

class _UnsupportedTransport implements ProxmoxTransport {
  @override
  Future<TicketAuthentication> completeSecondFactor(
    ServerAddress address,
    SecondFactorChallenge challenge,
    SecondFactor factor,
    String code,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<TicketAuthentication> renew(
    ServerAddress address,
    TicketAuthentication session,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<TicketAuthentication> login(
    ServerAddress address,
    PasswordCredential credential,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => throw const ConnectionFailure(
    ConnectionProblem.unsupported,
    'Real connections are available in the Android and macOS apps.',
  );
  @override
  Future<Object?> guestPreflight(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async => _unsupported();
  @override
  Future<Object?> guestAction(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestAction action,
  ) async => _unsupported();
  @override
  Future<Object?> taskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestOperation operation,
  ) async => _unsupported();
  @override
  Future<Object?> backupNodePermissions(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => _unsupported();
  @override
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
  }) async => _unsupported();
  @override
  Future<Object?> backupTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async => _unsupported();
  @override
  Future<Object?> backupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  Never _unsupported() => throw const ConnectionFailure(
    ConnectionProblem.unsupported,
    'Server connections are available in the Android and macOS apps.',
  );
  @override
  Future<CertificateDetails> inspect(
    ServerAddress address,
    CancelToken cancellation, {
    String? expectedFingerprint,
  }) async => _unsupported();
  @override
  Future<Map<String, dynamic>> read(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<Object?> resources(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<Object?> backups(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    int? guestId,
  }) async => _unsupported();
  @override
  Future<Object?> nodeDisks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => _unsupported();
  @override
  Future<Object?> diskSmart(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String disk,
  }) async => _unsupported();
  @override
  Future<Object?> nodeJournal(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String query,
  }) async => _unsupported();
  @override
  Future<Object?> nextId(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    int? assertId,
  }) async => _unsupported();
  @override
  Future<Object?> storageContent(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    required String content,
  }) async => _unsupported();
  @override
  Future<Object?> nodeNetworks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => _unsupported();
  @override
  Future<Object?> clusterBackupJobs(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<Object?> clusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  }) async => _unsupported();
  @override
  Future<Object?> clusterBackupIncludedVolumes(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  }) async => _unsupported();
  @override
  Future<Object?> updateClusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
    required Map<String, Object?> body,
  }) async => _unsupported();
  @override
  Future<Object?> createGuest(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required Map<String, Object?> body,
  }) async => _unsupported();
  @override
  Future<Object?> nodeTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async => _unsupported();
  @override
  Future<Object?> consoleProxy(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required int guestId,
    required ConsoleProxyMode mode,
  }) async => _unsupported();
}
