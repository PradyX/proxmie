import 'package:dio/dio.dart';
import '../domain/service_discovery.dart';
import 'service_probe.dart';

List<String> guestAddresses(Object? data) => const [];
ServiceProbe createServiceProbe() => _UnsupportedProbe();

class _UnsupportedProbe implements ServiceProbe {
  @override
  Future<ServiceEndpoint?> probe(
    String host,
    int port,
    CancelToken cancellation,
  ) async => null;
}
