/// A user-correctable hint. It does not establish network reachability or trust.
enum AddressKind { tailscale, local, other }

extension AddressKindLabel on AddressKind {
  String get label => switch (this) {
    AddressKind.tailscale => 'Tailscale',
    AddressKind.local => 'Local network',
    AddressKind.other => 'Other / unsure',
  };
}

class ServerAddress {
  const ServerAddress._(this.uri, this.hint);

  final Uri uri;
  final AddressKind hint;
  String get url => uri.toString();

  static ServerAddress parse(String input) {
    final raw = input.trim();
    if (raw.isEmpty) {
      throw const FormatException('Enter your server address to continue.');
    }
    final value = raw.contains('://') ? raw : 'https://$raw';
    final uri = Uri.tryParse(value);
    if (uri == null || !{'http', 'https'}.contains(uri.scheme)) {
      throw const FormatException('Use an http:// or https:// server address.');
    }
    if (uri.userInfo.isNotEmpty) {
      throw const FormatException(
        'Keep usernames and passwords out of the URL.',
      );
    }
    if (uri.host.isEmpty || RegExp(r'\s').hasMatch(raw)) {
      throw const FormatException('Enter a valid IP address or hostname.');
    }
    if (uri.hasQuery ||
        uri.hasFragment ||
        (uri.path != '' && uri.path != '/')) {
      throw const FormatException(
        'Use the server address without a page path, query, or fragment.',
      );
    }
    if (uri.hasPort && (uri.port < 1 || uri.port > 65535)) {
      throw const FormatException('Use a port between 1 and 65535.');
    }
    final host = uri.host.toLowerCase().replaceAll('[', '').replaceAll(']', '');
    AddressKind hint = AddressKind.other;
    if (host.contains(':')) {
      // Uri's parser validates the full IPv6 syntax, including compressed forms.
      if (host.startsWith('fd7a:115c:a1e0:')) hint = AddressKind.tailscale;
    } else if (RegExp(r'^\d+(\.\d+){3}$').hasMatch(host)) {
      final octets = host.split('.').map(int.parse).toList();
      if (octets.any((part) => part > 255)) {
        throw const FormatException(
          'Each part of an IPv4 address must be 0–255.',
        );
      }
      if (octets[0] == 100 && octets[1] >= 64 && octets[1] <= 127) {
        hint = AddressKind.tailscale;
      } else if (octets[0] == 10 ||
          (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31) ||
          (octets[0] == 192 && octets[1] == 168)) {
        hint = AddressKind.local;
      }
    } else {
      final dnsHost = host.endsWith('.')
          ? host.substring(0, host.length - 1)
          : host;
      final labels = dnsHost.split('.');
      if (dnsHost.length > 253 ||
          labels.any(
            (label) =>
                label.isEmpty ||
                label.length > 63 ||
                !RegExp(r'^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$').hasMatch(label),
          )) {
        throw const FormatException('Enter a valid IP address or hostname.');
      }
      if (dnsHost.endsWith('.ts.net')) hint = AddressKind.tailscale;
    }
    return ServerAddress._(uri.replace(path: ''), hint);
  }
}
