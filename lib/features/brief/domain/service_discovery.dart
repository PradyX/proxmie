import '../../inventory/domain/live_inventory.dart';

class ServiceEndpoint {
  const ServiceEndpoint(
    this.host,
    this.port,
    this.scheme, {
    this.verified = true,
  });
  final String host, scheme;
  final int port;
  final bool verified;
  Uri get uri => Uri(scheme: scheme, host: host, port: port);
}

class DiscoveredService {
  DiscoveredService(this.guest, Iterable<ServiceEndpoint> endpoints, this.label)
    : endpoints = List.unmodifiable(endpoints);
  final LiveGuest guest;
  final List<ServiceEndpoint> endpoints;
  ServiceEndpoint get endpoint => endpoints.first;
  final String label;
}
