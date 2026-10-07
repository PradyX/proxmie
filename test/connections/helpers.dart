import 'dart:async';
import 'dart:convert';
import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/data/connection_store.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/connections/domain/second_factor.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';

final fixturePin = List.filled(64, 'a').join();
final fixtureCertificate = CertificateDetails(
  fingerprint: fixturePin,
  subject: 'Synthetic test endpoint',
  issuer: 'Synthetic test issuer',
  validFrom: DateTime(2020),
  validUntil: DateTime(2100),
);
ApiToken fixtureToken() =>
    ApiToken('fixture@pve!companion', 'synthetic-not-a-real-token');
SavedConnection fixtureConnection({
  bool backupVerified = true,
  bool autoConnect = true,
}) => SavedConnection(
  id: 'server-${List.filled(32, 'a').join()}',
  name: 'Test server',
  primary: ServerAddress.parse('https://primary.example:8006'),
  kind: AddressKind.other,
  localBackup: ServerAddress.parse('https://backup.example:8006'),
  tokenId: fixtureToken().id,
  primaryFingerprint: fixturePin,
  backupFingerprint: backupVerified ? fixturePin : null,
  autoConnect: autoConnect,
);
Map<String, dynamic> fixtureResponse() => {
  'version': {'version': '9.1.2', 'release': '9.1', 'repoid': '12345678'},
  'permissions': {
    '/': {'Sys.Audit': 1},
    '/vms/100': {'VM.Audit': 0},
  },
};

class MemoryConnectionStore implements ConnectionStore {
  SavedConnection? saved;
  ConnectionCredential? token;
  bool failSave = false;
  bool failRemove = false;
  Completer<void>? pendingMetadata;
  int metadataWrites = 0;
  int tokenReads = 0;
  @override
  Future<SavedConnection?> load() async => saved;
  @override
  Future<ConnectionCredential> credentialFor(SavedConnection profile) async {
    tokenReads++;
    return token ?? fixtureToken();
  }

  @override
  Future<void> save(SavedConnection profile, ConnectionCredential token) async {
    if (failSave) {
      throw const ConnectionFailure(
        ConnectionProblem.storage,
        'Synthetic storage failure.',
      );
    }
    saved = profile;
    this.token = token;
  }

  @override
  Future<void> saveMetadata(SavedConnection profile) async {
    metadataWrites++;
    if (pendingMetadata != null) await pendingMetadata!.future;
    saved = profile;
  }

  @override
  Future<void> remove(String id) async {
    if (failRemove) {
      throw const ConnectionFailure(
        ConnectionProblem.storage,
        'Synthetic removal failure.',
      );
    }
    saved = null;
    token = null;
  }
}

class FixtureTransport implements ProxmoxTransport {
  SecondFactorChallenge? challenge;
  int factorSubmissions = 0;
  int renewals = 0;
  ConnectionFailure? readFailure;
  ConnectionFailure? factorFailure;
  Completer<TicketAuthentication>? pendingFactor;
  final factorAddresses = <String>[];
  @override
  Future<TicketAuthentication> completeSecondFactor(
    ServerAddress address,
    SecondFactorChallenge challenge,
    SecondFactor factor,
    String code,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    factorSubmissions++;
    factorAddresses.add(address.url);
    challenge.responseForm(factor, code, DateTime.now());
    if (factorFailure != null) throw factorFailure!;
    return pendingFactor == null
        ? fixtureTicket(challenge.username)
        : pendingFactor!.future;
  }

  @override
  Future<TicketAuthentication> renew(
    ServerAddress address,
    TicketAuthentication session,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    renewals++;
    if (loginFailure != null) throw loginFailure!;
    return pendingLogin == null
        ? this.session ?? fixtureTicket(session.id)
        : pendingLogin!.future;
  }

  int logins = 0;
  Completer<TicketAuthentication>? pendingLogin;
  TicketAuthentication? session;
  ConnectionFailure? loginFailure;
  final loginAddresses = <String>[];
  @override
  Future<TicketAuthentication> login(
    ServerAddress address,
    PasswordCredential credential,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    logins++;
    loginAddresses.add(address.url);
    if (loginFailure != null) throw loginFailure!;
    if (challenge != null) throw SecondFactorRequired(challenge!);
    return pendingLogin == null
        ? session ?? fixtureTicket(credential.id)
        : pendingLogin!.future;
  }

