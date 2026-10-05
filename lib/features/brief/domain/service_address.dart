// Composing a service address out of the pieces the user sees.
//
// Adding a service should not mean typing a URL: the dialog starts from the
// active connection's address and asks for the port the service listens on.
// The composed address is shown exactly as it will be opened, and the model
// validates it once more before anything is stored.

/// Whether a URI host is something the app will dial: a dotted name or IPv4
/// literal, or an IPv6 literal (Tailscale and local networks use those).
/// A single word like `localhost` or a typo is still rejected.
bool dialableServiceHost(Uri uri) {
  if (uri.host.contains('.')) return true;
  if (!uri.host.contains(':')) return false;
  final probe = Uri.tryParse('http://[${uri.host}]/');
  return probe != null && probe.host == uri.host;
}

/// The three editable pieces of a service address.
class ServiceAddress {
  const ServiceAddress({
    required this.scheme,
    required this.location,
    required this.port,
  });

  /// `http` or `https`.
  final String scheme;

  /// Host, optionally with a path for services behind a reverse proxy.
  /// IPv6 literals keep their brackets.
  final String location;

  /// `''` for the scheme's default port, otherwise 1–65535.
  final String port;

  static const schemes = ['https', 'http'];

  /// Splits a full URL into its pieces. Returns null when the text is not an
  /// http(s) address, so callers can keep what the user typed instead.
  static ServiceAddress? fromUrl(String text) {
    final trimmed = text.trim();
    if (!trimmed.contains('://')) return null;
    final uri = Uri.tryParse(trimmed);
    if (uri == null || !schemes.contains(uri.scheme) || uri.host.isEmpty) {
      return null;
    }
    final host = uri.host.contains(':') ? '[${uri.host}]' : uri.host;
    final path = uri.path == '/' ? '' : uri.path;
    return ServiceAddress(
      scheme: uri.scheme,
      location: '$host$path',
      port: uri.hasPort ? '${uri.port}' : '',
    );
  }

  ServiceAddress copyWith({String? scheme, String? location, String? port}) =>
      ServiceAddress(
        scheme: scheme ?? this.scheme,
        location: location ?? this.location,
        port: port ?? this.port,
      );

  /// The first dot-separated label of a named host (the `proxmox` in
  /// `proxmox.tailnet.ts.net`), or null when the location has none:
  /// a bare name, an IPv4 or IPv6 literal, or an empty string. Only named,
  /// dotted hosts have a word that a service name can stand in for.
  static String? hostPrefix(String location) {
    final authority = _authority(location);
    final dot = authority.indexOf('.');
    if (dot <= 0) return null;
    final first = authority.substring(0, dot);
    if (RegExp(r'^\d+$').hasMatch(first)) return null;
    return first;
  }

  /// [location] with its first host label replaced by [prefix], keeping the
  /// rest of the name and any path: `proxmox.example/web` + `jellyfin` →
  /// `jellyfin.example/web`. Null when there is no label to replace or
  /// [prefix] is empty.
  static String? withHostPrefix(String location, String prefix) {
    if (prefix.isEmpty) return null;
    final current = hostPrefix(location);
    if (current == null) return null;
    final authority = _authority(location);
    return '$prefix${authority.substring(current.length)}'
        '${location.substring(authority.length)}';
  }

  /// The DNS-label form of a typed service name: lowercased, with runs of
  /// anything that is not a letter or digit collapsed to a single hyphen and
  /// the edges trimmed. Null when nothing usable is left.
  static String? hostLabelFromName(String name) {
    final label = name
        .trim()
        .toLowerCase()
        .replaceAll(RegExp(r'[^a-z0-9]+'), '-')
        .replaceAll(RegExp(r'^-+|-+$'), '');
    return label.isEmpty ? null : label;
  }

  static String _authority(String location) {
    final slash = location.indexOf('/');
    return slash == -1 ? location : location.substring(0, slash);
  }

  /// The exact URL this address opens, or null when any piece is not usable.
  String? get url {
    if (!schemes.contains(scheme)) return null;
    final location = this.location.trim();
    if (location.isEmpty ||
        location.contains(' ') ||
        RegExp(r'[\x00-\x1f\x7f]').hasMatch(location)) {
      return null;
    }
    final port = this.port.trim();
    if (port.isNotEmpty) {
      final value = int.tryParse(port);
      if (value == null || value < 1 || value > 65535) return null;
    }
    final slash = location.indexOf('/');
    final authority = slash == -1 ? location : location.substring(0, slash);
    final path = slash == -1 ? '' : location.substring(slash);
    if (authority.isEmpty) return null;
    final url = '$scheme://$authority${port.isEmpty ? '' : ':$port'}$path';
    final uri = Uri.tryParse(url);
    if (uri == null ||
        !schemes.contains(uri.scheme) ||
        uri.host.isEmpty ||
        !dialableServiceHost(uri)) {
      return null;
    }
    return url;
  }
}
