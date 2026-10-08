import 'dart:convert';

import 'package:crypto/crypto.dart';

import '../../connections/domain/live_connection.dart';
import '../../storage/domain/storage.dart';
import 'script_catalog.dart';

/// Executable support is curated in code; catalog refresh cannot approve code.
class InstallationAdapter {
  const InstallationAdapter({
    required this.slug,
    required this.name,
    required this.applicationVersion,
    required this.artifactUrl,
    required this.artifactSha256,
    required this.port,
    required this.service,
    required this.applicationLicense,
    this.withdrawn = false,
  });
  static const sourceRevision = '5e8e2ef4770f405f8b6896f80e4df081dcf8e216';
  static const reviewedCoreRevision =
      '57a75ec8a05b8e4a9f8ef12acb7c30512ec2d831';
  static const runnerRevision = 'proxmie-debian-lxc-2';
  final String slug, name, applicationVersion, artifactUrl, artifactSha256;
  final String service, applicationLicense;
  final int port;
  final bool withdrawn;
  String get acceptanceNote => slug == 'adguard'
      ? 'Installation, app restart recovery, and partial failures verified on Android with Proxmox VE 9.2.3. macOS live installation remains pending. Review the new LXC before installing.'
      : 'Source review and automated checks are complete. Live installation and app restart recovery remain pending. Use a new disposable LXC for testing.';
  Uri get reviewedSource => Uri.https(
    'github.com',
    '/community-scripts/ProxmoxVE/blob/$sourceRevision/install/$slug-install.sh',
  );
  List<String> get requirements => [
    'Proxmox VE 8 or 9 · x86_64 node',
    'root@pam password sign-in · Sys.Console',
    'Existing Debian 13 amd64 standard template',
    '1 CPU · 512 MiB memory · 2 GiB disk minimum',
    'Available rootdir storage and an active bridge',
    'Guest internet access to Debian and GitHub over HTTPS',
    'Unprivileged LXC · no nesting or device passthrough',
    'Starts temporarily to install; finishes stopped, on-boot disabled',
  ];
}

abstract final class InstallationAdapters {
  static const all = [
    InstallationAdapter(
      slug: 'adguard',
      name: 'AdGuard Home',
      applicationVersion: 'v0.107.79',
      artifactUrl:
          'https://github.com/AdguardTeam/AdGuardHome/releases/download/v0.107.79/AdGuardHome_linux_amd64.tar.gz',
      artifactSha256:
          'c48f4a43000665484c5ec28177de11a004759b620dae8f77b2aabefc9ef3687f',
      port: 3000,
      service: 'AdGuardHome',
      applicationLicense: 'GPL-3.0',
    ),
    InstallationAdapter(
      slug: 'ntfy',
      name: 'ntfy',
      applicationVersion: 'v2.29.0',
      artifactUrl:
          'https://github.com/binwiederhier/ntfy/releases/download/v2.29.0/ntfy_2.29.0_linux_amd64.deb',
      artifactSha256:
          'e2e693d6490e5d33ef4310a48cbd36f2b1c67cb5fc5cbb6a55d1118836d453c5',
      port: 80,
      service: 'ntfy',
      applicationLicense: 'Apache-2.0 / GPL-2.0',
    ),
  ];
  static InstallationAdapter? bySlug(String slug) {
    for (final adapter in all) {
      if (adapter.slug == slug) return adapter;
    }
    return null;
  }

  static InstallationAdapter? forEntry(CommunityScript entry) {
    final adapter = bySlug(entry.slug);
    if (adapter == null ||
        adapter.withdrawn ||
        entry.target != ScriptTarget.createLxc ||
        entry.status != UpstreamScriptStatus.listed ||
        !entry.platforms.contains('pve')) {
      return null;
    }
    final source = entry.source;
    if (source == null ||
        source.scheme != 'https' ||
        source.hasQuery ||
        source.hasFragment ||
        source.userInfo.isNotEmpty ||
        source.port != 443) {
      return null;
    }
    final raw =
        source.host == 'raw.githubusercontent.com' &&
        source.path ==
            '/community-scripts/ProxmoxVE/main/ct/${adapter.slug}.sh';
    final github =
        source.host == 'github.com' &&
        source.path ==
            '/community-scripts/ProxmoxVE/blob/main/ct/${adapter.slug}.sh';
    return raw || github ? adapter : null;
  }
}