  @override
  Future<Object?> guestPreflight(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async => {
    'permissions': {'/vms/${target.id}': <String, int>{}},
    'current': {'status': 'running'},
  };
  @override
  Future<Object?> guestAction(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestAction action,
  ) async => throw const ConnectionFailure(
    ConnectionProblem.permission,
    'Synthetic read-only token.',
  );
  @override
  Future<Object?> taskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestOperation operation,
  ) async => throw const ConnectionFailure(
    ConnectionProblem.permission,
    'Synthetic read-only token.',
  );
  @override
  Future<Object?> backupNodePermissions(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => {
    '/nodes/$node': {'Sys.Audit': 0},
  };
  @override
  Future<Object?> nodeBackupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String source,
    required int start,
    required int limit,
    required DateTime since,
    required DateTime until,
  }) async => <Object>[];
  @override
  Future<Object?> backupTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async => throw UnimplementedError();
  @override
  Future<Object?> nodeJournal(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String query,
  }) async => <Object>[];
  @override
  Future<Object?> backupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => <Object>[];
  @override
  Future<Object?> backups(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    int? guestId,
  }) async => <Object>[];
  @override
  Future<Object?> resources(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => <Object>[];

  /// Phase 15-21 fixtures. Tests set only what they exercise.
  Object? nextIdValue = '100';
  Object? networksValue = const <Object>[];
  Object? storageContentValue = const <Object>[];
  Object? backupJobsValue = const <Object>[];
  Object? backupJobValue = const <String, Object?>{};
  Object? includedVolumesValue = const <String, Object?>{};
  Object? createValue =
      'UPID:node1:0000A1B2:0000C3D4:65F00000:vzcreate:100:fixture@pve:';
  Object? consoleProxyValue = const <String, Object?>{
    'ticket': 'PVEVNC:fixture-ticket',
    'port': 5900,
    'user': 'fixture@pve',
  };
  Map<String, Object?>? lastCreateBody;
  Map<String, Object?>? lastJobUpdateBody;
  int createCalls = 0;
  int jobUpdateCalls = 0;
  ConnectionFailure? createFailure;
  @override
  Future<Object?> nextId(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    int? assertId,
  }) async => nextIdValue;
  @override
  Future<Object?> storageContent(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    required String content,
  }) async => storageContentValue;
  @override
  Future<Object?> nodeNetworks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async => networksValue;

  Object? disksValue = const <Object>[
    {
      'devpath': '/dev/sda',
      'model': 'Synthetic SSD',
      'vendor': 'Synthetic',
      'serial': 'SYNTH0001',
      'size': 512110190592,
      'type': 'ssd',
      'used': 'LVM',
      'health': 'PASSED',
    },
  ];
  Object? smartValue = const <String, Object>{
    'health': 'PASSED',
    'type': 'ata',
    'attributes': [
      {
        'id': 5,
        'name': 'Reallocated_Sector_Ct',
        'value': 100,
        'worst': 100,
        'threshold': 10,
        'raw': '0',
      },
    ],
  };
  final diskReads = <String>[];
  final smartReads = <String>[];
  ConnectionFailure? diskReadFailure, smartReadFailure;
  @override
  Future<Object?> nodeDisks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async {
    diskReads.add(node);
    if (diskReadFailure != null) throw diskReadFailure!;
    return disksValue;
  }

  @override
  Future<Object?> diskSmart(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String disk,
  }) async {
    smartReads.add('$node:$disk');
    if (smartReadFailure != null) throw smartReadFailure!;
    return smartValue;
  }

  @override
  Future<Object?> clusterBackupJobs(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => backupJobsValue;
  @override
  Future<Object?> clusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  }) async => backupJobValue;
  @override
  Future<Object?> clusterBackupIncludedVolumes(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  }) async => includedVolumesValue;
  @override
  Future<Object?> updateClusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
    required Map<String, Object?> body,
  }) async {
    jobUpdateCalls++;
    lastJobUpdateBody = body;
    if (createFailure != null) throw createFailure!;
    return const <String, Object?>{};
  }

  @override
  Future<Object?> createGuest(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required Map<String, Object?> body,
  }) async {
    createCalls++;
    lastCreateBody = body;
    if (createFailure != null) throw createFailure!;
    return createValue;
  }

  Object? taskStatusValue = const <String, Object?>{
    'upid': 'UPID:node1:0000A1B2:0000C3D4:65F00000:vzcreate:100:fixture@pve:',
    'node': 'node1',
    'id': '100',
    'type': 'vzcreate',
    'status': 'stopped',
    'exitstatus': 'OK',
  };
  @override
  Future<Object?> nodeTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async => taskStatusValue;
  @override
  Future<Object?> consoleProxy(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required GuestKind kind,
    required String node,
    required int guestId,
    required ConsoleProxyMode mode,
  }) async => consoleProxyValue;
  final reads = <String>[];
  final inspections = <String>[];
  ConnectionProblem? primaryFailure;
  ConnectionProblem? backupFailure;
  Completer<Map<String, dynamic>>? pending;
  Map<String, dynamic>? response;
  bool requireTrust = false;
  @override
  Future<CertificateDetails> inspect(
    ServerAddress address,
    CancelToken cancellation, {
    String? expectedFingerprint,
  }) async {
    inspections.add(address.url);
    if (requireTrust && expectedFingerprint != fixturePin) {
      throw ConnectionFailure(
        ConnectionProblem.certificate,
        'Synthetic untrusted certificate.',
        certificate: fixtureCertificate,
      );
    }
    final problem = address.uri.host == 'primary.example'
        ? primaryFailure
        : backupFailure;
    if (problem != null) {
      throw ConnectionFailure(problem, 'Synthetic endpoint failure.');
    }
    return fixtureCertificate;
  }

  @override
  Future<Map<String, dynamic>> read(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    if (readFailure != null) throw readFailure!;
    reads.add(address.url);
    return pending == null ? response ?? fixtureResponse() : pending!.future;
  }
}

