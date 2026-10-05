import 'package:dio/dio.dart';

import '../domain/observer_models.dart';

enum ObserverFailureKind {
  unreachable,
  unauthorized,
  notFound,
  http,
  malformed,
}

/// A read failure with a kind the UI can phrase honestly. Never carries the
/// token, and never guesses at a cause beyond what the answer showed.
class ObserverFailure implements Exception {
  const ObserverFailure(this.kind, this.detail);

  final ObserverFailureKind kind;
  final String detail;

  String get userMessage => switch (kind) {
    ObserverFailureKind.unreachable =>
      'Could not reach the observer. Check the address and that the observer '
          'is running.',
    ObserverFailureKind.unauthorized =>
      'The observer refused the status token. Check that it matches the token '
          'in the observer’s own configuration.',
    ObserverFailureKind.notFound =>
      'Something answered, but not the observer’s status endpoint.',
    ObserverFailureKind.http => 'The observer answered with an error.',
    ObserverFailureKind.malformed =>
      'The answer did not look like an observer status report.',
  };

  @override
  String toString() => 'ObserverFailure(${kind.name}): $detail';
}

/// One read of the observer's /status. Injectable so tests never touch the
/// network.
abstract interface class ObserverTransport {
  /// Returns the decoded JSON body or throws [ObserverFailure].
  Future<Object?> readStatus(Uri url, String token);
}

class HttpObserverTransport implements ObserverTransport {
  HttpObserverTransport({Dio? dio})
    : _dio =
          dio ??
          Dio(
            BaseOptions(
              connectTimeout: const Duration(seconds: 8),
              receiveTimeout: const Duration(seconds: 8),
              sendTimeout: const Duration(seconds: 8),
              responseType: ResponseType.json,
            ),
          );

  final Dio _dio;

  @override
  Future<Object?> readStatus(Uri url, String token) async {
    try {
      final response = await _dio.getUri<Object?>(
        url,
        options: Options(headers: {'Authorization': 'Bearer $token'}),
      );
      return response.data;
    } on DioException catch (error) {
      final status = error.response?.statusCode;
      if (status == 401 || status == 403) {
        throw const ObserverFailure(
          ObserverFailureKind.unauthorized,
          'status 401',
        );
      }
      if (status == 404) {
        throw const ObserverFailure(ObserverFailureKind.notFound, 'status 404');
      }
      if (status != null) {
        throw ObserverFailure(ObserverFailureKind.http, 'status $status');
      }
      throw ObserverFailure(ObserverFailureKind.unreachable, error.type.name);
    }
  }
}

class ObserverClient {
  const ObserverClient(this._transport);

  final ObserverTransport _transport;

  /// Reads and validates one status report. A structurally broken reply is a
  /// failure, not an empty success.
  Future<ObserverStatus> fetch(ObserverConfig config) async {
    final payload = await _transport.readStatus(config.statusUri, config.token);
    final status = ObserverStatus.fromMap(payload);
    if (status == null) {
      throw const ObserverFailure(
        ObserverFailureKind.malformed,
        'unexpected status shape',
      );
    }
    return status;
  }
}
