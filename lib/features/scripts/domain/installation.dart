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
    this.target = ScriptTarget.createLxc,
    this.sourcePath,
    this.withdrawn = false,
  });
  static const sourceRevision = '5e8e2ef4770f405f8b6896f80e4df081dcf8e216';
  static const reviewedCoreRevision =
      '57a75ec8a05b8e4a9f8ef12acb7c30512ec2d831';
  static const runnerRevision = 'proxmie-debian-lxc-3';
  final String slug, name, applicationVersion, artifactUrl, artifactSha256;
  final String service, applicationLicense;
  final int port;
  final bool withdrawn;
  final ScriptTarget target;
  final String? sourcePath;
  String get revision => target == ScriptTarget.createLxc
      ? runnerRevision
      : 'proxmie-selected-targets-1';
  String get downloadTrust => target == ScriptTarget.host
      ? 'No download or package installation; only the reviewed runtime policy setting is applied.'
      : target == ScriptTarget.guestAddon
      ? 'The Debian Glances package was reviewed and hashed from deb.debian.org. Its dependencies remain signed-repository packages; no independent publisher signature check is claimed.'
      : 'Release checksum reviewed from GitHub metadata; no independent publisher signature is claimed. Existing LXC templates retain their operator-managed provenance.';
  String get acceptanceNote => target == ScriptTarget.createLxc
      ? slug == 'adguard'
            ? 'Installation and app restart recovery verified on Android and macOS with Proxmox VE 9.2.3. Partial failures independently verified on Android. Review the new LXC before installing.'
            : 'Installation and app restart recovery verified on Android and macOS with Proxmox VE 9.2.3. Review the new LXC before installing.'
      : target == ScriptTarget.guestAddon
      ? 'Existing-LXC installation and app restart recovery verified on macOS with Proxmox VE 9.2.3. Android live acceptance remains pending. Review the exact target and effects before submitting.'
      : 'Reviewed adapter with automated validation. Live ${target == ScriptTarget.createVm
            ? 'VM preparation'
            : target == ScriptTarget.host
            ? 'host changes'
            : 'existing-LXC installation'} acceptance remains pending. Review the exact target and effects before submitting.';
  String get resourceNote => target == ScriptTarget.createVm
      ? '2 CPU · 4096 MiB memory · 32 GiB disk (defaults); 1 CPU minimum'
      : target == ScriptTarget.createLxc
      ? '1 CPU · 512 MiB memory · 2 GiB disk (minimum and default)'
      : target == ScriptTarget.guestAddon
      ? 'Existing running LXC · 1 GiB free disk reserve'
      : 'Existing CPU frequency policies; no guest resources';
  String get environmentNote => target == ScriptTarget.host
      ? 'Proxmox VE 8 / 9 · x86_64 · supported cpufreq policies'
      : target == ScriptTarget.createVm
      ? 'Proxmox VE 8 / 9 · x86_64 · pinned HAOS 18.3 appliance'
      : 'Proxmox VE 8 / 9 · Debian 13 amd64 ${target == ScriptTarget.guestAddon ? 'LXC' : 'template'}';
  String get lifecycleNote => switch (target) {
    ScriptTarget.createVm =>
      'images storage · active bridge / VLAN · q35 / OVMF · never starts, on-boot off',
    ScriptTarget.guestAddon =>
      'Preserves guest power/configuration · installs and enables loopback-only Glances server',
    ScriptTarget.host =>
      'Runtime CPU governor only · no reboot, service restart or crontab',
    _ =>
      'rootdir storage · active bridge · IPv4 DHCP or static / VLAN · temporary startup; finishes stopped, on-boot off',
  };
  String get creationNote => target == ScriptTarget.createVm
      ? 'Proxmie creates one exact VM and imports its pinned appliance disk. No upstream creation script is executed.'
      : 'Proxmie creates one exact LXC through its reviewed node runner, then runs a guest-only installer. The upstream creation script is not executed.';
  Uri get reviewedSource => Uri.https(
    'github.com',
    '/community-scripts/ProxmoxVE/blob/$sourceRevision/${sourcePath ?? 'install/$slug-install.sh'}',
  );
  List<String> get requirements => [
    environmentNote,
    'root@pam password sign-in · Sys.Console · Android / macOS',
    resourceNote,
    lifecycleNote,
    if (target == ScriptTarget.createVm)
      '6 GiB free staging space on /var/lib; qm, qemu-img, xz, curl',
    if (target == ScriptTarget.createLxc)
      'Unprivileged LXC · no nesting or device passthrough',
    if (target == ScriptTarget.guestAddon)
      'Unprivileged, running Debian 13 amd64 LXC; no existing Glances; backup/recovery reviewed; LXC 100 excluded',
    if (target != ScriptTarget.host)
      'Internet access to the reviewed artifact and signed Debian repositories where needed',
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
    InstallationAdapter(
      slug: 'haos-vm',
      name: 'Home Assistant OS',
      applicationVersion: '18.3',
      artifactUrl:
          'https://github.com/home-assistant/operating-system/releases/download/18.3/haos_ova-18.3.qcow2.xz',
      artifactSha256:
          'fae6a728768cc10aff60d4820bfcd40d64cd77fab82c8bd92af13b3d9d414090',
      port: 8123,
      service: '',
      applicationLicense: 'Apache-2.0; image components retain their licenses',
      target: ScriptTarget.createVm,
      sourcePath: 'vm/haos-vm.sh',
    ),
    InstallationAdapter(
      slug: 'glances',
      name: 'Glances (Debian local server)',
      applicationVersion: '4.3.1',
      artifactUrl:
          'https://deb.debian.org/debian/pool/main/g/glances/glances_4.3.1+dfsg-1_all.deb',
      artifactSha256:
          '1e9962adc51351147c4d399056eb2b919bd9ec9ff16d69864a3fd0c062f38435',
      port: 61209,
      service: 'glances',
      applicationLicense: 'LGPL-3.0; Debian packaging LGPL-3.0-or-later',
      target: ScriptTarget.guestAddon,
      sourcePath: 'tools/addon/glances.sh',
    ),
    InstallationAdapter(
      slug: 'scaling-governor',
      name: 'CPU scaling governor',
      applicationVersion: 'runtime setting',
      artifactUrl: '',
      artifactSha256: '',
      port: 0,
      service: '',
      applicationLicense: 'MIT',
      target: ScriptTarget.host,
      sourcePath: 'tools/pve/scaling-governor.sh',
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
        entry.target != adapter.target ||
        entry.status != UpstreamScriptStatus.listed ||
        !entry.platforms.contains('pve') ||
        (entry.executesOn.any((p) => {'pbs', 'pdm', 'pmg'}.contains(p)) &&
            !entry.executesOn.contains('pve'))) {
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
    final path = adapter.target == ScriptTarget.createLxc
        ? 'ct/${adapter.slug}.sh'
        : adapter.sourcePath!;
    final raw =
        source.host == 'raw.githubusercontent.com' &&
        source.path == '/community-scripts/ProxmoxVE/main/$path';
    final github =
        source.host == 'github.com' &&
        source.path == '/community-scripts/ProxmoxVE/blob/main/$path';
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
  }) : target = ScriptTarget.createLxc,
       targetDigest = '',
       governor = '',
       backupConfirmed = false;
  const InstallationSettings.vm({
    required this.node,
    required this.vmid,
    required this.hostname,
    required this.storage,
    required this.bridge,
    this.cores = 2,
    this.memoryMiB = 4096,
    this.diskGiB = 32,
    this.vlan,
  }) : target = ScriptTarget.createVm,
       template = '',
       ipv4 = 'dhcp',
       gateway = '',
       targetDigest = '',
       governor = '',
       backupConfirmed = false;
  const InstallationSettings.addon({
    required this.node,
    required this.vmid,
    required this.hostname,
    required this.targetDigest,
    required this.backupConfirmed,
  }) : target = ScriptTarget.guestAddon,
       template = '',
       storage = '',
       bridge = '',
       cores = 1,
       memoryMiB = 512,
       diskGiB = 2,
       ipv4 = 'dhcp',
       gateway = '',
       vlan = null,
       governor = '';
  const InstallationSettings.host({
    required this.node,
    required this.governor,
    required this.targetDigest,
  }) : target = ScriptTarget.host,
       vmid = 0,
       hostname = '',
       template = '',
       storage = '',
       bridge = '',
       cores = 1,
       memoryMiB = 512,
       diskGiB = 2,
       ipv4 = 'dhcp',
       gateway = '',
       vlan = null,
       backupConfirmed = false;
  final ScriptTarget target;
  final String targetDigest, governor;
  final bool backupConfirmed;
  final String node, hostname, template, storage, bridge, ipv4, gateway;
  final int vmid, cores, memoryMiB, diskGiB;
  final int? vlan;
  static const invalid = ConnectionFailure(
    ConnectionProblem.response,
    'Review the installer options. Use a new ID, Debian 13 amd64 template, valid resources, and a supported IPv4 network.',
  );
  void validate() {
    if (!StorageTarget.validSegment(node) || node.length > 64) throw invalid;
    if (target == ScriptTarget.host) {
      if (!RegExp(r'^[a-f0-9]{64}$').hasMatch(targetDigest) ||
          !governors.contains(governor)) {
        throw invalid;
      }
      return;
    }
    if (target == ScriptTarget.guestAddon) {
      if (vmid <= 100 ||
          vmid > 999999999 ||
          hostname.isEmpty ||
          hostname.length > 64 ||
          !RegExp(r'^[a-zA-Z0-9_.-]+$').hasMatch(hostname) ||
          !RegExp(r'^[a-f0-9]{64}$').hasMatch(targetDigest) ||
          !backupConfirmed) {
        throw invalid;
      }
      return;
    }
    if (!StorageTarget.validSegment(node) ||
        node.length > 64 ||
        vmid < 100 ||
        vmid > 999999999 ||
        !RegExp(r'^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$').hasMatch(hostname) ||
        (target == ScriptTarget.createLxc &&
            !RegExp(
              r'^[A-Za-z0-9][A-Za-z0-9_.-]*:vztmpl/debian-13-standard_[A-Za-z0-9_.+~-]+_amd64\.tar\.(?:zst|gz|xz)$',
            ).hasMatch(template)) ||
        !StorageTarget.validSegment(storage) ||
        storage.length > 64 ||
        !StorageTarget.validSegment(bridge) ||
        bridge.length > 64 ||
        cores < 1 ||
        cores > 128 ||
        memoryMiB < (target == ScriptTarget.createVm ? 4096 : 512) ||
        memoryMiB > 1048576 ||
        diskGiB < (target == ScriptTarget.createVm ? 32 : 2) ||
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

  static const governors = {
    'performance',
    'powersave',
    'schedutil',
    'ondemand',
    'conservative',
    'userspace',
  };
  String get targetLabel => switch (target) {
    ScriptTarget.host => 'Node $node',
    ScriptTarget.createVm => '$node · VM $vmid · $hostname',
    _ => '$node · LXC $vmid · $hostname',
  };
  String get completedNote => switch (target) {
    ScriptTarget.createVm =>
      'The pinned appliance disk and VM configuration were verified. The VM is stopped with on-boot disabled. Start it separately for first-boot setup; Home Assistant readiness has not been verified.',
    ScriptTarget.guestAddon =>
      'The pinned Glances package, exact version, active service and loopback listener were verified. The existing LXC remains running. Open its console to use Glances. Its server listens only inside the guest on 127.0.0.1:61209; no web UI is installed.',
    ScriptTarget.host =>
      'Every reviewed CPU policy reported the selected governor. This runtime setting can be changed by other host services and resets according to host policy after reboot.',
    _ =>
      'The service and HTTP response were verified during installation. The guest finished stopped with on-boot disabled.',
  };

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
    if (target != ScriptTarget.createLxc) ...{
      'target': target.name,
      'targetDigest': targetDigest,
      'governor': governor,
      'backupConfirmed': backupConfirmed,
    },
  };
  factory InstallationSettings.fromJson(Map<String, dynamic> json) {
    final target = json['target'] == null
        ? ScriptTarget.createLxc
        : ScriptTarget.values.byName(json['target'] as String);
    if (target != ScriptTarget.createLxc) {
      final settings = switch (target) {
        ScriptTarget.createVm => InstallationSettings.vm(
          node: json['node'] as String,
          vmid: json['vmid'] as int,
          hostname: json['hostname'] as String,
          storage: json['storage'] as String,
          bridge: json['bridge'] as String,
          cores: json['cores'] as int,
          memoryMiB: json['memoryMiB'] as int,
          diskGiB: json['diskGiB'] as int,
          vlan: json['vlan'] as int?,
        ),
        ScriptTarget.guestAddon => InstallationSettings.addon(
          node: json['node'] as String,
          vmid: json['vmid'] as int,
          hostname: json['hostname'] as String,
          targetDigest: json['targetDigest'] as String,
          backupConfirmed: json['backupConfirmed'] as bool,
        ),
        ScriptTarget.host => InstallationSettings.host(
          node: json['node'] as String,
          governor: json['governor'] as String,
          targetDigest: json['targetDigest'] as String,
        ),
        _ => throw invalid,
      };
      settings.validate();
      if (jsonEncode(settings.toJson()) != jsonEncode(json)) throw invalid;
      return settings;
    }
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
  List<String> review(InstallationAdapter adapter) =>
      target == ScriptTarget.createLxc
      ? [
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
        ]
      : [
          '${adapter.name} ${adapter.applicationVersion} → $targetLabel',
          if (target == ScriptTarget.createVm) ...[
            '$cores CPU · $memoryMiB MiB memory · $diskGiB GiB disk on $storage',
            'Pinned HAOS qcow2 image; q35, OVMF, 4 MiB EFI without pre-enrolled keys, virtio-scsi, serial socket, guest agent enabled.',
            'Network: virtio on $bridge${vlan == null ? '' : ' · VLAN $vlan'}; DHCP is configured by HAOS.',
            'One exact VM is created, its disk imported and expanded. Never starts; on-boot disabled.',
            'SHA-256 verifies the appliance image. Application readiness requires a separate first boot.',
          ],
          if (target == ScriptTarget.guestAddon) ...[
            'Changes only the exact running, unprivileged Debian 13 amd64 LXC with the reviewed configuration digest.',
            'Backup / recovery reviewed. Installs the pinned Debian Glances package and signed-repository dependencies. The package creates a glances system account and enables its loopback-only service.',
            'CLI and local XML-RPC server only; no web UI, external listener, optional apps, shell profile edits or guest power changes.',
          ],
          if (target == ScriptTarget.host) ...[
            'Sets $governor on every reviewed CPU frequency policy on $node.',
            'Changes CPU power/performance immediately. No reboot, service restart, crontab, package installation or persistence.',
            'Records the previous per-policy values privately on the node. If only some writes succeed, the result stays failed; inspect and restore those values manually.',
          ],
          'Disconnect does not cancel the detached run. A failure can leave partial changes; there is no automatic retry, rollback or deletion.',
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
