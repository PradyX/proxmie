import 'dart:async';
import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/storage/data/restore_store.dart';
import 'package:proxmie/features/storage/domain/restore.dart';
import '../inventory/fixtures.dart';

List<Map<String, Object?>> backupFixture() => [
  {
    'volid': 'local:backup/synthetic-100.vma.zst',
    'content': 'backup',
    'vmid': 100,
    'ctime': 1790899200,
    'size': 4 * 1073741824,
    'format': 'vma.zst',
    'protected': 1,
  },
  {
    'volid': 'local:backup/synthetic-101.tar.zst',
    'vmid': 101,
    'ctime': 1790812800,
    'approximate-size': 600 * 1048576,
    'format': 'tar.zst',
    'protected': 0,
  },
];

/// A working restore journal for tests, with the ordering events that prove a
/// reservation was written before the POST.
class MemoryRestoreStore implements RestoreStore {
  List<RestoreRecord> records = [];
  final events = <String>[];
  bool failSave = false;
  @override
  Future<List<RestoreRecord>> load() async =>
      SecureRestoreStore.decode(SecureRestoreStore.encode(records));
  @override
  Future<void> save(List<RestoreRecord> values) async {
    events.add('save:${values.isEmpty ? 'empty' : values.first.phase.name}');
    if (failSave) throw SecureRestoreStore.failure;
    records = SecureRestoreStore.decode(SecureRestoreStore.encode(values));
  }
}

/// One restore UPID, in the shape Proxmox writes for a restore task.
String restoreUpid({
  required RestoreKind kind,
  required int vmid,
  String node = 'alpha',
}) =>
    'UPID:$node:0000A1B2:0000C3D4:65F00000:${kind.taskType}:$vmid:fixture@pve:';

class StorageFixtureTransport extends InventoryFixtureTransport {
  Object? activityData = activityFixture();
  ConnectionProblem? activityFailure;
  int activityReads = 0;
  @override
  Future<Object?> backupTasks(
    ServerAddress address,
    RequestAuthentication token,
    CertificateDetails certificate,
    CancelToken cancellation,
  ) async {
    activityReads++;
    if (activityFailure != null) {
      throw ConnectionFailure(activityFailure!, 'Synthetic activity failure.');
    }
    return activityData;
  }

  Object? backupData = backupFixture();
  ConnectionProblem? backupReadFailure;
  Completer<Object?>? pendingBackups;
  final backupReads = <(String, String, String)>[];

  /// Shared with a test's store so a POST can be ordered against a save.
  List<String>? events;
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
    events?.add('post');
    return super.createGuest(
      address,
      token,
      certificate,
      cancellation,
      kind: kind,
      node: node,
      body: body,
    );
  }

  final backupGuestFilters = <int?>[];
  final backupCancellations = <CancelToken>[];
  int backupConcurrent = 0, maxBackupConcurrent = 0;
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
    backupReads.add((address.url, node, storage));
    backupGuestFilters.add(guestId);
    backupCancellations.add(cancellation);
    backupConcurrent++;
    if (backupConcurrent > maxBackupConcurrent) {
      maxBackupConcurrent = backupConcurrent;
    }
    try {
      if (backupReadFailure != null) {
        throw ConnectionFailure(
          backupReadFailure!,
          'Synthetic backup failure.',
        );
      }
      return pendingBackups == null ? backupData : await pendingBackups!.future;
    } finally {
      backupConcurrent--;
    }
  }
}

List<Map<String, Object?>> activityFixture() => [
  {
    'upid': 'UPID:alpha:synthetic1',
    'node': 'alpha',
    'type': 'vzdump',
    'id': '100',
    'starttime': 1790899200,
    'endtime': 1790899500,
    'status': 'OK',
  },
  {
    'upid': 'UPID:alpha:synthetic2',
    'node': 'alpha',
    'type': 'vzdump',
    'id': '',
    'starttime': 1790812800,
    'endtime': 1790812860,
    'status': 'Synthetic error text not retained',
  },
];
