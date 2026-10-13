// Debug-only Android validation against the user-designated guest. Secrets
// remain inside the normal app providers; receipts contain no URLs or payloads.
import 'dart:async';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/core/navigation/app_router.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  if (!kDebugMode || !Platform.isAndroid) {
    throw StateError('Android debug validation only');
  }
  const stage = String.fromEnvironment(
    'MANAGEMENT_STAGE',
    defaultValue: 'inspect',
  );
  final container = ProviderContainer();
  runApp(
    UncontrolledProviderScope(container: container, child: const ProxmieApp()),
  );
  try {
    final deadline = DateTime.now().add(const Duration(seconds: 90));
    while (DateTime.now().isBefore(deadline)) {
      if (container.read(liveConnectionProvider).connected &&
          container.read(liveInventoryProvider).snapshot != null &&
          container.read(guestManagementProvider).ready) {
        break;
      }
      await Future<void>.delayed(const Duration(seconds: 1));
    }
    final live = container.read(liveConnectionProvider);
    final inventory = container.read(liveInventoryProvider).snapshot;
    if (!live.connected || inventory == null) {
      throw StateError('Connection unavailable');
    }
    final guests = inventory.guests
        .where((g) => g.kind == GuestKind.container && g.id == 100)
        .toList();
    if (guests.length != 1) throw StateError('Designated guest unavailable');
    final target = GuestTarget.fromGuest(guests.single);
    final controller = container.read(guestManagementProvider.notifier);
    final config = await controller.read(target);
    debugPrint(
      'MANAGEMENT Android read PASS LXC100 tempTag=${config.config['tags'].toString().contains('proxmie-test')} records=${container.read(guestManagementProvider).entries.map((e) => e.phase.name).take(4).join(',')}  status=${config.status['status']} cores=${config.config['cores']} memoryMiB=${config.config['memory']} disks=${config.disks.map((k, v) => MapEntry(k, v ~/ 1073741824))}',
    );
    container.read(appRouterProvider).go('/guests/container-100');
    if (stage == 'edit') {
      final old = (config.config['tags'] ?? '').toString();
      final tags = old.isEmpty ? 'proxmie-test' : '$old;proxmie-test';
      await _change(container, target, GuestChangeKind.edit, {'tags': tags});
      await _change(container, target, GuestChangeKind.edit, {'tags': old});
      final restored = await controller.read(target);
      if ((restored.config['tags'] ?? '') != old) {
        throw StateError('Tags were not restored');
      }
      debugPrint(
        'MANAGEMENT Android edit PASS real save/readback and original tags restored',
      );
    } else if (stage == 'reboot') {
      final inventoryController = container.read(
        liveInventoryProvider.notifier,
      );
      final lease = Object();
      inventoryController.setMonitoring(lease, true);
      await inventoryController.refresh();
      final power = container.read(operationsProvider.notifier);
      final ticket = await power.prepare(target, GuestAction.reboot);
      await power.submit(ticket);
      final operation = container.read(operationsProvider).entries.first;
      for (var i = 0; i < 80; i++) {
        await power.check(operation.id);
        final record = container
            .read(operationsProvider)
            .entries
            .firstWhere((e) => e.id == operation.id);
        if (record.phase == OperationPhase.succeeded) break;
        if ({
          OperationPhase.failed,
          OperationPhase.rejected,
        }.contains(record.phase)) {
          throw StateError('Reboot failed');
        }
        await Future<void>.delayed(const Duration(seconds: 2));
      }
      await power.restore();
      final record = container
          .read(operationsProvider)
          .entries
          .firstWhere((e) => e.id == operation.id);
      if (record.phase != OperationPhase.succeeded ||
          record.action != GuestAction.reboot ||
          (await controller.read(target)).status['status'] != 'running') {
        throw StateError('Reboot outcome unconfirmed');
      }
      inventoryController.setMonitoring(lease, false);
      debugPrint(
        'MANAGEMENT Android reboot PASS LXC100; exact successful vzreboot task, durable receipt and running state verified',
      );
    } else if (stage == 'backup') {
      final candidates =
          inventory.storages
              .where((s) => s.target.node == target.node && s.supportsBackups)
              .toList()
            ..sort((a, b) => (b.free ?? 0).compareTo(a.free ?? 0));
      String? destination;
      for (final mount in candidates) {
        if ((await controller.destination(
          target,
          mount.target.storage,
        )).permitted) {
          destination = mount.target.storage;
          break;
        }
      }
      if (destination == null) {
        throw StateError('No permitted backup destination');
      }
      await _change(container, target, GuestChangeKind.backup, {
        'vmid': '100',
        'storage': destination,
        'mode': 'snapshot',
        'compress': 'zstd',
        'remove': 0,
      });
      debugPrint(
        'MANAGEMENT Android backup PASS LXC100 destination=$destination; exact successful vzdump task; no pruning or schedule change',
      );
      container.read(appRouterProvider).go('/home/backups?guest=container-100');
    } else if (stage == 'snapshots') {
      final snapshots = await controller.snapshots(target);
      debugPrint(
        'MANAGEMENT Android snapshot capability=${snapshots.canCreate} existing=${snapshots.entries.length}',
      );
      if (!snapshots.canCreate) {
        throw StateError('Storage does not support snapshots');
      }
      final name = 'proxmie_${DateTime.now().millisecondsSinceEpoch ~/ 1000}';
      final original = (config.config['tags'] ?? '').toString();
      await _change(container, target, GuestChangeKind.snapshot, {
        'snapname': name,
        'description': 'Android validation before tag edit',
      });
      final changed = original.isEmpty
          ? 'proxmie-rollback-check'
          : '$original;proxmie-rollback-check';
      await _change(container, target, GuestChangeKind.edit, {'tags': changed});
      await _change(container, target, GuestChangeKind.rollback, {
        'snapname': name,
        'start': 0,
      });
      final restored = await controller.read(target);
      if ((restored.config['tags'] ?? '') != original ||
          restored.status['status'] != 'stopped') {
        throw StateError('Rollback verification failed');
      }
      debugPrint(
        'MANAGEMENT Android rollback PASS original tags restored and guest stopped',
      );
      final inventoryController = container.read(
        liveInventoryProvider.notifier,
      );
      final lease = Object();
      inventoryController.setMonitoring(lease, true);
      await inventoryController.refresh();
      final power = container.read(operationsProvider.notifier);
      final start = await power.prepare(target, GuestAction.start);
      await power.submit(start);
      final operation = container.read(operationsProvider).entries.first;
      for (var i = 0; i < 40; i++) {
        await power.check(operation.id);
        if (container
                .read(operationsProvider)
                .entries
                .firstWhere((e) => e.id == operation.id)
                .phase ==
            OperationPhase.succeeded) {
          break;
        }
        await Future<void>.delayed(const Duration(seconds: 2));
      }
      inventoryController.setMonitoring(lease, false);
      if ((await controller.read(target)).status['status'] != 'running') {
        throw StateError('Original running state not restored');
      }
      debugPrint(
        'MANAGEMENT Android snapshots PASS snapshot=$name; original running state restored',
      );
      container.read(appRouterProvider).go('/home/backups?guest=container-100');
    } else if (stage == 'grow') {
      final disk = config.disks.entries.firstWhere((e) => e.key == 'rootfs');
      final size = (disk.value / 1073741824).ceil() + 1;
      await _change(container, target, GuestChangeKind.grow, {
        'disk': disk.key,
        'size': '${size}G',
      });
      debugPrint('MANAGEMENT Android grow PASS LXC100 rootfs totalGiB=$size');
    } else if (stage != 'inspect') {
      throw StateError('Unknown validation stage');
    }
    debugPrint('MANAGEMENT Android $stage PASS');
  } catch (e) {
    debugPrint(
      'MANAGEMENT Android $stage FAIL ${e.runtimeType}${e is ConnectionFailure ? ': ${e.problem.name} ${e.message}' : ''}',
    );
  }
}

Future<void> _change(
  ProviderContainer container,
  GuestTarget target,
  GuestChangeKind kind,
  Map<String, Object?> body,
) async {
  final controller = container.read(guestManagementProvider.notifier);
  final ticket = await controller.prepare(target, kind, body);
  final oldIds = container
      .read(guestManagementProvider)
      .entries
      .map((e) => e.id)
      .toSet();
  await controller.submit(ticket);
  if (container
      .read(guestManagementProvider)
      .entries
      .every((e) => oldIds.contains(e.id))) {
    throw StateError("No submission record");
  }
  final record = container.read(guestManagementProvider).entries.first;
  final deadline = DateTime.now().add(const Duration(minutes: 3));
  while (DateTime.now().isBefore(deadline)) {
    await controller.check(record.id);
    final value = container
        .read(guestManagementProvider)
        .entries
        .firstWhere((e) => e.id == record.id);
    if (value.phase == OperationPhase.succeeded) return;
    if ({
      OperationPhase.failed,
      OperationPhase.rejected,
      OperationPhase.uncertain,
    }.contains(value.phase)) {
      throw StateError('Outcome ${value.phase.name}');
    }
    await Future<void>.delayed(const Duration(seconds: 3));
  }
  throw StateError('Task still active');
}
