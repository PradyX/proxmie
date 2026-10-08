import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/data/installation_runner.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';
import 'package:proxmie/features/storage/domain/storage.dart';

// Opt-in native acceptance harness for the explicitly approved disposable
// AdGuard or ntfy pilot on proxmox. Never included in the normal app entrypoint.
// A debug app-private cache selector is consumed before an action. Restart
// defaults to read-only discovery; submit is never repeated automatically.
const _pilot = String.fromEnvironment(
  'PROXMIE_INSTALLER_PILOT',
  defaultValue: 'adguard',
);
const _authorized =
    (_pilot == 'adguard' &&
        bool.fromEnvironment('PROXMIE_ADGUARD_DISPOSABLE')) ||
    (_pilot == 'ntfy' && bool.fromEnvironment('PROXMIE_NTFY_DISPOSABLE'));
const _node = 'proxmox';
String get _hostname => 'proxmie-$_pilot-pilot';
String get _receiptName => _pilot == 'adguard'
    ? 'proxmie-installer-check.json'
    : 'proxmie-ntfy-check.json';
const _prefix = 'PROXMIE_INSTALLER_LIVE';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final label = ValueNotifier('Discovering disposable pilot options');
  runApp(
    MaterialApp(
      home: Scaffold(
        body: Center(
          child: ValueListenableBuilder(
            valueListenable: label,
            builder: (_, value, _) => Text(value),
          ),
        ),
      ),
    ),
  );
  final container = ProviderContainer();
  final lease = Object();
  ProviderSubscription<NodeDiscoveryState>? discoverySubscription;
  try {
    if (!{'adguard', 'ntfy'}.contains(_pilot)) throw const FormatException();
    debugPrint('$_prefix PILOT $_pilot');
    final cache = await getTemporaryDirectory();
    final selector = File('${cache.path}/proxmie-installer-check-mode');
    final receipt = File('${cache.path}/$_receiptName');
    final mode = await selector.exists()
        ? (await selector.readAsString()).trim()
        : 'discover';
    if (await selector.exists()) await selector.delete();
    if (!{
      'discover',
      'diagnose',
      'submit',
      'reconcile',
      'inspect',
      'shutdown-inspect',
      'apt-diagnose',
      'apt-diagnose-v4',
      'presence',
      'audit',
      'cleanup',
      'cleanup-stop',
      'addon-submit',
      'addon-reconcile',
      'addon-audit',
      'addon-stop',
      'expanded-discover',
    }.contains(mode)) {
      throw const FormatException();
    }
    if (mode.startsWith('apt-diagnose') && !_authorized) {
      throw const FormatException();
    }
    debugPrint('$_prefix MODE $mode');
    await container.read(liveConnectionProvider.notifier).restore();
    final live = container.read(liveConnectionProvider);
    if (!live.connected || live.verification == null) {
      throw live.failure ??
          const ConnectionFailure(
            ConnectionProblem.authentication,
            'Sign in inside Proxmie before the check.',
          );
    }
    debugPrint('$_prefix CONNECTED');
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    await _until(() => container.read(liveInventoryProvider).fresh);
    debugPrint('$_prefix INVENTORY fresh');
    final controller = container.read(installationsProvider.notifier);
    await controller.load();
    if (!container.read(installationsProvider).ready) {
      throw SecureInstallationStore.failure;
    }
    if (mode == 'discover' || mode == 'diagnose' || mode == 'submit') {
      discoverySubscription = container.listen(
        nodeDiscoveryProvider(_node),
        (_, _) {},
      );
      await _until(() => container.read(nodeDiscoveryProvider(_node)).ready);
      final discovery = container.read(nodeDiscoveryProvider(_node));
      final snapshot = container.read(liveInventoryProvider).snapshot!;
      final templates = discovery.discovery!.templates.where(
        (t) => RegExp(
          r':vztmpl/debian-13-standard_[A-Za-z0-9_.+~-]+_amd64\.tar\.(?:zst|gz|xz)$',
        ).hasMatch(t.volid),
      );
      final storages = snapshot.storages.where(
        (s) =>
            s.target.node == _node &&
            s.status == StorageStatus.available &&
            s.content.contains('rootdir') &&
            (s.free ?? 0) >= 3 * 1073741824,
      );
      final bridges = discovery.discovery!.bridges;
      if (templates.isEmpty || storages.isEmpty || bridges.isEmpty) {
        debugPrint(
          '$_prefix OPTIONS templates=${templates.length} storages=${storages.length} bridges=${bridges.length}',
        );
        throw const FormatException();
      }
      final settings = InstallationSettings(
        node: _node,
        vmid: discovery.nextId!.suggested,
        hostname: _hostname,
        template: templates.first.volid,
        storage: storages.first.target.storage,
        bridge: bridges.contains('vmbr0') ? 'vmbr0' : bridges.first,
      );
      settings.validate();
      if (settings.vmid == 100) throw const FormatException();
      debugPrint('$_prefix PLAN ${jsonEncode(settings.toJson())}');
      if (mode == 'diagnose') {
        final result = await _shell(
          container,
          (shell) => shell.run(_diagnose(settings)),
        );
        final data = jsonDecode(result) as Map;
        if (!data.values.every((v) => v is bool)) throw const FormatException();
        debugPrint('$_prefix DIAGNOSTIC ${jsonEncode(data)}');
        return;
      }
      if (mode == 'discover') {
        debugPrint('$_prefix PASS read-only discovery; no submission');
        label.value = 'Read-only discovery passed';
        return;
      }
      if (!_authorized ||
          container
              .read(installationsProvider)
              .records
              .any((r) => r.settings.hostname == _hostname)) {
        throw const FormatException();
      }
      container.read(scriptCatalogProvider);
      await _until(
        () =>
            container.read(scriptCatalogProvider).catalog?.entry(_pilot) !=
            null,
      );
      final baseline = await _shell(container, (shell) async {
        return jsonDecode(await shell.run(_baseline)) as Map<String, dynamic>;
      });
      if (await receipt.exists()) {
        final previous = jsonDecode(await receipt.readAsString()) as Map;
        if (previous.containsKey('id') ||
            jsonEncode(previous['baseline']) != jsonEncode(baseline)) {
          throw const FormatException();
        }
      }
      final savedReceipt = <String, dynamic>{'baseline': baseline};
      await receipt.writeAsString(jsonEncode(savedReceipt), flush: true);
      final ticket = await controller.prepare(
        InstallationAdapters.bySlug(_pilot)!,
        settings,
      );
      debugPrint('$_prefix PREFLIGHT PASS exact disposable target');
      label.value = 'Submitting disposable $_pilot pilot';
      try {
        final record = await controller.submit(ticket);
        debugPrint('$_prefix ACCEPTED vmid=${record.settings.vmid}');
        label.value = 'Pilot accepted; restart to test durable recovery';
      } finally {
        final runs = container
            .read(installationsProvider)
            .records
            .where((r) => r.settings.hostname == _hostname);
        if (runs.length == 1) {
          savedReceipt['id'] = runs.single.id;
          await receipt.writeAsString(jsonEncode(savedReceipt), flush: true);
        }
      }
      return;
    }
    if (mode == 'expanded-discover') {
      final facts = await controller.inspectTarget(_node, ScriptTarget.host);
      debugPrint('$_prefix HOST_OPTIONS ${jsonEncode(facts)}');
      return;
    }
    final savedReceipt = jsonDecode(await receipt.readAsString()) as Map;
    final records = container
        .read(installationsProvider)
        .records
        .where((r) => r.id == savedReceipt['id']);
    debugPrint('$_prefix RECEIPT matches=${records.length}');
    if (records.length != 1) throw const FormatException();
    var record = records.single;
    debugPrint(
      '$_prefix CONTEXT connection=${record.connectionId == live.saved!.id} certificate=${record.fingerprint == live.verification!.certificate.fingerprint} endpoint=${record.routes.contains(live.verification!.activeUrl)}',
    );
    if (record.settings.node != _node ||
        record.settings.hostname != _hostname ||
        record.settings.vmid == 100 ||
        record.adapterSlug != _pilot ||
        record.connectionId != live.saved!.id ||
        record.fingerprint != live.verification!.certificate.fingerprint ||
        !record.routes.contains(live.verification!.activeUrl)) {
      throw const FormatException();
    }
    debugPrint(
      '$_prefix RESTORED phase=${record.phase.name} step=${record.step}',
    );
    if (mode.startsWith('addon-')) {
      if (!_authorized ||
          _pilot != 'adguard' ||
          record.phase != InstallationPhase.complete) {
        throw const FormatException();
      }
      await _addonCheck(
        container,
        controller,
        record,
        Map<String, dynamic>.from(savedReceipt),
        receipt,
        mode,
        label,
      );
      return;
    }
    if (mode == 'presence') {
      final value = await _shell(
        container,
        (shell) => shell.run(
          _presence(
            record,
            Map<String, dynamic>.from(savedReceipt['baseline'] as Map),
          ),
        ),
      );
      final data = jsonDecode(value) as Map;
      if (!data.values.every((v) => v is bool)) throw const FormatException();
      debugPrint('$_prefix PRESENCE ${jsonEncode(data)}');
      return;
    }
    if (mode == 'inspect' ||
        mode.startsWith('apt-diagnose') ||
        mode == 'shutdown-inspect') {
      final value = await _shell(
        container,
        (shell) => shell.run(
          _inspect(
            record,
            aptDiagnostic: mode.startsWith('apt-diagnose'),
            forceIpv4: mode == 'apt-diagnose-v4',
            shutdownOnly: mode == 'shutdown-inspect',
          ),
        ),
      );
      debugPrint('$_prefix INSPECT ${jsonEncode(jsonDecode(value))}');
      return;
    }
    if (mode == 'reconcile') {
      for (var n = 0; n < 180; n++) {
        await controller.reconcile(record);
        final state = container.read(installationsProvider);
        if (state.failure != null) throw state.failure!;
        record = state.records.singleWhere((r) => r.id == record.id);
        debugPrint(
          '$_prefix STATUS phase=${record.phase.name} step=${record.step}',
        );
        label.value = '$_pilot: ${record.phase.name} / ${record.step}';
        if ({
          InstallationPhase.complete,
          InstallationPhase.failed,
        }.contains(record.phase)) {
          debugPrint('$_prefix RESULT ${record.phase.name}; no replay');
          return;
        }
        await Future<void>.delayed(const Duration(seconds: 5));
      }
      throw const FormatException();
    }
    final baseline = Map<String, dynamic>.from(savedReceipt['baseline'] as Map);
    if (mode.startsWith('cleanup') && savedReceipt['addonId'] != null) {
      final addon = container
          .read(installationsProvider)
          .records
          .singleWhere((r) => r.id == savedReceipt['addonId']);
      await _addonCleanup(container, record, addon);
    }
    final result = await _shell(container, (shell) async {
      return jsonDecode(
            await shell.run(
              _audit(
                record,
                baseline,
                cleanup: mode.startsWith('cleanup'),
                forceStop: mode == 'cleanup-stop',
              ),
            ),
          )
          as Map;
    });
    if (result['preserved100'] != true || result['owned'] != true) {
      throw const FormatException();
    }
    if (mode.startsWith('cleanup')) {
      if (result['deleted'] != true || result['absent'] != true) {
        throw const FormatException();
      }
      // Remove only the acceptance run from the secure journal. Other records,
      // saved connections, history and power/provisioning journals are retained.
      final store = container.read(installationStoreProvider);
      final retained = (await store.load())
          .where((r) => r.id != record.id && r.id != savedReceipt['addonId'])
          .toList();
      await store.save(retained);
      await receipt.delete();
      debugPrint(
        '$_prefix PASS owned disposable LXC deleted; absence verified; LXC 100 unchanged',
      );
      label.value = 'Disposable pilot removed; LXC 100 unchanged';
    } else {
      if (result['verified'] != true || result['stopped'] != true) {
        throw const FormatException();
      }
      debugPrint(
        '$_prefix PASS exact guest configuration, application proof, final stopped, LXC 100 unchanged',
      );
      label.value = 'Application verified; pilot stopped';
    }
  } catch (error) {
    final category = error is ConnectionFailure
        ? error.problem.name
        : 'contract';
    debugPrint('$_prefix FAIL $category; no automatic retry or cleanup');
    label.value = 'Check failed ($category); inspect and reconcile';
  } finally {
    discoverySubscription?.close();
    container.read(liveInventoryProvider.notifier).setMonitoring(lease, false);
    container.dispose();
  }
}

