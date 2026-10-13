import 'dart:async';
import 'dart:convert';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/guest_reuse/data/guest_reuse_store.dart';
import 'package:proxmie/features/guest_reuse/data/guest_reuse_transport.dart';
import 'package:proxmie/features/guest_reuse/domain/guest_clone.dart';
import 'package:proxmie/features/guest_reuse/domain/cloud_init_preset.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../connections/helpers.dart';
import '../guest_management/fixtures.dart';
import '../guest_management/guest_management_test.dart'
    show ManagementFixtureTransport;
import '../inventory/fixtures.dart';

String get fixturePublicKey =>
    'ssh-ed25519 ${base64Encode([0, 0, 0, 11, ...utf8.encode('ssh-ed25519'), 0, 0, 0, 32, ...List.generate(32, (i) => i + 1)])} fixture';
CloudInitPreset fixturePreset() => CloudInitPreset(
  id: 'preset-${'e' * 32}',
  connectionId: fixtureConnection().id,
  name: 'Linux DHCP',
  user: 'operator',
  sshKeys: fixturePublicKey,
);
CloneRequest fixtureClone({
  GuestKind kind = GuestKind.vm,
  int sourceId = 100,
  bool full = true,
  String? snapshot,
  String node = 'alpha',
}) => CloneRequest(
  source: GuestTarget(fixtureConnection().id, 'alpha', kind, sourceId),
  newId: 900,
  name: 'new-copy',
  node: node,
  full: full,
  storage: full ? 'local' : null,
  snapshot: snapshot,
);

class MemoryReuseStore implements GuestReuseStore {
  GuestReuseData data = const GuestReuseData();
  bool failSave = false, failLoad = false;
  final events = <String>[];
  @override
  Future<GuestReuseData> load() async {
    if (failLoad) throw SecureGuestReuseStore.failure;
    return SecureGuestReuseStore.decode(SecureGuestReuseStore.encode(data));
  }

  @override
  Future<void> save(GuestReuseData value) async {
    events.add(
      'save:${value.records.firstOrNull?.stage.name}:${value.records.firstOrNull?.phase.name}',
    );
    if (failSave) throw SecureGuestReuseStore.failure;
    data = SecureGuestReuseStore.decode(SecureGuestReuseStore.encode(value));
  }
}

