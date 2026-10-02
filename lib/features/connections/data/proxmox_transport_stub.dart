import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import '../domain/live_connection.dart';
import 'proxmox_client.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

ProxmoxTransport createProxmoxTransport() => _UnsupportedTransport();

class _UnsupportedTransport implements ProxmoxTransport {
  @override
  Future<Object?> guestPreflight(
    ServerAddress address,
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async => _unsupported();
  @override
  Future<Object?> guestAction(
    ServerAddress address,
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestAction action,
  ) async => _unsupported();
  @override
  Future<Object?> taskStatus(
    ServerAddress address,
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestOperation operation,
  ) async => _unsupported();
  @override
  Future<Object?> backupTasks(
    ServerAddress address,
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  Never _unsupported() => throw const ConnectionFailure(
    ConnectionProblem.unsupported,
    'Real connections are currently available in the macOS app. You can explore sample mode here.',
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
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<Object?> resources(
    ServerAddress address,
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => _unsupported();
  @override
  Future<Object?> backups(
    ServerAddress address,
    ApiToken token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
  }) async => _unsupported();
}