Future<void> _until(bool Function() ready) async {
  for (var n = 0; n < 90 && !ready(); n++) {
    await Future<void>.delayed(const Duration(milliseconds: 500));
  }
  if (!ready()) throw const FormatException();
}

Future<T> _shell<T>(
  ProviderContainer container,
  Future<T> Function(InstallationShell) work,
) async {
  final verification = container.read(liveConnectionProvider).verification!;
  final authentication = await container
      .read(liveConnectionProvider.notifier)
      .authenticationForRequest(verification);
  final shell = await container.read(installationShellOpenerProvider)(
    verification,
    authentication,
    _node,
  );
  try {
    return await work(shell);
  } finally {
    await shell.close();
  }
}

const _baseline = r'''
set -euo pipefail
python3 - <<'PROXMIE_BASELINE'
import hashlib,json,subprocess
c=subprocess.check_output(['pct','config','100'])
assert b'hostname: heimdall-dashboard' in c.splitlines()
print(json.dumps({'config100':hashlib.sha256(c).hexdigest(),
 'status100':subprocess.check_output(['pct','status','100'],text=True).strip()}))
PROXMIE_BASELINE
''';

String _diagnose(InstallationSettings settings) =>
    '''
python3 - <<'PROXMIE_DIAGNOSE'
import json,os,subprocess
s=json.loads(${InstallationRunner.quote(jsonEncode(settings.toJson()))})
def run(args):
 return subprocess.run(args,capture_output=True,text=True)
r={}
r['root']=os.getuid()==0
r['arch']=run(['uname','-m']).stdout.strip()=='x86_64'
r['idFree']=run(['pvesh','get','/cluster/nextid','--vmid',str(s['vmid'])]).returncode==0
p=run(['pvesm','path',s['template']]);r['template']=p.returncode==0 and os.path.isfile(p.stdout.strip())
p=run(['ip','-j','link','show','dev',s['bridge']]);r['bridge']=p.returncode==0 and 'UP' in json.loads(p.stdout)[0]['flags']
p=run(['pvesm','status','--storage',s['storage'],'--content','rootdir','--output-format','json'])
r['storageJsonCommand']=p.returncode==0
try:
 st=json.loads(p.stdout);r['storageActive']=len(st)==1 and st[0]['active']==1
 r['storageSpace']=int(st[0]['avail'])*1024>=(s['diskGiB']+1)*1073741824
except Exception:
 r['storageActive']=False;r['storageSpace']=False
p=run(['pvesh','get','/nodes/'+s['node']+'/storage/'+s['storage']+'/status','--output-format','json'])
r['apiStorageCommand']=p.returncode==0
try:
 st=json.loads(p.stdout);r['apiStorageActive']=st['active']==1 and st['enabled']==1 and 'rootdir' in st['content'].split(',')
 r['apiStorageSpace']=int(st['avail'])>=(s['diskGiB']+1)*1073741824
except Exception:
 r['apiStorageActive']=False;r['apiStorageSpace']=False
r['memory']=next(int(l.split()[1])*1024 for l in open('/proc/meminfo') if l.startswith('MemAvailable:'))>=(s['memoryMiB']+256)*1048576
r['cpu']=s['cores']<=int(run(['nproc']).stdout)
print(json.dumps(r))
PROXMIE_DIAGNOSE
''';

