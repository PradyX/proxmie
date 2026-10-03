import 'dart:async';
import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import '../inventory/fixtures.dart';
import '../connections/helpers.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';

class MemoryOperationStore implements OperationStore {
  List<GuestOperation> entries = [];
  final events = <String>[];
  bool failSave = false, failLoad = false;
  Completer<void>? pendingSave;
  @override
  Future<List<GuestOperation>> load() async {
    if (failLoad) throw SecureOperationStore.failure;
    return SecureOperationStore.decode(SecureOperationStore.encode(entries));
  }

  @override
  Future<void> save(List<GuestOperation> values) async {
    events.add('journal:${values.firstOrNull?.phase.name}');
    if (pendingSave != null) await pendingSave!.future;
    if (failSave) throw SecureOperationStore.failure;
    entries = SecureOperationStore.decode(SecureOperationStore.encode(values));
  }
}

String fixtureTask(GuestTarget target, GuestAction action) =>
    'UPID:${target.node}:00000001:00000002:00000003:${target.taskType(action)}:${target.id}:fixture@pve!companion:';

class OperationFixtureTransport extends InventoryFixtureTransport {
  OperationFixtureTransport({List<String>? events}) : events = events ?? [] {
    response = {
      'version': {'version': '9.2.3', 'release': '9.2'},
      'permissions': {
        '/': {'Sys.Audit': 1, 'VM.Audit': 1},
        '/vms/100': {'VM.PowerMgmt': 0},
        '/vms/101': {'VM.PowerMgmt': 0},
      },
    };
  }
  final List<String> events;
  final posts = <(String, GuestTarget, GuestAction)>[];
  final polls = <(String, String)>[];
  final postCancellations = <CancelToken>[];
  final preflights = <GuestTarget>[];
  bool power = true, ha = false;
  String? currentOverride;
  String? currentName;
  Object? postResult;
  ConnectionProblem? postFailure, pollFailure;
  Completer<Object?>? pendingPost, pendingPoll, pendingPreflight;
  OperationPhase taskPhase = OperationPhase.running;
  @override
  Future<Object?> guestPreflight(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestTarget target,
  ) async {
    events.add('preflight');
    preflights.add(target);
    if (pendingPreflight != null) return pendingPreflight!.future;
    return {
      'permissions': {
        '/vms/${target.id}': {if (power) 'VM.PowerMgmt': 0},
      },
      'current': {
        'vmid': target.id,
        'status': currentOverride ?? (target.id == 100 ? 'running' : 'stopped'),
        if (currentName != null) 'name': currentName,
        if (ha) 'ha': {'managed': 1},
      },
    };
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
    events.add('post');
    posts.add((address.url, target, action));
    postCancellations.add(cancellation);
    if (postFailure != null) {
      throw ConnectionFailure(postFailure!, 'Synthetic request failure.');
    }
    return pendingPost != null
        ? pendingPost!.future
        : postResult ?? fixtureTask(target, action);
  }

  @override
  Future<Object?> taskStatus(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
    GuestOperation operation,
  ) async {
    polls.add((address.url, operation.id));
    if (pollFailure != null) {
      throw ConnectionFailure(pollFailure!, 'Synthetic task read failure.');
    }
    if (pendingPoll != null) return pendingPoll!.future;
    return {
      'upid': operation.taskId,
      'node': operation.target.node,
      'id': '${operation.target.id}',
      'type': operation.target.taskType(operation.action),
      'status': taskPhase == OperationPhase.running ? 'running' : 'stopped',
      if (taskPhase == OperationPhase.succeeded) 'exitstatus': 'OK',
      if (taskPhase == OperationPhase.failed)
        'exitstatus': 'Synthetic confidential server detail',
    };
  }
}

GuestOperation fixtureOperation({
  OperationPhase phase = OperationPhase.accepted,
}) {
  final target = GuestTarget(
    fixtureConnection().id,
    'alpha',
    GuestKind.vm,
    100,
  );
  return GuestOperation(
    id: 'op-${List.filled(32, 'b').join()}',
    target: target,
    guestName: 'Atlas',
    serverName: 'Test server',
    action: GuestAction.shutdown,
    phase: phase,
    submittedAt: DateTime.utc(2026),
    fingerprint: fixturePin,
    routes: [fixtureConnection().primary.url],
    taskId: fixtureTask(target, GuestAction.shutdown),
  );
}
