import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';

/// Read-only native node-shell contract check. No installer command, guest
/// action, file write, credential output, or journal reservation is performed.
Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    const MaterialApp(
      home: Scaffold(
        body: Center(child: Text('Read-only installer transport check')),
      ),
    ),
  );
  final container = ProviderContainer();
  final lease = Object();
  InstallationShell? shell;
  try {
    await container.read(liveConnectionProvider.notifier).restore();
    final live = container.read(liveConnectionProvider);
    debugPrint(
      'PROXMIE_INSTALLER_NATIVE IDENTITY password=${live.saved?.authenticationMethod == AuthenticationMethod.password} rootPam=${live.saved?.username == 'root@pam'}',
    );
    final verification = live.verification;
    if (!live.connected || verification == null) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Sign in inside Proxmie, then rerun the native check.',
      );
    }
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    for (
      var n = 0;
      n < 60 && !container.read(liveInventoryProvider).fresh;
      n++
    ) {
      await Future<void>.delayed(const Duration(milliseconds: 500));
    }
    final inventory = container.read(liveInventoryProvider).snapshot;
    final nodes = inventory?.nodes
        .where((n) => n.status == NodeStatus.online)
        .toList();
    if (nodes == null || nodes.isEmpty) throw const FormatException();
    final authentication = await container
        .read(liveConnectionProvider.notifier)
        .authenticationForRequest(verification);
    final transport = container.read(proxmoxClientProvider).transport;
    if (transport is! NodeShellTransport) throw const FormatException();
    shell = await NodeShell.open(
      transport: transport as NodeShellTransport,
      sockets: container.read(consoleSocketFactoryProvider),
      verification: verification,
      authentication: authentication,
      node: nodes.first.name,
    );
    final result = jsonDecode(
      await shell.run(r'''
set -euo pipefail
test "$(id -u)" = 0
test "$(uname -m)" = x86_64
v=$(pveversion | cut -d/ -f2); case "$v" in 8.*|9.*) ;; *) exit 1;; esac
for c in pct pvesh pvesm python3 systemd-run sha256sum flock base64; do command -v "$c" >/dev/null; done
printf '{"root":true,"architecture":"x86_64","commands":true}\n'
'''),
    );
    if (result is! Map ||
        result['root'] != true ||
        result['architecture'] != 'x86_64' ||
        result['commands'] != true) {
      throw const FormatException();
    }
    await SecureInstallationStore().load();
    final largeResult = jsonDecode(
      await shell.run(
        '${'# read-only upload contract check\n' * 500}printf \'{"upload":true}\'\n',
      ),
    );
    if (largeResult is! Map || largeResult['upload'] != true) {
      throw const FormatException();
    }
    debugPrint(
      'PROXMIE_INSTALLER_NATIVE PASS pinned root node shell, split protocol, structured read-only result, journal read; no installation submitted',
    );
  } catch (error) {
    debugPrint(
      'PROXMIE_INSTALLER_NATIVE FAIL ${error is ConnectionFailure ? error.problem.name : 'contract'}',
    );
  } finally {
    await shell?.close();
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, false);
    container.dispose();
  }
}