String _inspect(
  InstallationRecord record, {
  bool aptDiagnostic = false,
  bool forceIpv4 = false,
  bool shutdownOnly = false,
}) =>
    '''
python3 - <<'PROXMIE_INSPECT'
import json,os,subprocess
e=json.loads(${InstallationRunner.quote(jsonEncode({'id': record.id, 'settings': record.settings.digest, 'code': record.runnerDigest, 'vmid': record.settings.vmid, 'node': record.settings.node}))})
with open('/var/lib/proxmie-installs/'+e['id']+'/state.json') as f: s=json.load(f)
assert all(s[k]==e[k] for k in ('id','settings','code','vmid'))
assert s['phase'] in ('running','complete','failed') and s['step'] in ${InstallationRunner.quote(jsonEncode(SecureInstallationStore.steps.toList()))}
r={'phase':s['phase'],'step':s['step'],'verified':s['verified'],'failureCode':s.get('failureCode',0)}
assert type(r['failureCode'])==int and 0<=r['failureCode']<=255
unit='proxmie-'+e['id']+'.service'
p=subprocess.run(['systemctl','show',unit,'--property=Result','--property=ExecMainStatus','--property=ActiveState'],capture_output=True,text=True)
for line in p.stdout.splitlines():
 k,v=line.split('=',1)
 if k=='ExecMainStatus': r['exitStatus']=int(v)
 elif k=='ActiveState': r['unitActive']=v in ('active','activating')
 elif k=='Result': r['unitResult']=v if v in ('success','exit-code','signal','timeout','resources') else 'unknown'
p=subprocess.run(['pct','config',str(e['vmid'])],capture_output=True,text=True)
r['guestExists']=p.returncode==0
marker='proxmie:'+e['id']+':'+e['settings']+':'+e['code']
r['owned']=('description: '+marker) in p.stdout.splitlines()
if r['guestExists']:
 c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/lxc/'+str(e['vmid'])+'/config','--output-format','json']))
 r['apiOwned']=c['description']==marker
 import urllib.parse
 r['apiMarkerWithNewline']=c['description']==marker+'\\n'
 r['apiNormalizedOwned']=urllib.parse.unquote(c['description']).strip()==marker
 r['apiLengthDelta']=len(c['description'])-len(marker)
 r['cliEncodedOwned']=any(urllib.parse.unquote(line.removeprefix('description: '))==marker for line in p.stdout.splitlines() if line.startswith('description: '))
if r.get('apiMarkerWithNewline') or r.get('apiOwned'):
 r['guestRunning']=subprocess.run(['pct','status',str(e['vmid'])],capture_output=True,text=True).stdout.strip()=='status: running'
 if r['guestRunning'] and ${shutdownOnly || aptDiagnostic ? 'False' : 'True'}:
  guest=r"""check() { if "\$@" >/dev/null 2>&1; then printf true; else printf false; fi; }
printf '{"os":';check bash -c '. /etc/os-release; test "\$ID:\$VERSION_ID" = debian:13'
printf ',"architecture":';check bash -c 'test "\$(dpkg --print-architecture)" = amd64'
printf ',"route":';check bash -c "ip -4 route show default | grep -q '^default '"
printf ',"debianDns":';check timeout 5 getent ahostsv4 deb.debian.org
printf ',"aptDns":';check timeout 5 runuser -u _apt -- getent ahostsv4 deb.debian.org
printf ',"runuserAvailable":';check command -v runuser
printf ',"aptUserAvailable":';check id _apt
printf ',"aptRootTraversable":';check runuser -u _apt -- test -x /
printf ',"aptEtcTraversable":';check runuser -u _apt -- test -x /etc
printf ',"aptResolverReadable":';check runuser -u _apt -- test -r /etc/resolv.conf
printf ',"resolverWorldReadable":';check bash -c 'test "\$(stat -c %a /etc/resolv.conf)" = 644'
printf ',"githubDns":';check timeout 5 getent ahostsv4 github.com
printf ',"curlInstalled":';check dpkg-query -W -f='\${Status}' curl
printf ',"aptCandidate":';check bash -c "apt-cache policy curl | grep -Eq 'Candidate: [0-9]'"
printf ',"aptSimulation":';check apt-get -s -qq --no-install-recommends install ca-certificates curl
printf ',"aptLock":';check bash -c 'grep -qs apt /proc/[0-9]*/comm'
printf ',"aptTermError":';check bash -c "grep -Eiq 'error|failed|unable|no space|denied' /var/log/apt/term.log"
printf ',"addonDiskReserve":';check bash -c 'test "\$(df --output=avail / | tail -n 1)" -gt 1048576'
printf ',"glancesPackage":';check bash -c "dpkg-query -W -f='\\\${Version}' glances | grep -Fx '4.3.1+dfsg-1'"
printf ',"glancesBinary":';check test -x /usr/bin/glances
printf ',"glancesVersion":';check bash -c "glances --version | grep -Eq '^Glances version:[[:space:]]+4[.]3[.]1[[:space:]]*\$'"
printf ',"glancesService":';check systemctl is-active --quiet glances
printf ',"glancesLoopback":';check bash -c "ss -H -ltn 'sport = :61209' | grep -Eq '[[:space:]]127[.]0[.]0[.]1:61209[[:space:]]'"
printf ',"rootDiskReserve":';check bash -c 'test "\$(df --output=avail / | tail -n 1)" -gt 262144'
printf ',"debianTcp":';check timeout 5 bash -c 'exec 3<>/dev/tcp/deb.debian.org/80'
printf ',"artifactExists":';check test -f /tmp/proxmie-application
printf ',"binaryExists":';check test -x ${_pilot == 'adguard' ? '/opt/AdGuardHome/AdGuardHome' : '/usr/bin/ntfy'}
printf ',"serviceActive":';check systemctl is-active --quiet ${InstallationAdapters.bySlug(_pilot)!.service}
printf ',"http":';check curl --fail --silent --max-time 3 http://127.0.0.1:${InstallationAdapters.bySlug(_pilot)!.port}/${_pilot == 'ntfy' ? 'v1/health' : ''}
printf '}'
"""
  probe=subprocess.run(['pct','exec',str(e['vmid']),'--','bash','-c',guest],capture_output=True,text=True,timeout=25)
  assert probe.returncode==0
  data=json.loads(probe.stdout);assert all(type(v)==bool for v in data.values())
  r['guestChecks']=data
  probe=subprocess.run(['pct','exec',str(e['vmid']),'--','bash','-se'],input="printf PROXMIE_GUEST_INPUT",capture_output=True,text=True,timeout=10)
  r['guestStdinForwarded']=probe.returncode==0 and probe.stdout.strip()=='PROXMIE_GUEST_INPUT'
  r['guestStdinCommandAccepted']=probe.returncode==0
 if r['guestRunning'] and ${aptDiagnostic ? 'True' : 'False'}:
  command='LC_ALL=C apt-get update -qq -o APT::Update::Error-Mode=any -o Acquire::Retries=0 -o Acquire::http::Timeout=8 -o Acquire::https::Timeout=8${forceIpv4 ? ' -o Acquire::ForceIPv4=true' : ''}'
  timedout=False
  try:
   probe=subprocess.run(['pct','exec',str(e['vmid']),'--','bash','-c',command],capture_output=True,text=True,timeout=25)
   output=(probe.stdout+probe.stderr).lower();ok=probe.returncode==0
  except subprocess.TimeoutExpired as error:
   timedout=True;ok=False
   output=((error.stdout or b'')+(error.stderr or b'')).decode(errors='replace').lower()
  r['aptDiagnostic']={'ok':ok,'timeout':timedout,'forceIpv4':${forceIpv4 ? 'True' : 'False'}}
  for k,words in {'dns':['could not resolve','temporary failure resolving'], 'network':['failed to fetch','could not connect','network is unreachable','connection failed'], 'signature':['not signed','public key','signature','gpg error'], 'clock':['expired','not valid yet'], 'release':['does not have a release file','404'], 'hook':['post-invoke','problem executing scripts','sub-process returned an error'], 'lock':['could not get lock'], 'permission':['permission denied'], 'tls':['certificate','ssl','tls']}.items():
   r['aptDiagnostic'][k]=any(w in output for w in words)
 if r['guestRunning'] and ${shutdownOnly ? 'True' : 'False'}:
  import re
  def probe(args):
   return subprocess.run(['pct','exec',str(e['vmid']),'--']+args,capture_output=True,text=True,timeout=8).stdout.lower()
  network=probe(['systemctl','show','networking.service','--property=TimeoutStopUSec','--property=TimeoutStartUSec','--property=ActiveState','--property=SubState','--property=KillMode'])
  properties=dict(line.split('=',1) for line in network.splitlines() if '=' in line)
  checks={}
  for k in ('activestate','substate','killmode','timeoutstartusec','timeoutstopusec'):
   v=properties.get(k,'unknown')
   checks[k]=v if v in ('activating','deactivating','active','inactive','failed','start','stop','dead','exited','control-group','mixed','process','none','infinity') or re.fullmatch(r'[0-9]+(?:min|s|ms|h)(?: [0-9]+(?:min|s|ms|h))*',v) else 'unknown'
  processes=probe(['ps','-e','-o','comm,state,wchan:40,args'])
  clients=[line for line in processes.splitlines() if line.strip().startswith('dhclient ')]
  checks['dhclientIpv6']=any(' -6 ' in line for line in clients)
  checks['dhclientIpv6Eth0']=any(' -6 ' in line and line.rstrip().endswith('eth0') for line in clients)
  checks['dhclientRelease']=any(' -r ' in line for line in clients)
  checks['dhclientUninterruptible']=any(re.match(r'dhclient\\s+d\\s',line.strip()) for line in clients)
  interfaces=probe(['cat','/etc/network/interfaces'])
  checks['interfaceDhcp4']=bool(re.search(r'iface\\s+eth0\\s+inet\\s+dhcp',interfaces))
  checks['interfaceDhcp6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+dhcp',interfaces))
  checks['interfaceManual6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+manual',interfaces))
  extras=probe(['bash','-c','cat /etc/network/interfaces.d/* 2>/dev/null || true'])
  checks['extraInterfaceDhcp6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+dhcp',extras))
  checks['extraInterfaceAuto6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+auto',extras))
  checks['interfaceAuto6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+auto',interfaces))
  query=probe(['ifquery','eth0'])
  checks['effectiveDhcp6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+dhcp',query))
  checks['effectiveManual6']=bool(re.search(r'iface\\s+eth0\\s+inet6\\s+manual',query))
  checks['anyInterfaceDhcp6']=bool(re.search(r'iface\\s+[^ ]+\\s+inet6\\s+dhcp',interfaces+extras))
  checks['dhclient6PidFile']='true' in probe(['bash','-c','if test -f /run/dhclient6.eth0.pid; then echo true; fi'])
  r={'failureCode':r['failureCode'],'guestRunning':True,'shutdownChecks':checks}
 if ${aptDiagnostic ? 'True' : 'False'} and 'aptDiagnostic' in r:
  r={'phase':r['phase'],'step':r['step'],'failureCode':r['failureCode'],'aptDiagnostic':r['aptDiagnostic']}
 print(json.dumps(r))
else: print(json.dumps(r))
PROXMIE_INSPECT
''';

