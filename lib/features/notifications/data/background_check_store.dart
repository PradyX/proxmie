import 'dart:convert';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';

enum BackgroundCheckOutcome {
  checked,
  partial,
  signIn,
  unreachable,
  settings,
  failed,
}

class BackgroundCheckReport {
  const BackgroundCheckReport(this.connectionId, this.checkedAt, this.outcome);
  final String connectionId;
  final DateTime checkedAt;
  final BackgroundCheckOutcome outcome;
}

abstract interface class BackgroundCheckStore {
  Future<BackgroundCheckReport?> load();
  Future<void> save(BackgroundCheckReport report);
}

final backgroundCheckStoreProvider = Provider<BackgroundCheckStore>(
  (ref) => SecureBackgroundCheckStore(),
);
final backgroundCheckReportProvider = FutureProvider<BackgroundCheckReport?>(
  (ref) => ref.read(backgroundCheckStoreProvider).load(),
);

class SecureBackgroundCheckStore implements BackgroundCheckStore {
  static const key = 'proxmie.notification.background_check.v1';
  final _storage = PlatformSecureStorage.connectionRecords;
  @override
  Future<BackgroundCheckReport?> load() async {
    final raw = await _storage.read(key: key);
    if (raw == null) return null;
    final value = jsonDecode(raw);
    if (value is! Map ||
        value['schemaVersion'] != 1 ||
        value['connectionId'] is! String ||
        !RegExp(
          r'^server-[a-f0-9]{32}$',
        ).hasMatch(value['connectionId'] as String) ||
        value['checkedAt'] is! String ||
        DateTime.tryParse(value['checkedAt'] as String) == null ||
        value['outcome'] is! String ||
        !BackgroundCheckOutcome.values.any((o) => o.name == value['outcome'])) {
      throw const FormatException('Invalid background check');
    }
    return BackgroundCheckReport(
      value['connectionId'] as String,
      DateTime.parse(value['checkedAt'] as String),
      BackgroundCheckOutcome.values.byName(value['outcome'] as String),
    );
  }

  @override
  Future<void> save(BackgroundCheckReport report) async {
    // Preserve corrupt/future status records for recovery, as with other stores.
    await load();
    final raw = jsonEncode({
      'schemaVersion': 1,
      'connectionId': report.connectionId,
      'checkedAt': report.checkedAt.toUtc().toIso8601String(),
      'outcome': report.outcome.name,
    });
    await _storage.write(key: key, value: raw);
    if (await _storage.read(key: key) != raw) {
      throw const FormatException('Unverified background check');
    }
  }
}