Map<String, Object> fixtureChallengePayload({
  String username = 'fixture@pve',
  DateTime? now,
  Map<String, Object?> factors = const {
    'totp': true,
    'recovery': [0, 2],
  },
}) => {
  'username': username,
  'NeedTFA': 1,
  'ticket':
      'PVE:!tfa!${jsonEncode(factors).replaceAll(':', '%3A')}:${((now ?? DateTime.now()).millisecondsSinceEpoch ~/ 1000).toRadixString(16)}::c3ludGhldGlj',
};
SecondFactorChallenge fixtureChallenge({
  DateTime? now,
  Map<String, Object?>? factors,
}) => SecondFactorChallenge.fromLogin(
  fixtureChallengePayload(
    now: now,
    factors:
        factors ??
        const {
          'totp': true,
          'recovery': [0, 2],
        },
  ),
  'fixture@pve',
  now ?? DateTime.now(),
)!;

PasswordCredential fixturePassword() =>
    PasswordCredential('fixture@pve', 'synthetic password only');
TicketAuthentication fixtureTicket([
  String username = 'fixture@pve',
  DateTime? now,
]) {
  now ??= DateTime.now();
  return TicketAuthentication.parse(
    {
      'username': username,
      'ticket':
          'PVE:$username:${(now.millisecondsSinceEpoch ~/ 1000).toRadixString(16)}::c3ludGhldGlj',
      'CSRFPreventionToken': '12345678:c3ludGhldGlj',
    },
    username,
    now,
  );
}

SavedConnection fixturePasswordConnection({bool autoConnect = true}) {
  final token = fixtureConnection(autoConnect: autoConnect);
  return SavedConnection(
    id: token.id,
    name: token.name,
    primary: token.primary,
    kind: token.kind,
    primaryFingerprint: token.primaryFingerprint,
    localBackup: token.localBackup,
    backupFingerprint: token.backupFingerprint,
    authenticationMethod: AuthenticationMethod.password,
    username: fixturePassword().id,
    autoConnect: autoConnect,
  );
}