String _presence(InstallationRecord record, Map<String, dynamic> baseline) =>
    '''
python3 - <<'PROXMIE_PRESENCE'
import hashlib,json,os,subprocess
e=json.loads(${InstallationRunner.quote(jsonEncode({'id': record.id, 'settings': record.settings.digest, 'code': record.runnerDigest, 'vmid': record.settings.vmid, 'node': record.settings.node, 'baseline': baseline}))})
r={}
root='/var/lib/proxmie-installs/'+e['id']
r['runnerDirectory']=os.path.isdir(root)
r['statePresent']=os.path.isfile(root+'/state.json')
if r['statePresent']:
 with open(root+'/state.json') as f: s=json.load(f)
 assert all(s[k]==e[k] for k in ('id','settings','code','vmid'))
r['unitActive']=subprocess.run(['systemctl','is-active','--quiet','proxmie-'+e['id']+'.service']).returncode==0
pid=int(subprocess.check_output(['systemctl','show','proxmie-'+e['id']+'.service','--property=MainPID','--value'],text=True).strip() or '0')
parents={}
for p in os.listdir('/proc'):
 if p.isdigit():
  try:
   with open('/proc/'+p+'/status') as f:
    parents[int(p)]=next(int(line.split()[1]) for line in f if line.startswith('PPid:'))
  except (OSError,StopIteration): pass
children={pid} if pid else set()
for _ in range(20):
 updated=children|{p for p,parent in parents.items() if parent in children}
 if updated==children: break
 children=updated
r['runnerShutdownProcess']=False;r['runnerLockWait']=False;r['runnerPipeWait']=False
for p in children:
 try:
  with open('/proc/'+str(p)+'/cmdline','rb') as f: args=f.read().split(bytes([0]))
  with open('/proc/'+str(p)+'/wchan') as f: wait=f.read().strip()
  if b'shutdown' in args and str(e['vmid']).encode() in args: r['runnerShutdownProcess']=True
  if 'lock' in wait: r['runnerLockWait']=True
  if wait=='pipe_read': r['runnerPipeWait']=True
 except OSError: pass
tasks=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/tasks','--vmid',str(e['vmid']),'--source','active','--output-format','json']))
r['guestShutdownTask']=any(t.get('type')=='vzshutdown' for t in tasks)
history=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/tasks','--vmid',str(e['vmid']),'--limit','10','--output-format','json']))
shutdowns=[t for t in history if t.get('type')=='vzshutdown']
r['shutdownLockTimeout']=False;r['shutdownGracefulTimeout']=False;r['shutdownMountError']=False;r['shutdownPermissionError']=False;r['shutdownCgroupError']=False;r['shutdownTaskOk']=False
if shutdowns:
 task=max(shutdowns,key=lambda t:t['starttime'])
 lines=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/tasks/'+task['upid']+'/log','--limit','100','--output-format','json']))
 output=' '.join(line['t'] for line in lines).lower()
 r['shutdownTaskOk']=task.get('status')=='OK'
 r['shutdownLockTimeout']='lock' in output and 'timeout' in output
 r['shutdownGracefulTimeout']='shutdown' in output and 'timeout' in output
 r['shutdownMountError']=any(w in output for w in ('unmount','umount','mount failed'))
 r['shutdownPermissionError']='permission denied' in output
 r['shutdownCgroupError']='cgroup' in output and any(w in output for w in ('error','failed'))
guests=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
r['guestPresent']=any(g['vmid']==e['vmid'] for g in guests)
if r['guestPresent']:
 c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/lxc/'+str(e['vmid'])+'/config','--output-format','json']))
 marker='proxmie:'+e['id']+':'+e['settings']+':'+e['code']
 r['guestOwned']=c['description'] in (marker,marker+'\\n')
 r['guestStopped']=subprocess.check_output(['pct','status',str(e['vmid'])],text=True).strip()=='status: stopped'
r['preserved100']=hashlib.sha256(subprocess.check_output(['pct','config','100'])).hexdigest()==e['baseline']['config100'] and subprocess.check_output(['pct','status','100'],text=True).strip()==e['baseline']['status100']
print(json.dumps(r))
PROXMIE_PRESENCE
''';

