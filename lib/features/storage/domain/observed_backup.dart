import 'dart:convert';
import 'package:crypto/crypto.dart';

enum ObservedBackupResult { running, succeeded, warning, failed, unknown }

/// External read-only task evidence, never a power-operation journal entry.
class ObservedBackup {
  const ObservedBackup({
    required this.taskId,
    required this.node,
    required this.startedAt,
    required this.result,
    this.guestId,
    this.endedAt,
    this.verified = false,
  });
  final String taskId, node;
  final int? guestId;
  final DateTime startedAt;
  final DateTime? endedAt;
  final ObservedBackupResult result;
  final bool verified;
  // UPIDs contain the initiating user. Only a hash enters persisted history.
  String get source => 'backup:${sha256.convert(utf8.encode(taskId))}';
  int? get durationSeconds => endedAt?.difference(startedAt).inSeconds;
}

class BackupTaskPage {
  const BackupTaskPage(this.tasks, this.rowCount, {this.partial = false});
  final List<ObservedBackup> tasks;
  final int rowCount;
  final bool partial;
}

class BackupCoverage {
  const BackupCoverage({
    required this.node,
    required this.from,
    required this.through,
    required this.complete,
  });
  final String node;
  final DateTime from, through;

  /// All pages drained, no parse/status failures and effective node audit access.
  final bool complete;
}
