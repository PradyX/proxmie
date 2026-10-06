import 'dart:async';
import 'dart:typed_data';
import 'package:proxmie/features/connections/domain/live_connection.dart';

abstract interface class ConsoleSocket {
  Stream<Uint8List> get incoming;
  void send(List<int> bytes);
  Future<ConnectionFailure?> get done;
  Future<void> close();
}

abstract interface class ConsoleSocketFactory {
  Future<ConsoleSocket> open({
    required Uri uri,
    required CertificateDetails certificate,
    required Map<String, String> headers,
  });
}

ConsoleSocketFactory createConsoleSocketFactory() =>
    const _UnsupportedConsoleSocketFactory();

class _UnsupportedConsoleSocketFactory implements ConsoleSocketFactory {
  const _UnsupportedConsoleSocketFactory();
  @override
  Future<ConsoleSocket> open({
    required Uri uri,
    required CertificateDetails certificate,
    required Map<String, String> headers,
  }) async => throw const ConnectionFailure(
    ConnectionProblem.unsupported,
    'Consoles are available in the Android and macOS apps.',
  );
}