String _audit(
  InstallationRecord record,
  Map<String, dynamic> baseline, {
  required bool cleanup,
  bool forceStop = false,
}) {
  if (cleanup && !_authorized) throw const FormatException();
  final expected = {
    'id': record.id,
    'settings': record.settings.digest,
    'code': record.runnerDigest,
    'vmid': record.settings.vmid,
    'hostname': record.settings.hostname,
    'storage': record.settings.storage,
    'net': record.settings.net0,
    'cleanup': cleanup,
    'forceStop': forceStop,
    'node': record.settings.node,
    'baseline': baseline,
  };
  return '''
set -euo pipefail
python3 - <<'PROXMIE_AUDIT'
import hashlib,json,os,stat,subprocess
e=json.loads(${InstallationRunner.quote(jsonEncode(expected))})
assert e['vmid']!=100 and e['hostname']==${InstallationRunner.quote(_hostname)}
def preserved():
 c=subprocess.check_output(['pct','config','100'])
 assert hashlib.sha256(c).hexdigest()==e['baseline']['config100']
 assert subprocess.check_output(['pct','status','100'],text=True).strip()==e['baseline']['status100']
preserved()
root='/var/lib/proxmie-installs'
d=root+'/'+e['id']
ds=os.lstat(d)
assert stat.S_ISDIR(ds.st_mode) and ds.st_uid==0 and stat.S_IMODE(ds.st_mode)==0o700
p=d+'/state.json'
s=os.lstat(p)
assert stat.S_ISREG(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o600 and s.st_size<8192
with open(p) as f: r=json.load(f)
assert all(r[k]==e[k] for k in ('id','settings','code','vmid'))
if not e['cleanup']:
 assert r['phase']=='complete' and r['step']=='complete' and r['verified'] is True
assert subprocess.run(['systemctl','is-active','--quiet','proxmie-'+e['id']+'.service']).returncode!=0
guests=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
present=any(g['vmid']==e['vmid'] for g in guests)
if present:
 c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/lxc/'+str(e['vmid'])+'/config','--output-format','json']))
else:
 assert e['cleanup']
 c=None
marker='proxmie:'+e['id']+':'+e['settings']+':'+e['code']
if present:
 assert c['description'] in (marker,marker+'\\n') and c['hostname']==e['hostname']
 assert all(c[k]==v for k,v in {'unprivileged':1,'onboot':0,'cores':1,'memory':512,'swap':0,'ostype':'debian'}.items())
 assert c['rootfs'].startswith(e['storage']+':') and ',size=2G' in c['rootfs']
 assert all(k in c['net0'] for k in e['net'].split(','))
 guest_status=subprocess.check_output(['pct','status',str(e['vmid'])],text=True).strip()
 if e['cleanup'] and guest_status=='status: running':
  tasks=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/tasks','--vmid',str(e['vmid']),'--source','active','--output-format','json']))
  assert len(tasks)==0
  action=['pct','stop',str(e['vmid'])] if e['forceStop'] else ['pct','shutdown',str(e['vmid']),'--timeout','30']
  subprocess.run(action,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
  guest_status=subprocess.check_output(['pct','status',str(e['vmid'])],text=True).strip()
 assert guest_status=='status: stopped'
if e['cleanup']:
 assert set(os.listdir(d))=={'state.json','runner.sh'}
 rs=os.lstat(d+'/runner.sh')
 assert stat.S_ISREG(rs.st_mode) and rs.st_uid==0 and stat.S_IMODE(rs.st_mode)==0o600
 with open(d+'/runner.sh') as f: runner=f.read()
 assert e['id'] in runner and e['settings'] in runner and e['code'] in runner
 if present: subprocess.run(['pct','destroy',str(e['vmid'])],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
 guests=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
 assert all(g['vmid']!=e['vmid'] for g in guests)
 os.unlink(d+'/state.json');os.unlink(d+'/runner.sh');os.rmdir(d)
 preserved()
 print(json.dumps({'owned':True,'preserved100':True,'deleted':True,'absent':True}))
else:
 print(json.dumps({'owned':True,'preserved100':True,'verified':True,'stopped':True}))
PROXMIE_AUDIT
''';
}

