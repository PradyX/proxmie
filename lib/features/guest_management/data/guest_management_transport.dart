import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/guest_configuration.dart';

abstract interface class GuestManagementTransport {
  Future<Object?> backupDestination(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    String storage,
  );
  Future<Object?> guestSnapshots(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  );
  Future<Object?> configuration(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  );
  Future<Object?> changeGuest(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestChangeKind kind,
    Map<String, Object?> body,
  );
}
