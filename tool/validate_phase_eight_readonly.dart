// flutter run -d macos -t tool/validate_phase_eight_readonly.dart
// Normal app/providers and the existing saved profile. GET observations only.
// Reports counts/closed state names; never emits endpoints, UPIDs or credentials.
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:proxmie/features/storage/application/backup_observer.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final container = ProviderContainer();
  runApp(
    UncontrolledProviderScope(container: container, child: const ProxmieApp()),
  );
  var passed = false;
  try {
    final deadline = DateTime.now().add(const Duration(seconds: 90));
    while (DateTime.now().isBefore(deadline)) {
      await Future<void>.delayed(const Duration(seconds: 1));
      final live = container.read(liveConnectionProvider);
      final backup = container.read(backupObserverProvider);
      if (live.saved == null && !live.busy) continue;
      if (backup.fresh &&
          !backup.loading &&
          backup.tasks.isNotEmpty &&
          backup.tasks.every((t) => t.verified)) {
        passed = true;
        break;
      }
    }
    final live = container.read(liveConnectionProvider);
    final inventory = container.read(liveInventoryProvider);
    final backup = container.read(backupObserverProvider);
    final history = container.read(notificationHistoryProvider);
    final operations = container.read(operationsProvider);
    final persisted = await container.read(notificationStoreProvider).load();
    final outcomes = <String, int>{};
    for (final t in backup.tasks) {
      final label = '${t.result.name}/${t.verified ? 'exact' : 'unverified'}';
      outcomes[label] = (outcomes[label] ?? 0) + 1;
    }
    stdout.writeln(
      'Phase 8 native read check: version=${live.verification?.version}, connected=${live.connected}, inventoryFresh=${inventory.fresh}, nodes=${inventory.snapshot?.nodes.length}, guests=${inventory.snapshot?.guests.length}, tasks=${backup.tasks.length}, outcomes=$outcomes, auditedWindows=${backup.coverage.where((c) => c.complete).length}, failure=${backup.failure?.problem.name ?? 'none'}, historyReady=${history.ready}, storedEvents=${persisted.events.length}, backupEvents=${persisted.events.where((e) => e.code.category == NoticeCategory.backups).length}, powerRecords=${operations.entries.length}, pendingPower=${operations.entries.where((e) => e.blocksTarget).length}.',
    );
    container.read(appRouterProvider).go('/home/notifications');
    if (!passed || !history.ready || backup.tasks.any((t) => !t.verified)) {
      passed = false;
    }
  } catch (error) {
    stdout.writeln('Phase 8 native read check failed (${error.runtimeType}).');
  }
  stdout.writeln('Phase 8 native read validation ${passed ? 'PASS' : 'FAIL'}.');
  // Leave the app available for inspection; the host stops this developer run.
}