Future<void> _addonCheck(
  ProviderContainer container,
  InstallationController controller,
  InstallationRecord creator,
  Map<String, dynamic> receiptData,
  File receipt,
  String mode,
  ValueNotifier<String> label,
) async {
  final baseline = Map<String, dynamic>.from(receiptData['baseline'] as Map);
  if (mode == 'addon-submit') {
    if (receiptData['addonId'] != null ||
        container
            .read(installationsProvider)
            .records
            .any(
              (r) =>
                  r.adapterSlug == 'glances' &&
                  r.settings.vmid == creator.settings.vmid,
            )) {
      throw const FormatException();
    }
    await _shell(
      container,
      (shell) => shell.run(_addonAudit(creator, null, baseline, 'start')),
    );
    debugPrint('$_prefix ADDON_GUEST_STARTED');
    await container.read(liveInventoryProvider.notifier).refresh();
    debugPrint('$_prefix ADDON_INVENTORY refreshed');
    final facts = await controller.inspectTarget(
      _node,
      ScriptTarget.guestAddon,
      vmid: creator.settings.vmid,
    );
    debugPrint('$_prefix ADDON_TARGET read');
    final settings = InstallationSettings.addon(
      node: _node,
      vmid: creator.settings.vmid,
      hostname: _hostname,
      targetDigest: facts['digest'] as String,
      backupConfirmed: true,
    );
    container.read(scriptCatalogProvider);
    await _until(
      () =>
          container.read(scriptCatalogProvider).catalog?.entry('glances') !=
          null,
    );
    final ticket = await controller.prepare(
      InstallationAdapters.bySlug('glances')!,
      settings,
    );
    debugPrint('$_prefix ADDON_PREFLIGHT passed');
    try {
      await controller.submit(ticket);
      debugPrint('$_prefix ADDON_ACCEPTED exact owned disposable LXC');
      label.value = 'Glances accepted in the disposable LXC';
    } finally {
      final records = container
          .read(installationsProvider)
          .records
          .where(
            (r) =>
                r.adapterSlug == 'glances' &&
                r.settings.vmid == creator.settings.vmid,
          );
      if (records.length == 1) {
        receiptData['addonId'] = records.single.id;
        await receipt.writeAsString(jsonEncode(receiptData), flush: true);
      }
    }
    return;
  }
  var addon = container
      .read(installationsProvider)
      .records
      .singleWhere((r) => r.id == receiptData['addonId']);
  if (addon.adapterSlug != 'glances' ||
      addon.settings.target != ScriptTarget.guestAddon ||
      addon.settings.vmid != creator.settings.vmid ||
      addon.settings.node != creator.settings.node ||
      addon.settings.hostname != creator.settings.hostname ||
      addon.connectionId != creator.connectionId ||
      addon.fingerprint != creator.fingerprint ||
      !addon.routes.contains(
        container.read(liveConnectionProvider).verification!.activeUrl,
      )) {
    throw const FormatException();
  }
  debugPrint(
    '$_prefix ADDON_RESTORED phase=${addon.phase.name} step=${addon.step}',
  );
  if (mode == 'addon-reconcile') {
    for (var n = 0; n < 180; n++) {
      await controller.reconcile(addon);
      final state = container.read(installationsProvider);
      if (state.failure != null) throw state.failure!;
      addon = state.records.singleWhere((r) => r.id == addon.id);
      debugPrint(
        '$_prefix ADDON_STATUS phase=${addon.phase.name} step=${addon.step}',
      );
      if ({
        InstallationPhase.complete,
        InstallationPhase.failed,
      }.contains(addon.phase)) {
        debugPrint('$_prefix ADDON_RESULT ${addon.phase.name}; no replay');
        return;
      }
      await Future<void>.delayed(const Duration(seconds: 5));
    }
    throw const FormatException();
  }
  final result =
      jsonDecode(
            await _shell(
              container,
              (shell) => shell.run(
                _addonAudit(
                  creator,
                  addon,
                  baseline,
                  mode == 'addon-stop' ? 'stop' : 'audit',
                ),
              ),
            ),
          )
          as Map;
  if (result['preserved100'] != true ||
      result['owned'] != true ||
      result['verified'] != true) {
    throw const FormatException();
  }
  debugPrint(
    '$_prefix ADDON_PASS ${mode == 'addon-stop' ? 'owned test guest stopped' : 'Glances version/service/loopback and existing AdGuard verified'}; LXC 100 unchanged',
  );
}