/// No secret or command text is accepted as an installer option.
class InstallationSettings {
  const InstallationSettings({
    required this.node,
    required this.vmid,
    required this.hostname,
    required this.template,
    required this.storage,
    required this.bridge,
    this.cores = 1,
    this.memoryMiB = 512,
    this.diskGiB = 2,
    this.ipv4 = 'dhcp',
    this.gateway = '',
    this.vlan,
  });
  final String node, hostname, template, storage, bridge, ipv4, gateway;
  final int vmid, cores, memoryMiB, diskGiB;
  final int? vlan;
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'Review the installer options. Use a new ID, Debian 13 amd64 template, valid resources, and a supported IPv4 network.',
  );
  void validate() {
    if (!StorageTarget.validSegment(node) ||
        node.length > 64 ||
        vmid < 100 ||
        vmid > 999999999 ||
        !RegExp(r'^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$').hasMatch(hostname) ||
        !RegExp(
          r'^[A-Za-z0-9][A-Za-z0-9_.-]*:vztmpl/debian-13-standard_[A-Za-z0-9_.+~-]+_amd64\.tar\.(?:zst|gz|xz)$',
        ).hasMatch(template) ||
        !StorageTarget.validSegment(storage) ||
        storage.length > 64 ||
        !StorageTarget.validSegment(bridge) ||
        bridge.length > 64 ||
        cores < 1 ||
        cores > 128 ||
        memoryMiB < 512 ||
        memoryMiB > 1048576 ||
        diskGiB < 2 ||
        diskGiB > 4096 ||
        (vlan != null && (vlan! < 1 || vlan! > 4094))) {
      throw invalid;
    }
    if (ipv4 == 'dhcp') {
      if (gateway.isNotEmpty) throw invalid;
    } else {
      final parts = ipv4.split('/');
      final prefix = parts.length == 2 ? int.tryParse(parts[1]) : null;
      final address = parts.length == 2 ? _ip(parts[0]) : null;
      final gw = _ip(gateway);
      if (address == null ||
          gw == null ||
          prefix == null ||
          prefix < 1 ||
          prefix > 30) {
        throw invalid;
      }
      final mask = (0xffffffff << (32 - prefix)) & 0xffffffff;
      final network = address & mask,
          broadcast = network | (~mask & 0xffffffff);
      if ((gw & mask) != network ||
          address == network ||
          address == broadcast ||
          gw == network ||
          gw == broadcast ||
          gw == address) {
        throw invalid;
      }
    }
  }

  static int? _ip(String value) {
    final parts = value.split('.');
    if (parts.length != 4 ||
        parts.any((s) => !RegExp(r'^(0|[1-9][0-9]{0,2})$').hasMatch(s))) {
      return null;
    }
    final bytes = parts.map(int.parse).toList();
    if (bytes.any((b) => b > 255) ||
        bytes.first == 0 ||
        bytes.first == 127 ||
        bytes.first >= 224) {
      return null;
    }
    return bytes.fold<int>(0, (a, b) => (a << 8) | b);
  }

  String get net0 =>
      'name=eth0,bridge=$bridge,ip=$ipv4,ip6=manual${gateway.isEmpty ? '' : ',gw=$gateway'}${vlan == null ? '' : ',tag=$vlan'}';
  Map<String, Object?> toJson() => {
    'node': node,
    'vmid': vmid,
    'hostname': hostname,
    'template': template,
    'storage': storage,
    'bridge': bridge,
    'cores': cores,
    'memoryMiB': memoryMiB,
    'diskGiB': diskGiB,
    'ipv4': ipv4,
    'gateway': gateway,
    'vlan': vlan,
  };
  factory InstallationSettings.fromJson(Map<String, dynamic> json) {
    final settings = InstallationSettings(
      node: json['node'] as String,
      vmid: json['vmid'] as int,
      hostname: json['hostname'] as String,
      template: json['template'] as String,
      storage: json['storage'] as String,
      bridge: json['bridge'] as String,
      cores: json['cores'] as int,
      memoryMiB: json['memoryMiB'] as int,
      diskGiB: json['diskGiB'] as int,
      ipv4: json['ipv4'] as String,
      gateway: json['gateway'] as String,
      vlan: json['vlan'] as int?,
    );
    settings.validate();
    return settings;
  }
  String get digest =>
      sha256.convert(utf8.encode(jsonEncode(toJson()))).toString();
  List<String> review(InstallationAdapter adapter) => [
    '${adapter.name} ${adapter.applicationVersion} → $node / LXC $vmid ($hostname)',
    '$cores CPU · $memoryMiB MiB memory · $diskGiB GiB disk on $storage',
    'Template: $template',
    'Network: $bridge · $ipv4${gateway.isEmpty ? '' : ' · gateway $gateway'}${vlan == null ? '' : ' · VLAN $vlan'}',
    'Proxmie owns creation; no upstream guest-creation entry or shared engine is executed.',
    'Unprivileged · no nesting · no root password / SSH access configured',
    'Starts temporarily; verifies ${adapter.service} and HTTP, then shuts down. On-boot disabled.',
    'A failure can leave a partial or running container. Disconnect does not cancel installation.',
    'A private, one-run completion record is retained on this node; no raw terminal log is stored.',
    'Application archive is pinned and checked with SHA-256. Debian packages use signed repositories.',
    if (adapter.slug == 'adguard')
      'AdGuard initial setup is available on port 3000 after you start the guest.',
    if (adapter.slug == 'ntfy')
      'ntfy starts with its upstream local defaults. Configure authentication before exposing port 80.',
  ];
}

enum InstallationPhase {
  reserved,
  running,
  uncertain,
  failed,
  reviewed,
  complete,
}

class InstallationRecord {
  const InstallationRecord({
    required this.id,
    required this.connectionId,
    required this.fingerprint,
    required this.routes,
    required this.adapterSlug,
    required this.runnerDigest,
    required this.settings,
    required this.submittedAt,
    required this.phase,
    this.step = 'reserved',
  });
  final String id, connectionId, fingerprint, adapterSlug, runnerDigest, step;
  final List<String> routes;
  final InstallationSettings settings;
  final DateTime submittedAt;
  final InstallationPhase phase;
  bool get blocks => phase != InstallationPhase.complete;
  InstallationRecord withStatus(InstallationPhase phase, String step) =>
      InstallationRecord(
        id: id,
        connectionId: connectionId,
        fingerprint: fingerprint,
        routes: routes,
        adapterSlug: adapterSlug,
        runnerDigest: runnerDigest,
        settings: settings,
        submittedAt: submittedAt,
        phase: phase,
        step: step,
      );
}

class PreparedInstallation {
  const PreparedInstallation({
    required this.connectionId,
    required this.serverName,
    required this.verification,
    required this.adapter,
    required this.settings,
    required this.preparedAt,
    required this.runnerDigest,
  });
  final String connectionId, serverName, runnerDigest;
  final ConnectionVerification verification;
  final InstallationAdapter adapter;
  final InstallationSettings settings;
  final DateTime preparedAt;
}
