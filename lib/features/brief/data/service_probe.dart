import 'package:dio/dio.dart';
import '../domain/service_discovery.dart';
export 'service_probe_stub.dart'
    if (dart.library.io) 'service_probe_io.dart'
    show createServiceProbe, guestAddresses;

abstract interface class ServiceProbe {
  Future<ServiceEndpoint?> probe(
    String host,
    int port,
    CancelToken cancellation,
  );
}
