import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';

enum ConnectionProblem {
  address,
  unreachable,
  certificate,
  certificateChanged,
  authentication,
  permission,
  response,
  storage,
  unsupported,
  cancelled,
}

class CertificateDetails {
  const CertificateDetails({
    required this.fingerprint,
    required this.subject,
    required this.issuer,
    required this.validFrom,
    required this.validUntil,
  });
  final String fingerprint;
  final String subject;
  final String issuer;
  final DateTime validFrom;
  final DateTime validUntil;
  bool get isCurrent =>
      !DateTime.now().isBefore(validFrom) &&
      DateTime.now().isBefore(validUntil);
}

/// Contains only safe, fixed messages. Raw transport errors never reach UI/logs.
class ConnectionFailure implements Exception {
  const ConnectionFailure(this.problem, this.message, {this.certificate});
  final ConnectionProblem problem;
  final String message;
  final CertificateDetails? certificate;
  @override
  String toString() => 'ConnectionFailure(${problem.name})';
}

class ApiToken {
  ApiToken(String id, String secret) : id = id.trim(), _secret = secret.trim() {
    if (!RegExp(r'^[^\s@!=]+@[^\s@!=]+![A-Za-z0-9_.-]+$').hasMatch(this.id) ||
        this.id.length > 128 ||
        _secret.isEmpty ||
        _secret.length > 4096 ||
        RegExp(r'[\x00-\x20\x7f]').hasMatch(_secret)) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Enter a full token ID (user@realm!token) and its secret.',
      );
    }
  }
  final String id;
  final String _secret;
  String get authorization => 'PVEAPIToken=$id=$_secret';
  String get secretForStorage => _secret;
  @override
  String toString() => 'ApiToken(redacted)';
}

class SavedConnection {
  const SavedConnection({
    required this.id,
    required this.name,
    required this.primary,
    required this.kind,
    required this.tokenId,
    required this.primaryFingerprint,
    this.localBackup,
    this.backupFingerprint,
    this.autoConnect = true,
  });
  final String id;
  final String name;
  final ServerAddress primary;
  final AddressKind kind;
  final String tokenId;
  final String primaryFingerprint;
  final ServerAddress? localBackup;
  final String? backupFingerprint;
  final bool autoConnect;
  bool get backupVerified =>
      localBackup != null && backupFingerprint == primaryFingerprint;
  ServerProfile get profile => ServerProfile(
    id: id,
    name: name,
    primary: primary,
    kind: kind,
    localBackup: localBackup,
    isDemo: false,
  );
  SavedConnection copyWith({String? backupFingerprint, bool? autoConnect}) =>
      SavedConnection(
        id: id,
        name: name,
        primary: primary,
        kind: kind,
        tokenId: tokenId,
        primaryFingerprint: primaryFingerprint,
        localBackup: localBackup,
        backupFingerprint: backupFingerprint ?? this.backupFingerprint,
        autoConnect: autoConnect ?? this.autoConnect,
      );

  Map<String, Object?> toJson() => {
    'id': id,
    'name': name,
    'primary': primary.url,
    'kind': kind.name,
    'tokenId': tokenId,
    'primaryFingerprint': primaryFingerprint,
    'localBackup': localBackup?.url,
    'backupFingerprint': backupFingerprint,
    'autoConnect': autoConnect,
  };

  static SavedConnection fromJson(Map<String, dynamic> json) {
    try {
      final result = SavedConnection(
        id: json['id'] as String,
        name: json['name'] as String,
        primary: ServerAddress.parse(json['primary'] as String),
        kind: AddressKind.values.byName(json['kind'] as String),
        tokenId: json['tokenId'] as String,
        primaryFingerprint: json['primaryFingerprint'] as String,
        localBackup: json['localBackup'] == null
            ? null
            : ServerAddress.parse(json['localBackup'] as String),
        backupFingerprint: json['backupFingerprint'] as String?,
        autoConnect: json['autoConnect'] as bool,
      );
      if (!RegExp(r'^server-[a-f0-9]{32}$').hasMatch(result.id) ||
          result.name.trim().isEmpty ||
          result.primary.uri.scheme != 'https' ||
          result.localBackup?.uri.scheme == 'http' ||
          !RegExp(r'^[a-f0-9]{64}$').hasMatch(result.primaryFingerprint) ||
          (result.backupFingerprint != null && !result.backupVerified) ||
          result.localBackup?.url == result.primary.url) {
        throw const FormatException();
      }
      ApiToken(result.tokenId, 'validation-only');
      return result;
    } catch (_) {
      throw const ConnectionFailure(
        ConnectionProblem.storage,
        'The saved connection is incomplete. Its records were preserved; review or remove it.',
      );
    }
  }
}

class ConnectionVerification {
  const ConnectionVerification({
    required this.version,
    required this.release,
    required this.permissions,
    required this.checkedAt,
    required this.activeUrl,
    required this.certificate,
  });
  final String version;
  final String release;
  final Map<String, Set<String>> permissions;
  final DateTime checkedAt;
  final String activeUrl;
  final CertificateDetails certificate;
  int get privilegeCount => permissions.values.expand((p) => p).toSet().length;
}

enum LivePhase { idle, restoring, connecting, connected, disconnected, failed }

class LiveConnectionState {
  const LiveConnectionState({
    this.saved,
    this.phase = LivePhase.idle,
    this.verification,
    this.failure,
    this.backupNote,
  });
  final SavedConnection? saved;
  final LivePhase phase;
  final ConnectionVerification? verification;
  final ConnectionFailure? failure;
  final String? backupNote;
  bool get busy =>
      phase == LivePhase.connecting || phase == LivePhase.restoring;
  bool get connected => phase == LivePhase.connected && verification != null;
  String get label => connected
      ? 'Connected'
      : busy
      ? 'Connecting'
      : switch (failure?.problem) {
          ConnectionProblem.authentication => 'Sign-in needed',
          ConnectionProblem.permission => 'Access limited',
          ConnectionProblem.certificate ||
          ConnectionProblem.certificateChanged => 'Review certificate',
          _ => 'Disconnected',
        };
}