String _addonAudit(
  InstallationRecord creator,
  InstallationRecord? addon,
  Map<String, dynamic> baseline,
  String action,
) =>
    '''
set -euo pipefail
umask 022
python3 - <<'PROXMIE_ADDON_AUDIT'
import hashlib,json,os,stat,subprocess
c=json.loads(${InstallationRunner.quote(jsonEncode({'id': creator.id, 'settings': creator.settings.digest, 'code': creator.runnerDigest, 'vmid': creator.settings.vmid, 'node': creator.settings.node, 'hostname': creator.settings.hostname}))})
a=json.loads(${InstallationRunner.quote(jsonEncode(addon == null ? null : {'id': addon.id, 'settings': addon.settings.digest, 'code': addon.runnerDigest, 'vmid': addon.settings.vmid, 'digest': addon.settings.targetDigest}))})
b=json.loads(${InstallationRunner.quote(jsonEncode(baseline))})
action=${InstallationRunner.quote(action)}
assert c['vmid']!=100 and c['node']=='proxmox' and c['hostname']=='proxmie-adguard-pilot'
def preserved():
 assert hashlib.sha256(subprocess.check_output(['pct','config','100'])).hexdigest()==b['config100']
 assert subprocess.check_output(['pct','status','100'],text=True).strip()==b['status100']
def state(e):
 path='/var/lib/proxmie-installs/'+e['id']+'/state.json';st=os.lstat(path)
 assert stat.S_ISREG(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o600 and st.st_size<8192
 with open(path) as f:r=json.load(f)
 assert all(r[k]==e[k] for k in ('id','settings','code','vmid'))
 assert subprocess.run(['systemctl','is-active','--quiet','proxmie-'+e['id']+'.service']).returncode!=0
 return r
preserved();r=state(c);assert r['phase']=='complete' and r['verified'] is True
config=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+c['node']+'/lxc/'+str(c['vmid'])+'/config','--output-format','json']))
marker='proxmie:'+c['id']+':'+c['settings']+':'+c['code']
assert config['description'] in (marker,marker+'\\n') and config['hostname']==c['hostname'] and config['unprivileged']==1 and config['onboot']==0
status=subprocess.check_output(['pct','status',str(c['vmid'])],text=True).strip()
if action=='start':
 assert a is None and status in ('status: stopped','status: running')
 if status=='status: stopped':subprocess.run(['pct','start',str(c['vmid'])],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
 assert subprocess.check_output(['pct','status',str(c['vmid'])],text=True).strip()=='status: running'
else:
 assert a is not None and a['vmid']==c['vmid']
 r=state(a);assert r['phase'] in ('complete','failed')
 config.pop('digest',None)
 assert hashlib.sha256(json.dumps(config,sort_keys=True,separators=(',',':')).encode()).hexdigest()==a['digest']
 if action=='audit':
  assert r['phase']=='complete' and r['verified'] is True and r['evidence']=='glances-local-server' and status=='status: running'
  command=r"""set -euo pipefail
test "\$(dpkg-query -W -f='\${Version}' glances)" = '4.3.1+dfsg-1'
glances --version | grep -E '^Glances version:[[:space:]]+4[.]3[.]1[[:space:]]*\$' >/dev/null
systemctl is-active --quiet glances
test "\$(ss -H -ltn 'sport = :61209' | awk '{print \$4}')" = '127.0.0.1:61209'
/opt/AdGuardHome/AdGuardHome --version | grep -F 'v0.107.79' >/dev/null
systemctl is-active --quiet AdGuardHome
curl --fail --silent --max-time 3 http://127.0.0.1:3000/ >/dev/null
"""
  subprocess.run(['pct','exec',str(c['vmid']),'--','bash','-c',command],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=25)
 elif action=='stop':
  assert status=='status: running'
  subprocess.run(['pct','shutdown',str(c['vmid']),'--timeout','60'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
  assert subprocess.check_output(['pct','status',str(c['vmid'])],text=True).strip()=='status: stopped'
 else:raise AssertionError()
preserved();print(json.dumps({'preserved100':True,'owned':True,'verified':True}))
PROXMIE_ADDON_AUDIT
''';

