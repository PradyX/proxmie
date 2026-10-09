import 'dart:io';
import 'dart:async';
import 'dart:convert';
import 'package:dio/dio.dart';
import '../domain/service_discovery.dart';
import 'service_probe.dart';

List<String> guestAddresses(Object? data) {
  final rows = data is Map ? data['result'] : data;
  if (rows is! List || rows.length > 128) return const [];
  final addresses = <String>{};
  void add(Object? value) {
    if (value is! String || value.length > 128 || value.contains('%')) return;
    final ip = InternetAddress.tryParse(value.split('/').first);
    if (ip == null || ip.isLoopback || ip.isLinkLocal || ip.isMulticast) return;
    final bytes = ip.rawAddress;
    if (bytes.every((b) => b == 0)) return;
    if (ip.type == InternetAddressType.IPv4 &&
        (bytes.first == 0 || bytes.first >= 224)) {
      return;
    }
    if (ip.type == InternetAddressType.IPv6 &&
        bytes.take(10).every((b) => b == 0) &&
        bytes[10] == 255 &&
        bytes[11] == 255) {
      return;
    }
    addresses.add(ip.address);
  }

  for (final row in rows) {
    if (row is! Map || row['name'] == 'lo') continue;
    add(row['inet']);
    add(row['inet6']);
    final ips = row['ip-addresses'];
    if (ips is List && ips.length <= 128) {
      for (final ip in ips) {
        if (ip is Map) add(ip['ip-address']);
      }
    }
  }
  final sorted = addresses.toList()
    ..sort(
      (a, b) => a.contains(':') == b.contains(':')
          ? a.compareTo(b)
          : a.contains(':')
          ? 1
          : -1,
    );
  return sorted.take(4).toList();
}

ServiceProbe createServiceProbe() => NativeServiceProbe();

/// Independent credential-free clients: no Proxmox authentication, redirects,
/// cookie sharing or certificate bypass. Only response headers are inspected.
class NativeServiceProbe implements ServiceProbe {
  static const timeout = Duration(seconds: 2);
  @override
  Future<ServiceEndpoint?> probe(
    String host,
    int port,
    CancelToken cancellation,
  ) async {
    if (cancellation.isCancelled) return null;
    final task = await Socket.startConnect(host, port);
    cancellation.whenCancel.then((_) => task.cancel());
    Socket socket;
    try {
      socket = await task.socket.timeout(
        timeout,
        onTimeout: () {
          task.cancel();
          throw const SocketException('Timed out');
        },
      );
    } catch (_) {
      return null;
    }
    socket.destroy();
    final schemes = {443, 8443, 9443, 8920}.contains(port)
        ? ['https', 'http']
        : ['http', 'https'];
    var certificateRejected = false;
    for (final scheme in schemes) {
      if (cancellation.isCancelled) return null;
      if (scheme == 'http') {
        if (await _http(host, port, cancellation)) {
          return ServiceEndpoint(host, port, 'http');
        }
        continue;
      }
      final client = HttpClient()..connectionTimeout = timeout;
      client.badCertificateCallback = (certificate, peerHost, peerPort) {
        certificateRejected = true;
        return false;
      };
      cancellation.whenCancel.then((_) => client.close(force: true));
      try {
        final uri = Uri(scheme: scheme, host: host, port: port, path: '/');
        final request = await client.openUrl('HEAD', uri).timeout(timeout);
        request.followRedirects = false;
        final response = await request.close().timeout(timeout);
        if (response.statusCode >= 100 &&
            response.statusCode <= 599 &&
            !cancellation.isCancelled) {
          return ServiceEndpoint(host, port, scheme);
        }
      } catch (_) {
        // A failed handshake or request does not verify a web endpoint.
      } finally {
        client.close(force: true);
      }
    }
    return !cancellation.isCancelled && certificateRejected
        ? ServiceEndpoint(host, port, 'https', verified: false)
        : null;
  }

  /// A bounded credential-free HEAD on the explicitly selected guest IP.
  /// Raw sockets keep local HTTP detection independent of native HTTP policy;
  /// the authenticated Proxmox transport continues to require pinned HTTPS.
  Future<bool> _http(String host, int port, CancelToken cancellation) async {
    if (cancellation.isCancelled) return false;
    final task = await Socket.startConnect(host, port);
    cancellation.whenCancel.then((_) => task.cancel());
    Socket? socket;
    StreamSubscription<List<int>>? subscription;
    try {
      socket = await task.socket.timeout(
        timeout,
        onTimeout: () {
          task.cancel();
          throw const SocketException('Timed out');
        },
      );
      final connectedSocket = socket;
      cancellation.whenCancel.then((_) => connectedSocket.destroy());
      final result = Completer<bool>();
      final bytes = <int>[];
      subscription = socket.listen(
        (chunk) {
          if (result.isCompleted) return;
          for (final byte in chunk) {
            if (bytes.length >= 8192) {
              result.complete(false);
              return;
            }
            bytes.add(byte);
            if (byte == 10) {
              result.complete(
                RegExp(
                  r'^HTTP/1\.[01] [1-5][0-9]{2}(?: |\r)',
                ).hasMatch(utf8.decode(bytes, allowMalformed: true)),
              );
              return;
            }
          }
        },
        onDone: () {
          if (!result.isCompleted) result.complete(false);
        },
        onError: (Object _) {
          if (!result.isCompleted) result.complete(false);
        },
      );
      final authority = Uri(scheme: 'http', host: host, port: port).authority;
      socket.write(
        'HEAD / HTTP/1.1\r\nHost: $authority\r\nConnection: close\r\n\r\n',
      );
      return await result.future.timeout(timeout, onTimeout: () => false) &&
          !cancellation.isCancelled;
    } catch (_) {
      return false;
    } finally {
      await subscription?.cancel();
      socket?.destroy();
    }
  }
}