class ReuseFixtureTransport extends ManagementFixtureTransport
    implements GuestReuseTransport {
  ReuseFixtureTransport(this.reuse) : super(MemoryChanges()) {
    config = {
      'digest': 'a' * 40,
      'name': 'Atlas',
      'cores': 2,
      'memory': 512,
      'sockets': 1,
      'scsi0': 'local:vm-100-disk-0,size=8G',
      'net0': 'virtio=02:00:00:00:00:01,bridge=vmbr0',
      'onboot': 1,
    };
    grants.addAll({'VM.Clone', 'VM.Config.Cloudinit', 'VM.Audit'});
    data = resourceFixture()
        .map(
          (r) => r['type'] == 'storage'
              ? {...r, 'content': 'rootdir,images,vztmpl,iso,backup'}
              : r,
        )
        .toList();
    snapshotRows.add({'name': 'before-update'});
  }
  final MemoryReuseStore reuse;
  Map<String, Object?>? destination;
  CloneRequest? submitted;
  final cloneBodies = <Map<String, Object?>>[],
      configBodies = <Map<String, Object?>>[];
  final reuseCancellations = <CancelToken>[];
  bool featureSupported = true,
      destinationPermission = true,
      shared = false,
      taskWrong = false,
      wrongOwner = false;
  int freeBytes = 100 * 1073741824;
  OperationPhase clonePhase = OperationPhase.running;
  ConnectionProblem? cloneFailure, configFailure;
  bool configAppliedBeforeFailure = false;
  Completer<Object?>? inspectionWait, cloneWait;
  int cloneInspections = 0;
  void template() {
    config.addAll({
      'name': 'Base image',
      'template': 1,
      'ostype': 'l26',
      'scsi0': 'local:base-102-disk-0,size=8G',
      'ide2': 'local:vm-102-cloudinit,media=cdrom',
      'cipassword': 'inherited-hash',
      'nameserver': '1.1.1.1',
      'searchdomain': 'source.local',
    });
    guestStatus = 'stopped';
  }

  @override
  Future<Object?> nextId(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x, {
    int? assertId,
  }) async => assertId ?? 900;
  @override
  Future<Object?> configuration(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x,
    GuestTarget target,
  ) async {
    if (target.id == 900) {
      if (destination == null) throw reuseInvalid;
      final dest = {...destination!};
      if (wrongOwner) dest['description'] = 'different creation';
      return {
        'config': dest,
        'currentConfig': dest,
        'pending': const [],
        'current': {'vmid': 900, 'status': 'stopped'},
        'permissions': {
          '/vms/900': {for (final g in grants) g: 0},
        },
      };
    }
    return super.configuration(a, s, c, x, target);
  }

  @override
  Future<Object?> inspectClone(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x,
    CloneRequest request,
  ) async {
    cloneInspections++;
    reuseCancellations.add(x);
    if (inspectionWait != null) return inspectionWait!.future;
    final source = await configuration(a, s, c, x, request.source);
    return {
      'configuration': source,
      'selected': Map<String, Object?>.from(
        jsonDecode(jsonEncode(config)) as Map,
      ),
      'feature': {'hasFeature': featureSupported},
      'freeId': 900,
      'nodes': [
        {'node': 'alpha', 'status': 'online'},
        {'node': 'gamma', 'status': 'online'},
      ],
      'permissions': {
        '/vms/900': {
          if (destinationPermission) 'VM.Allocate': 0,
          'VM.Audit': 0,
          'VM.Config.Options': 0,
          'VM.Config.Cloudinit': 0,
        },
        '/storage/local': {'Datastore.AllocateSpace': 0},
        '/sdn/zones/localnetwork/vmbr0': {'SDN.Use': 0},
      },
      'stores': {
        'local': {
          'config': {'shared': shared ? 1 : 0, 'content': 'images,rootdir'},
          'sourceStatus': {
            'active': 1,
            'enabled': 1,
            'avail': freeBytes,
            'content': 'images,rootdir',
          },
          'targetStatus': {
            'active': 1,
            'enabled': 1,
            'avail': freeBytes,
            'content': 'images,rootdir',
          },
        },
      },
    };
  }

  @override
  Future<Object?> cloneGuest(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x,
    CloneRequest request,
    String description,
  ) async {
    expect(reuse.data.records.first.phase, OperationPhase.uncertain);
    expect(reuse.data.records.first.stage, CloneStage.cloning);
    reuse.events.add('clone');
    cloneBodies.add(request.payload(description));
    submitted = request;
    reuseCancellations.add(x);
    if (cloneWait != null) return cloneWait!.future;
    if (cloneFailure != null) {
      throw ConnectionFailure(cloneFailure!, 'Fixture clone failure');
    }
    destination = {...config}..remove('template');
    destination![request.source.kind == GuestKind.vm ? 'name' : 'hostname'] =
        request.name;
    // LXC configuration comments are read back with a trailing newline.
    destination!['description'] = '$description\n';
    for (final e in CloneInspection.volumeDisks(
      request.source.kind,
      config,
    ).entries) {
      final value = config[e.key].toString();
      destination![e.key] = value.replaceFirst(
        e.value,
        'local:vm-900-${e.key}',
      );
    }
    destination!['net0'] = config['net0'].toString().replaceAll(
      '02:00:00:00:00:01',
      '02:00:00:00:00:02',
    );
    return 'UPID:alpha:00000001:00000002:00000003:${request.source.kind == GuestKind.vm ? 'qmclone' : 'vzclone'}:${request.source.id}:fixture@pve:';
  }

  @override
  Future<Object?> configureClone(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x,
    GuestTarget target,
    Map<String, Object?> body,
  ) async {
    expect(reuse.data.records.first.phase, OperationPhase.uncertain);
    expect(reuse.data.records.first.stage, CloneStage.configuring);
    reuse.events.add('configure');
    configBodies.add(Map.of(body));
    void apply() {
      destination!.addAll(
        {...body}
          ..remove('digest')
          ..remove('delete'),
      );
      for (final key in (body['delete'] ?? '').toString().split(',')) {
        destination!.remove(key);
      }
    }

    if (configAppliedBeforeFailure) apply();
    if (configFailure != null) {
      throw ConnectionFailure(configFailure!, 'Fixture config failure');
    }
    apply();
    return null;
  }

  @override
  Future<Object?> nodeTaskStatus(
    ServerAddress a,
    RequestAuthentication s,
    CertificateDetails c,
    CancelToken x, {
    required String node,
    required String taskId,
  }) async => {
    'upid': taskId,
    'node': node,
    'type': taskWrong
        ? 'qmcreate'
        : (submitted!.source.kind == GuestKind.vm ? 'qmclone' : 'vzclone'),
    'id': '${submitted!.source.id}',
    'status': clonePhase == OperationPhase.running ? 'running' : 'stopped',
    if (clonePhase != OperationPhase.running)
      'exitstatus': clonePhase == OperationPhase.succeeded
          ? 'OK'
          : 'ERROR private details',
  };
}
