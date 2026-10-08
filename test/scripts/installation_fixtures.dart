import 'dart:async';

import 'package:proxmie/features/scripts/data/installation_runner.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';

const installSettings = InstallationSettings(
  node: 'alpha',
  vmid: 900,
  hostname: 'adguard-test',
  template: 'local:vztmpl/debian-13-standard_13.1-1_amd64.tar.zst',
  storage: 'local',
  bridge: 'vmbr0',
);
InstallationRecord installRecord({
  InstallationPhase phase = InstallationPhase.uncertain,
}) => InstallationRecord(
  id: 'install-${'a' * 32}',
  connectionId: 'server-${'a' * 32}',
  fingerprint: 'a' * 64,
  routes: const ['https://primary.example:8006'],
  adapterSlug: 'adguard',
  runnerDigest: InstallationRunner.codeDigest(InstallationAdapters.all.first),
  settings: installSettings,
  submittedAt: DateTime.utc(2026, 10, 8),
  phase: phase,
);

class MemoryInstallationStore implements InstallationStore {
  String? raw;
  bool failSave = false;
  final List<String> events;
  MemoryInstallationStore({List<String>? events}) : events = events ?? [];
  @override
  Future<List<InstallationRecord>> load() async =>
      raw == null ? [] : SecureInstallationStore.decode(raw!);
  @override
  Future<void> save(List<InstallationRecord> records) async {
    events.add('store:${records.isEmpty ? 'empty' : records.first.phase.name}');
    if (failSave) throw SecureInstallationStore.failure;
    raw = SecureInstallationStore.encode(records);
  }
}

class FixtureInstallationShell implements InstallationShell {
  FixtureInstallationShell(this.events);
  final List<String> events;
  final commands = <String>[];
  bool closed = false, failLaunch = false, failPreflight = false;
  String? status, targetFacts;
  Completer<String>? pendingLaunch, pendingPreflight;
  @override
  Future<String> run(String script) async {
    commands.add(script);
    if (script.contains('PROXMIE_TARGET')) return targetFacts ?? '{}';
    if (script.contains('PROXMIE_DIRECTORY')) {
      events.add('launch');
      if (failLaunch) throw NodeShell.failure;
      return pendingLaunch?.future ?? '{"accepted":true}';
    }
    if (script.contains('PROXMIE_PREFLIGHT')) {
      events.add('preflight');
      if (failPreflight) throw NodeShell.failure;
      return pendingPreflight?.future ??
          '{"preflight":"ok","architecture":"x86_64"}';
    }
    events.add('status');
    return status ?? '{}';
  }

  @override
  Future<void> close() async {
    closed = true;
  }
}
