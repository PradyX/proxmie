import 'package:dio/dio.dart';
import '../../companion/domain/server_address.dart';
import '../../connections/domain/live_connection.dart';
import '../../inventory/domain/live_inventory.dart';

abstract interface class GuestNetworkTransport {
  Future<Object?> guestInterfaces(
    ServerAddress address,
    RequestAuthentication authentication,
    CertificateDetails certificate,
    CancelToken cancellation,
    LiveGuest guest,
  );
}