Future<void> _addonCleanup(
  ProviderContainer container,
  InstallationRecord creator,
  InstallationRecord addon,
) async {
  if (!_authorized ||
      _pilot != 'adguard' ||
      addon.adapterSlug != 'glances' ||
      addon.settings.vmid != creator.settings.vmid ||
      addon.connectionId != creator.connectionId ||
      addon.fingerprint != creator.fingerprint) {
    throw const FormatException();
  }
  final result = await _shell(
    container,
    (shell) => shell.run('''
python3 - <<'PROXMIE_ADDON_CLEANUP'
import json,os,stat,subprocess
e=json.loads(${InstallationRunner.quote(jsonEncode({'id': addon.id, 'settings': addon.settings.digest, 'code': addon.runnerDigest, 'vmid': addon.settings.vmid}))})
assert e['vmid']!=100
assert subprocess.run(['systemctl','is-active','--quiet','proxmie-'+e['id']+'.service']).returncode!=0
p='/var/lib/proxmie-installs/'+e['id'];st=os.lstat(p)
assert stat.S_ISDIR(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o700 and set(os.listdir(p))=={'state.json','runner.sh'}
for name in ('state.json','runner.sh'):
 st=os.lstat(p+'/'+name);assert stat.S_ISREG(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o600
with open(p+'/state.json') as f:r=json.load(f)
assert all(r[k]==e[k] for k in e) and r['phase'] in ('complete','failed')
assert subprocess.check_output(['pct','status',str(e['vmid'])],text=True).strip()=='status: stopped'
os.unlink(p+'/state.json');os.unlink(p+'/runner.sh');os.rmdir(p)
print('{"removed":true}')
PROXMIE_ADDON_CLEANUP
'''),
  );
  if ((jsonDecode(result) as Map)['removed'] != true) {
    throw const FormatException();
  }
}
