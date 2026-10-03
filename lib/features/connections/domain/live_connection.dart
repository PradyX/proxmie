import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'second_factor.dart';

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

enum AuthenticationMethod { apiToken, password }

abstract interface class ConnectionCredential {
  AuthenticationMethod get method;
  String get id;
  String get secretForStorage;
}

abstract interface class RequestAuthentication {
  String get id;
  bool usableAt(DateTime now);
  Map<String, String> headersFor(String method);
}

class PasswordCredential implements ConnectionCredential {
  PasswordCredential(String username, String password)
    : id = username.trim(),
      _password = password {
    if (!validUsername(id) ||
        password.isEmpty ||
        password.length > 4096 ||
        password.contains('\x00')) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Enter your Proxmox username with its realm (user@pve or user@pam) and password.',
      );
    }
  }
  static bool validUsername(String username) =>
      username.length <= 64 &&
      RegExp(r'^[^\s@:!=]+@[A-Za-z0-9_.-]+$').hasMatch(username);
  @override
  final String id;
  final String _password;
  @override
  AuthenticationMethod get method => AuthenticationMethod.password;
  @override
  String get secretForStorage => _password;
  @override
  String toString() => 'PasswordCredential(redacted)';
}

/// Only full, matching tickets are accepted. Challenges never become sessions.
class TicketAuthentication implements RequestAuthentication {
  TicketAuthentication._(this.id, this._ticket, this._csrf, this.renewAfter);
  @override
  final String id;
  final String _ticket;
  final String _csrf;
  final DateTime renewAfter;
  // A full ticket can renew itself without repeating the second factor.
  bool canRenewAt(DateTime now) =>
      now.isBefore(renewAfter.add(const Duration(minutes: 5)));
  Map<String, String> renewalForm(DateTime now) {
    if (!canRenewAt(now)) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Your sign-in session has expired. Sign in again.',
      );
    }
    return {'username': id, 'password': _ticket};
  }

  static TicketAuthentication parse(
    Object? payload,
    String username,
    DateTime now,
  ) {
    const invalid = ConnectionFailure(
      ConnectionProblem.response,
      'The server did not return a complete Proxmox sign-in session.',
    );
    if (payload is! Map) throw invalid;
    final ticket = payload['ticket'];
    if (payload['NeedTFA'] == 1 ||
        payload['NeedTFA'] == true ||
        (ticket is String &&
            (ticket.startsWith('PVE:!tfa!') ||
                ticket.startsWith('PVE:tfa!') ||
                ticket.startsWith('PVE:u2f!')))) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'The server requires a second factor before this sign-in can finish.',
      );
    }
    final csrf = payload['CSRFPreventionToken'];
    if (payload['username'] != username ||
        ticket is! String ||
        ticket.length > 8192 ||
        csrf is! String ||
        csrf.length > 4096 ||
        !RegExp(r'^[A-Fa-f0-9]{8}:[A-Za-z0-9+/=_-]+$').hasMatch(csrf)) {
      throw invalid;
    }
    final match = RegExp(
      '^PVE:${RegExp.escape(username)}:([A-Fa-f0-9]{8})::[A-Za-z0-9+/=_-]+\$',
    ).firstMatch(ticket);
    if (match == null) throw invalid;
    final issued = DateTime.fromMillisecondsSinceEpoch(
      int.parse(match.group(1)!, radix: 16) * 1000,
    );
    // Proxmox tickets last two hours. Renew early, using the shorter of the
    // server timestamp and receipt time so an old/future ticket cannot extend it.
    final start = issued.isBefore(now) ? issued : now;
    final renewAfter = start.add(const Duration(hours: 1, minutes: 55));
    if (!now.isBefore(renewAfter)) throw invalid;
    return TicketAuthentication._(username, ticket, csrf, renewAfter);
  }

  @override
  bool usableAt(DateTime now) => now.isBefore(renewAfter);
  @override
  Map<String, String> headersFor(String method) => {
    'Cookie': 'PVEAuthCookie=${Uri.encodeComponent(_ticket)}',
    if (method != 'GET') 'CSRFPreventionToken': _csrf,
  };
  @override
  String toString() => 'TicketAuthentication(redacted)';
}

class ApiToken implements ConnectionCredential, RequestAuthentication {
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
  @override
  final String id;
  final String _secret;
  @override
  AuthenticationMethod get method => AuthenticationMethod.apiToken;
  @override
  bool usableAt(DateTime now) => true;
  @override
  Map<String, String> headersFor(String method) => {
    'Authorization': authorization,
  };
  String get authorization => 'PVEAPIToken=$id=$_secret';
  @override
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
    this.tokenId = '',
    this.authenticationMethod = AuthenticationMethod.apiToken,
    this.username = '',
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
  final AuthenticationMethod authenticationMethod;
  final String username;
  String get credentialId =>
      authenticationMethod == AuthenticationMethod.apiToken
      ? tokenId
      : username;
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
  );
  SavedConnection copyWith({String? backupFingerprint, bool? autoConnect}) =>
      SavedConnection(
        id: id,
        name: name,
        primary: primary,
        kind: kind,
        tokenId: tokenId,
        authenticationMethod: authenticationMethod,
        username: username,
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
    'authenticationMethod': authenticationMethod.name,
    if (authenticationMethod == AuthenticationMethod.apiToken)
      'tokenId': tokenId,
    if (authenticationMethod == AuthenticationMethod.password)
      'username': username,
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
        authenticationMethod: AuthenticationMethod.values.byName(
          json['authenticationMethod'] as String? ?? 'apiToken',
        ),
        tokenId: json['tokenId'] as String? ?? '',
        username: json['username'] as String? ?? '',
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
      if (result.authenticationMethod == AuthenticationMethod.apiToken) {
        ApiToken(result.tokenId, 'validation-only');
        if (result.username.isNotEmpty) throw const FormatException();
      } else {
        PasswordCredential(result.username, 'validation-only');
        if (result.tokenId.isNotEmpty) throw const FormatException();
      }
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

enum LivePhase {
  idle,
  restoring,
  connecting,
  secondFactor,
  connected,
  disconnected,
  failed,
}

class LiveConnectionState {
  const LiveConnectionState({
    this.saved,
    this.phase = LivePhase.idle,
    this.verification,
    this.failure,
    this.backupNote,
    this.secondFactor,
    this.factorSubmitting = false,
    this.factorError,
  });
  final SavedConnection? saved;
  final LivePhase phase;
  final ConnectionVerification? verification;
  final ConnectionFailure? failure;
  final String? backupNote;
  final SecondFactorPrompt? secondFactor;
  final bool factorSubmitting;
  final String? factorError;
  bool get busy =>
      phase == LivePhase.connecting ||
      phase == LivePhase.restoring ||
      phase == LivePhase.secondFactor;
  bool get connected => phase == LivePhase.connected && verification != null;
  String get label => connected
      ? 'Connected'
      : phase == LivePhase.secondFactor
      ? 'Verify sign-in'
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
