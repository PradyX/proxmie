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
  const DiscoveredService(this.guest, this.endpoint, this.label);
  final LiveGuest guest;
  final ServiceEndpoint endpoint;
  final String label;
}
