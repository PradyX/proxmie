import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../domain/guest_clone.dart';

abstract interface class GuestReuseTransport {
  Future<Object?> inspectClone(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    CloneRequest request,
  );
  Future<Object?> cloneGuest(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    CloneRequest request,
    String description,
  );
  Future<Object?> configureClone(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    Map<String, Object?> body,
  );
}
