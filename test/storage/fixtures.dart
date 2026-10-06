import 'dart:async';
import 'package:dio/dio.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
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
