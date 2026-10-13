import 'package:proxmie/features/guest_management/domain/guest_snapshot.dart';
import 'package:proxmie/features/storage/data/backup_task_parser.dart';
import 'dart:async';
import 'dart:io';
import 'package:crypto/crypto.dart';
import 'package:dio/dio.dart';
import 'package:dio/io.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import '../domain/live_connection.dart';
import '../domain/second_factor.dart';
import 'proxmox_client.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/operations/data/operation_parser.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';
import 'package:proxmie/features/brief/data/guest_network_transport.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/guest_management/data/guest_management_transport.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';

ProxmoxTransport createProxmoxTransport() => NativeProxmoxTransport();

/// TLS is checked before credentials are sent. Every HTTP client is restricted
/// to the exact leaf certificate established for its configured origin.
class NativeProxmoxTransport
    implements
        ProxmoxTransport,
        NodeShellTransport,
        GuestNetworkTransport,
        GuestManagementTransport {
  @override
  Future<Object?> backupDestination(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    String storage,
  ) async {
    _target(target);
    if (!StorageTarget.validSegment(storage)) {
      throw managementInvalid;
    }
    final path =
        'nodes/${target.node}/storage/${Uri.encodeComponent(storage)}/status';
    final permission =
        'access/permissions?path=${Uri.encodeQueryComponent('/storage/$storage')}';
    final data = await _read(address, auth, certificate, cancellation, [
      path,
      permission,
    ]);
    return {'status': data[path], 'permissions': data[permission]};
  }

  @override
  Future<Object?> guestSnapshots(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async {
    _target(target);
    final path = '${target.apiPath}/snapshot';
    final feature = '${target.apiPath}/feature?feature=snapshot';
    final snapshots = (await _read(address, auth, certificate, cancellation, [
      path,
    ]))[path];
    Object? support;
    try {
      support = (await _read(address, auth, certificate, cancellation, [
        feature,
      ]))[feature];
    } on ConnectionFailure catch (error) {
      if (!{
        ConnectionProblem.permission,
        ConnectionProblem.unsupported,
        ConnectionProblem.response,
      }.contains(error.problem)) {
        rethrow;
      }
      support = {'hasFeature': false};
    }
    return {'snapshots': snapshots, 'feature': support};
  }

  @override
  Future<Object?> configuration(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async {
    _target(target);
    final paths = [
      '${target.apiPath}/config',
      '${target.apiPath}/config?current=1',
      '${target.apiPath}/pending',
      '${target.apiPath}/status/current',
      'access/permissions?path=${Uri.encodeQueryComponent('/vms/${target.id}')}',
    ];
    final data = await _read(address, auth, certificate, cancellation, paths);
    return {
      for (var i = 0; i < paths.length; i++)
        ['config', 'currentConfig', 'pending', 'current', 'permissions'][i]:
            data[paths[i]],
    };
  }

  @override
  Future<Object?> changeGuest(
    ServerAddress address,
    RequestAuthentication auth,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestChangeKind kind,
    Map<String, Object?> body,
  ) async {
    _target(target);
    final allowed = switch (kind) {
      GuestChangeKind.backup => {
        'vmid',
        'storage',
        'mode',
        'compress',
        'remove',
        'digest',
      },
      GuestChangeKind.edit => {
        'cores',
        'memory',
        'name',
        'hostname',
        'tags',
        'startup',
        'onboot',
        'digest',
      },
      GuestChangeKind.grow => {'disk', 'size', 'digest'},
      GuestChangeKind.snapshot => {
        'snapname',
        'description',
        'vmstate',
        'digest',
      },
      GuestChangeKind.rollback => {'snapname', 'start', 'digest'},
    };
    if (body.isEmpty ||
        body.keys.any((k) => !allowed.contains(k)) ||
        body['digest'] is! String ||
        !RegExp(r'^[a-fA-F0-9]{40}$').hasMatch(body['digest'] as String)) {
      throw managementInvalid;
    }
    final snapname = body['snapname'];
    if ((kind == GuestChangeKind.snapshot ||
            kind == GuestChangeKind.rollback) &&
        (snapname is! String || !validSnapshotName(snapname))) {
      throw managementInvalid;
    }
    final path =
        '${target.apiPath}/${switch (kind) {
          GuestChangeKind.backup => 'vzdump',
          GuestChangeKind.edit => 'config',
          GuestChangeKind.grow => 'resize',
          GuestChangeKind.snapshot => 'snapshot',
          GuestChangeKind.rollback => 'snapshot/${Uri.encodeComponent(snapname as String)}/rollback',
        }}';
    final payload = Map<String, Object?>.from(body);
    if (kind == GuestChangeKind.backup) {
      if (body['vmid'] != '${target.id}' ||
          body['remove'] != 0 ||
          body['storage'] is! String ||
          !StorageTarget.validSegment(body['storage'] as String) ||
          !{'snapshot', 'suspend', 'stop'}.contains(body['mode']) ||
          !{'zstd', 'gzip', 'lzo', '0'}.contains(body['compress'])) {
        throw managementInvalid;
      }
      payload.remove('digest');
    }
    if (kind == GuestChangeKind.snapshot || kind == GuestChangeKind.rollback) {
      payload.remove('digest');
    }
    if (kind == GuestChangeKind.rollback) {
      payload.remove('snapname');
    }

    final requestPath = kind == GuestChangeKind.backup
        ? 'nodes/${target.node}/vzdump'
        : path;
    return (await _read(
      address,
      auth,
      certificate,
      cancellation,
      [requestPath],
      method: kind == GuestChangeKind.edit || kind == GuestChangeKind.grow
          ? 'PUT'
          : 'POST',
      body: payload,
    ))[requestPath];
  }

  static const timeout = Duration(seconds: 10);
  @override
  Future<Object?> guestInterfaces(
    ServerAddress address,
    RequestAuthentication authentication,
    CertificateDetails certificate,
    CancelToken cancellation,
    LiveGuest guest,
  ) async {
    final kind = guest.kind == GuestKind.vm ? 'qemu' : 'lxc';
    final suffix = guest.kind == GuestKind.vm
        ? 'agent/network-get-interfaces'
        : 'interfaces';
    if (guest.id < 100 ||
        !RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$').hasMatch(guest.node)) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Invalid guest target.',
      );
    }
    final path =
        'nodes/${Uri.encodeComponent(guest.node)}/$kind/${guest.id}/$suffix';
    return (await _read(address, authentication, certificate, cancellation, [
      path,
    ]))[path];
  }

  String _host(ServerAddress address) =>
      address.uri.host.replaceAll('[', '').replaceAll(']', '');
  CertificateDetails _details(X509Certificate cert) => CertificateDetails(
    fingerprint: sha256.convert(cert.der).toString(),
    subject: cert.subject,
    issuer: cert.issuer,
    validFrom: cert.startValidity,
    validUntil: cert.endValidity,
  );

  @override
  Future<CertificateDetails> inspect(
    ServerAddress address,
    CancelToken cancellation, {
    String? expectedFingerprint,
  }) async {
    if (address.uri.scheme != 'https') {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Real connections require HTTPS.',
      );
    }
    if (cancellation.isCancelled) {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Connection check cancelled.',
      );
    }
    CertificateDetails? presented;
    SecureSocket? socket;
    try {
      socket = await SecureSocket.connect(
        _host(address),
        address.uri.port,
        timeout: timeout,
        context: expectedFingerprint == null
            ? null
            : SecurityContext(withTrustedRoots: false),
        onBadCertificate: (cert) {
          presented = _details(cert);
          return expectedFingerprint != null &&
              presented!.fingerprint == expectedFingerprint &&
              presented!.isCurrent;
        },
      );
      if (cancellation.isCancelled) {
        throw const ConnectionFailure(
          ConnectionProblem.cancelled,
          'Connection check cancelled.',
        );
      }
      final certificate = socket.peerCertificate;
      if (certificate == null) {
        throw const ConnectionFailure(
          ConnectionProblem.certificate,
          'The server did not provide a certificate.',
        );
      }
      presented = _details(certificate);
      if (!presented!.isCurrent) {
        throw ConnectionFailure(
          ConnectionProblem.certificate,
          'This certificate has expired or is not valid yet. Renew it on the server.',
          certificate: presented,
        );
      }
      if (expectedFingerprint != null &&
          presented!.fingerprint != expectedFingerprint) {
        throw ConnectionFailure(
          ConnectionProblem.certificateChanged,
          'The server certificate has changed. Review it before reconnecting; no credentials were sent.',
          certificate: presented,
        );
      }
      return presented!;
    } on ConnectionFailure {
      rethrow;
    } on HandshakeException {
      if (expectedFingerprint != null &&
          presented != null &&
          presented!.fingerprint != expectedFingerprint) {
        throw ConnectionFailure(
          ConnectionProblem.certificateChanged,
          'This endpoint uses a different certificate. Review it before sending credentials.',
          certificate: presented,
        );
      }
      throw ConnectionFailure(
        ConnectionProblem.certificate,
        presented?.isCurrent == false
            ? 'The certificate has expired or is not valid yet. Renew it on the server.'
            : 'I couldn’t verify this server’s certificate. Compare its fingerprint with your server before trusting it.',
        certificate: presented,
      );
    } on DioException {
      throw const ConnectionFailure(
        ConnectionProblem.cancelled,
        'Connection check cancelled.',
      );
    } on SocketException {
      throw const ConnectionFailure(
        ConnectionProblem.unreachable,
        'I can’t reach this address. Check your network, server and port, then retry.',
      );
    } on TimeoutException {
      throw const ConnectionFailure(
        ConnectionProblem.unreachable,
        'This address did not respond in time. Check your network and server.',
      );
    } catch (_) {
      throw const ConnectionFailure(
        ConnectionProblem.certificate,
        'I couldn’t establish a secure connection to this address.',
      );
    } finally {
      socket?.destroy();
    }
  }

  @override
  Future<TicketAuthentication> login(
    ServerAddress address,
    PasswordCredential credential,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    final result = await _read(
      address,
      null,
      certificate,
      cancellation,
      ['access/ticket'],
      method: 'POST',
      body: {
        'username': credential.id,
        'password': credential.secretForStorage,
      },
    );
    final now = DateTime.now();
    final challenge = SecondFactorChallenge.fromLogin(
      result['access/ticket'],
      credential.id,
      now,
    );
    if (challenge != null) throw SecondFactorRequired(challenge);
    return TicketAuthentication.parse(
      result['access/ticket'],
      credential.id,
      now,
    );
  }

  @override
  Future<TicketAuthentication> completeSecondFactor(
    ServerAddress address,
    SecondFactorChallenge challenge,
    SecondFactor factor,
    String code,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    final result = await _read(
      address,
      null,
      certificate,
      cancellation,
      ['access/ticket'],
      method: 'POST',
      body: challenge.responseForm(factor, code, DateTime.now()),
    );
    return TicketAuthentication.parse(
      result['access/ticket'],
      challenge.username,
      DateTime.now(),
    );
  }

  @override
  Future<TicketAuthentication> renew(
    ServerAddress address,
    TicketAuthentication session,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    final result = await _read(
      address,
      null,
      certificate,
      cancellation,
      ['access/ticket'],
      method: 'POST',
      body: session.renewalForm(DateTime.now()),
    );
    return TicketAuthentication.parse(
      result['access/ticket'],
      session.id,
      DateTime.now(),
    );
  }

  @override
  Future<Map<String, dynamic>> read(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    final data = await _read(address, token, certificate, cancellation, [
      'access/permissions',
      'version',
    ]);
    if (data['access/permissions'] is! Map || data['version'] is! Map) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'The server did not return valid Proxmox VE information.',
      );
    }
    return {
      'permissions': data['access/permissions'],
      'version': data['version'],
    };
  }

  @override
  Future<Object?> resources(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => (await _read(address, token, certificate, cancellation, [
    'cluster/resources',
  ]))['cluster/resources'];

  @override
  Future<Object?> backups(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    int? guestId,
  }) async {
    if (!StorageTarget.validSegment(node) ||
        !StorageTarget.validSegment(storage)) {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Select a valid node and storage.',
      );
    }
    if (guestId != null && !_validGuestId(guestId)) throw _invalidSelection;
    final path =
        'nodes/${Uri.encodeComponent(node)}/storage/${Uri.encodeComponent(storage)}/content?content=backup'
        '${guestId == null ? '' : '&vmid=$guestId'}';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> backupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => (await _read(address, token, certificate, cancellation, [
    'cluster/tasks',
  ]))['cluster/tasks'];

  @override
  Future<Object?> backupNodePermissions(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async {
    if (!RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$').hasMatch(node)) {
      throw BackupTaskParser.invalid;
    }
    final path =
        'access/permissions?path=${Uri.encodeQueryComponent('/nodes/$node')}';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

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
  }) async {
    if (!RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$').hasMatch(node) ||
        !{'active', 'archive'}.contains(source) ||
        start < 0 ||
        start > 10000 ||
        limit < 1 ||
        limit > 50 ||
        since.isAfter(until)) {
      throw BackupTaskParser.invalid;
    }
    final path =
        'nodes/$node/tasks?typefilter=vzdump&source=$source&start=$start&limit=$limit&since=${since.millisecondsSinceEpoch ~/ 1000}&until=${until.millisecondsSinceEpoch ~/ 1000}';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> backupTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async {
    if (BackupTaskParser.identity(taskId).node != node) {
      throw BackupTaskParser.invalid;
    }
    final path = 'nodes/$node/tasks/${Uri.encodeComponent(taskId)}/status';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> nodeJournal(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String query,
  }) async {
    // Same node-segment whitelist as every other node-scoped read.
    if (!RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$').hasMatch(node)) {
      throw BackupTaskParser.invalid;
    }
    if (query.isEmpty || query.length > 512 || query.contains('\n')) {
      throw BackupTaskParser.invalid;
    }
    final path = 'nodes/${Uri.encodeComponent(node)}/journal?$query';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  void _target(GuestTarget target) {
    if (!target.valid) {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Select a valid VM or LXC and node.',
      );
    }
  }

  @override
  Future<Object?> guestPreflight(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async {
    _target(target);
    final permissionPath =
        'access/permissions?path=${Uri.encodeQueryComponent('/vms/${target.id}')}';
    final currentPath = '${target.apiPath}/status/current';
    final data = await _read(address, token, certificate, cancellation, [
      permissionPath,
      currentPath,
    ]);
    return {'permissions': data[permissionPath], 'current': data[currentPath]};
  }

  @override
  Future<Object?> guestAction(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
    GuestAction action,
  ) async {
    _target(target);
    final path = '${target.apiPath}/status/${action.name}';
    // One POST, no redirects, retries, skipped locks, or route fallback.
    return (await _read(
      address,
      token,
      certificate,
      cancellation,
      [path],
      method: 'POST',
      body: action == GuestAction.shutdown
          ? {'forceStop': 0, 'timeout': 60}
          : <String, Object?>{},
    ))[path];
  }

  @override
  Future<Object?> taskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestOperation operation,
  ) async {
    _target(operation.target);
    final task = OperationParser.taskId(
      operation.taskId,
      operation.target,
      operation.action,
    );
    final path =
        'nodes/${operation.target.node}/tasks/${Uri.encodeComponent(task)}/status';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  static final _nodeSegment = RegExp(r'^[A-Za-z0-9][A-Za-z0-9-]{0,63}$');
  static final _devicePath = RegExp(
    r'^/dev/[A-Za-z0-9][A-Za-z0-9._/-]{0,119}$',
  );
  static final _jobId = RegExp(r'^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$');
  static const _invalidSelection = ConnectionFailure(
    ConnectionProblem.response,
    'A required server value is missing or malformed. Re-read the server details and try again.',
  );

  void _node(String node) {
    if (!_nodeSegment.hasMatch(node)) throw _invalidSelection;
  }

  int get _maxGuestId => 999999999;
  bool _validGuestId(int id) => id >= 100 && id <= _maxGuestId;

  @override
  Future<Object?> nextId(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    int? assertId,
  }) async {
    if (assertId != null && !_validGuestId(assertId)) throw _invalidSelection;
    final path = assertId == null
        ? 'cluster/nextid'
        : 'cluster/nextid?vmid=$assertId';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> storageContent(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String storage,
    required String content,
  }) async {
    _node(node);
    if (!StorageTarget.validSegment(storage) ||
        !{'vztmpl', 'iso'}.contains(content)) {
      throw _invalidSelection;
    }
    final path =
        'nodes/${Uri.encodeComponent(node)}/storage/${Uri.encodeComponent(storage)}/content?content=$content';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> nodeDisks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async {
    _node(node);
    final path = 'nodes/${Uri.encodeComponent(node)}/disks/list';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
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
    _node(node);
    // A device path only: never a shell word, option or second argument.
    if (!_devicePath.hasMatch(disk)) throw _invalidSelection;
    final path =
        'nodes/${Uri.encodeComponent(node)}/disks/smart?disk=${Uri.encodeQueryComponent(disk)}';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> nodeNetworks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async {
    _node(node);
    final path = 'nodes/${Uri.encodeComponent(node)}/network';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> clusterBackupJobs(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async => (await _read(address, token, certificate, cancellation, [
    'cluster/backup',
  ]))['cluster/backup'];

  @override
  Future<Object?> clusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  }) async {
    if (!_jobId.hasMatch(id)) throw _invalidSelection;
    final path = 'cluster/backup/${Uri.encodeComponent(id)}';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> clusterBackupIncludedVolumes(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
  }) async {
    if (!_jobId.hasMatch(id)) throw _invalidSelection;
    final path = 'cluster/backup/${Uri.encodeComponent(id)}/included_volumes';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

  @override
  Future<Object?> updateClusterBackupJob(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String id,
    required Map<String, Object?> body,
  }) async {
    if (!_jobId.hasMatch(id) || body.isEmpty || body.length > 64) {
      throw _invalidSelection;
    }
    final path = 'cluster/backup/${Uri.encodeComponent(id)}';
    return (await _read(
      address,
      token,
      certificate,
      cancellation,
      [path],
      method: 'PUT',
      body: body,
    ))[path];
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
    _node(node);
    final id = body['vmid'];
    if (id is! int || !_validGuestId(id) || body.isEmpty || body.length > 64) {
      throw _invalidSelection;
    }
    final path =
        'nodes/${Uri.encodeComponent(node)}/${kind == GuestKind.vm ? 'qemu' : 'lxc'}';
    // One POST, no redirects, retries, skipped locks, or route fallback.
    return (await _read(
      address,
      token,
      certificate,
      cancellation,
      [path],
      method: 'POST',
      body: body,
    ))[path];
  }

  @override
  Future<Object?> nodeTaskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
    required String taskId,
  }) async {
    _node(node);
    if (taskId.length > 1024 || RegExp(r'[\x00-\x20\x7f/]').hasMatch(taskId)) {
      throw _invalidSelection;
    }
    final parts = taskId.split(':');
    if (parts.length != 9 || parts[0] != 'UPID' || parts[1] != node) {
      throw _invalidSelection;
    }
    final path =
        'nodes/${Uri.encodeComponent(node)}/tasks/${Uri.encodeComponent(taskId)}/status';
    return (await _read(address, token, certificate, cancellation, [
      path,
    ]))[path];
  }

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
  }) async {
    _node(node);
    if (!_validGuestId(guestId) ||
        (mode == ConsoleProxyMode.graphical && kind != GuestKind.vm)) {
      throw _invalidSelection;
    }
    final apiKind = kind == GuestKind.vm ? 'qemu' : 'lxc';
    final path =
        'nodes/${Uri.encodeComponent(node)}/$apiKind/$guestId/${mode == ConsoleProxyMode.terminal ? 'termproxy' : 'vncproxy'}';
    return (await _read(
      address,
      token,
      certificate,
      cancellation,
      [path],
      method: 'POST',
      body: mode == ConsoleProxyMode.graphical
          ? {'websocket': 1}
          : <String, Object?>{},
    ))[path];
  }

  @override
  Future<Object?> nodeShellProxy(
    ServerAddress address,
    RequestAuthentication authentication,
    CertificateDetails certificate,
    CancelToken cancellation, {
    required String node,
  }) async {
    _node(node);
    if (authentication is! TicketAuthentication ||
        authentication.id != 'root@pam') {
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'The installer requires a root@pam password connection.',
      );
    }
    final path = 'nodes/${Uri.encodeComponent(node)}/termproxy';
    return (await _read(
      address,
      authentication,
      certificate,
      cancellation,
      [path],
      method: 'POST',
      body: {'cmd': 'login'},
    ))[path];
  }

  Future<Map<String, Object?>> _read(
    ServerAddress address,
    RequestAuthentication? token,
    CertificateDetails certificate,
    CancelToken cancellation,
    List<String> paths, {
    String method = 'GET',
    Map<String, Object?>? body,
  }) async {
    if (address.uri.scheme != 'https') {
      throw const ConnectionFailure(
        ConnectionProblem.address,
        'Real connections require HTTPS.',
      );
    }
    if (token != null && !token.usableAt(DateTime.now())) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Your sign-in session expired. Reconnect before continuing.',
      );
    }
    final host = _host(address);
    final dio = Dio(
      BaseOptions(
        baseUrl: address.url,
        connectTimeout: timeout,
        receiveTimeout: timeout,
        sendTimeout: timeout,
        followRedirects: false,
        maxRedirects: 0,
        headers: {...?token?.headersFor(method), 'Accept': 'application/json'},
        validateStatus: (status) => status != null,
      ),
    );
    dio.httpClientAdapter = IOHttpClientAdapter(
      createHttpClient: () {
        // Empty roots ensure the callback checks every leaf before HTTP headers
        // can leave the device, including normally CA-trusted certificates.
        final client = HttpClient(
          context: SecurityContext(withTrustedRoots: false),
        );
        client.badCertificateCallback = (cert, peerHost, port) =>
            peerHost == host &&
            port == address.uri.port &&
            _details(cert).fingerprint == certificate.fingerprint &&
            _details(cert).isCurrent;
        return client;
      },
    );
    Future<Object?> get(String path) async {
      final response = await dio.request<Object?>(
        '/api2/json/$path',
        data: body,
        options: Options(
          method: method,
          contentType: Headers.formUrlEncodedContentType,
        ),
        cancelToken: cancellation,
      );
      if (response.statusCode == 401) {
        throw const ConnectionFailure(
          ConnectionProblem.authentication,
          'Sign-in was rejected or expired. Check your credentials, realm and enabled user status.',
        );
      }
      if (response.statusCode == 403) {
        throw const ConnectionFailure(
          ConnectionProblem.permission,
          'The server denied this request. Review the permissions assigned to this sign-in.',
        );
      }
      if (response.statusCode! >= 300 && response.statusCode! < 400) {
        throw const ConnectionFailure(
          ConnectionProblem.address,
          'This address redirects elsewhere. Enter the final HTTPS address; credentials will not follow redirects.',
        );
      }
      if (response.statusCode != 200 ||
          response.data is! Map ||
          !(response.data as Map).containsKey('data')) {
        throw const ConnectionFailure(
          ConnectionProblem.response,
          'The server did not return a valid Proxmox VE response. Check the address and reverse proxy.',
        );
      }
      return (response.data as Map)['data'];
    }

    try {
      final result = <String, Object?>{};
      for (final path in paths) {
        result[path] = await get(path);
      }
      return result;
    } on ConnectionFailure {
      rethrow;
    } on DioException catch (error) {
      final problem = switch (error.type) {
        DioExceptionType.cancel => ConnectionProblem.cancelled,
        DioExceptionType.badCertificate => ConnectionProblem.certificateChanged,
        _ when error.error is HandshakeException =>
          ConnectionProblem.certificateChanged,
        DioExceptionType.connectionTimeout ||
        DioExceptionType.receiveTimeout ||
        DioExceptionType.sendTimeout ||
        DioExceptionType.connectionError => ConnectionProblem.unreachable,
        _ => ConnectionProblem.response,
      };
      throw ConnectionFailure(problem, switch (problem) {
        ConnectionProblem.certificateChanged =>
          'The certificate could not be verified. No other route will be tried automatically.',
        ConnectionProblem.cancelled => 'Connection check cancelled.',
        ConnectionProblem.unreachable =>
          'The connection was interrupted. Check your network and retry.',
        _ =>
          'I couldn’t read the server information. Check the server and retry.',
      });
    } catch (_) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'I couldn’t read the server information.',
      );
    } finally {
      dio.close(force: true);
    }
  }
}
