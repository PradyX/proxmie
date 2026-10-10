import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';
import 'package:proxmie/features/brief/application/guest_pins.dart';
import 'package:proxmie/features/brief/data/companion_pref_store.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/application/console_controller.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/scripts/application/catalog_controller.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/application/upstream_runs.dart';
import 'package:proxmie/features/scripts/data/installation_runner.dart';
import 'package:proxmie/features/scripts/data/installation_store.dart';
import 'package:proxmie/features/scripts/data/node_shell.dart';
import 'package:proxmie/features/scripts/data/upstream_terminal_execution.dart';
import 'package:proxmie/features/scripts/domain/installation.dart';
import 'package:proxmie/features/scripts/domain/script_catalog.dart';
import 'package:proxmie/features/scripts/domain/upstream_script.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';

// Selected Road Map 6 acceptance only. Every action consumes an explicit cache
// selector. Default discovery is read-only; restore/reconcile never resubmits.
const _prefix = 'PROXMIE_ROADMAP6';
const _key = 'proxmie.scripts.roadmap6-check.v1';
const _node = 'proxmox';

class _Store implements CompanionPrefStore {
  final _real = SecureCompanionPrefStore();
  String _map(String key) => key == UpstreamRunsController.key ? _key : key;
  @override
  Future<String?> load(String key) => _real.load(_map(key));
  @override
  Future<void> save(String key, String value) => _real.save(_map(key), value);
}

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final label = ValueNotifier('Read-only Road Map 6 discovery');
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
  final c = ProviderContainer(
    overrides: [companionPrefProvider.overrideWithValue(_Store())],
  );
  final lease = Object();
  var stage = 'connect';
  try {
    final cache = await getTemporaryDirectory();
    final selector = File('${cache.path}/proxmie-roadmap6-mode');
    final mode = await selector.exists()
        ? (await selector.readAsString()).trim()
        : 'discover';
    if (await selector.exists()) await selector.delete();
    if (!{
      'discover',
      'vm-submit',
      'vm-reconcile',
      'vm-cleanup',
      'vm-inspect',
      'vm-cache-partial',
      'vm-failed-cleanup',
      'host-submit',
      'host-reconcile',
      'host-restore',
      'generic-submit',
      'generic-inspect',
      'generic-diagnose',
      'generic-error',
      'generic-reconcile',
      'generic-audit',
      'generic-cleanup',
    }.contains(mode)) {
      throw const FormatException();
    }
    debugPrint('$_prefix MODE $mode');
    await c.read(liveConnectionProvider.notifier).restore();
    final live = c.read(liveConnectionProvider);
    if (!live.connected || live.verification == null) {
      throw const FormatException();
    }
    c.read(companionProvider);
    c.read(liveInventoryProvider.notifier).setMonitoring(lease, true);
    await _until(() => c.read(liveInventoryProvider).fresh);
    c.read(scriptCatalogProvider);
    await _until(() => c.read(scriptCatalogProvider).catalog != null);
    final controller = c.read(installationsProvider.notifier);
    await controller.load();
    final journal = c.read(upstreamRunsProvider.notifier);
    await journal.load();
    final hostFacts = await controller.inspectTarget(_node, ScriptTarget.host);
    if (mode == 'discover') {
      debugPrint('$_prefix HOST ${jsonEncode(hostFacts)}');
      final snapshot = c.read(liveInventoryProvider).snapshot!;
      debugPrint(
        '$_prefix STORAGE ${jsonEncode(snapshot.storages.where((s) => s.target.node == _node && s.content.contains('images')).map((s) => {'name': s.target.storage, 'free': s.free}).toList())}',
      );
      debugPrint(
        '$_prefix INVENTORY guests=${snapshot.guests.length} id116Free=${snapshot.guests.every((g) => g.id != 116)}',
      );
      final entry = c.read(scriptCatalogProvider).catalog!.entry('webmin');
      debugPrint(
        '$_prefix CATALOG webmin=${entry?.source} guest=${entry == null ? false : UpstreamScript.fromEntry(entry)?.allowsGuest}',
      );
      debugPrint('$_prefix PASS discovery; no writes');
      return;
    }
    if (mode.startsWith('generic-')) {
      stage = mode;
      await _generic(c, mode, cache);
      return;
    }
    final host = mode.startsWith('host-');
    final file = File(
      '${cache.path}/proxmie-roadmap6-${host ? 'host' : 'vm'}.json',
    );
    if (mode.endsWith('submit')) {
      if (await file.exists()) throw const FormatException();
      final baseline = jsonDecode(await _shell(c, _baseline)) as Map;
      InstallationSettings settings;
      if (host) {
        final available = (hostFacts['governors'] as List).cast<String>();
        final current = (hostFacts['currentGovernors'] as List).cast<String>();
        final choices = available.where((g) => !current.contains(g)).toList();
        if (choices.isEmpty) throw const FormatException();
        settings = InstallationSettings.host(
          node: _node,
          governor: choices.contains('powersave') ? 'powersave' : choices.first,
          targetDigest: hostFacts['digest'] as String,
        );
      } else {
        final sub = c.listen(nodeDiscoveryProvider(_node), (_, _) {});
        try {
          await _until(() => c.read(nodeDiscoveryProvider(_node)).ready);
          final discovery = c.read(nodeDiscoveryProvider(_node));
          final snapshot = c.read(liveInventoryProvider).snapshot!;
          final stores = snapshot.storages
              .where(
                (s) =>
                    s.target.node == _node &&
                    s.content.contains('images') &&
                    (s.free ?? 0) >= 33 * 1073741824,
              )
              .toList();
          if (stores.isEmpty ||
              !discovery.discovery!.bridges.contains('vmbr0')) {
            throw const FormatException();
          }
          settings = InstallationSettings.vm(
            node: _node,
            vmid: discovery.nextId!.suggested,
            hostname: 'proxmie-haos-pilot',
            storage: stores.first.target.storage,
            bridge: 'vmbr0',
          );
        } finally {
          sub.close();
        }
      }
      debugPrint('$_prefix PLAN ${jsonEncode(settings.toJson())}');
      final saved = <String, Object?>{
        'baseline': baseline,
        'settings': settings.toJson(),
      };
      await file.writeAsString(jsonEncode(saved), flush: true);
      stage = 'prepare';
      final ticket = await controller.prepare(
        InstallationAdapters.bySlug(host ? 'scaling-governor' : 'haos-vm')!,
        settings,
      );
      stage = 'submit';
      try {
        final run = await controller.submit(ticket);
        debugPrint(
          '$_prefix ACCEPTED ${host ? 'host' : 'vm'} vmid=${run.settings.vmid}',
        );
      } finally {
        final runs = c
            .read(installationsProvider)
            .records
            .where((r) => r.settings.digest == settings.digest);
        if (runs.length == 1) {
          saved['id'] = runs.single.id;
          await file.writeAsString(jsonEncode(saved), flush: true);
        }
      }
      return;
    }
    final saved = jsonDecode(await file.readAsString()) as Map;
    var run = c
        .read(installationsProvider)
        .records
        .singleWhere((r) => r.id == saved['id']);
    if (run.connectionId != live.saved!.id ||
        run.fingerprint != live.verification!.certificate.fingerprint ||
        run.settings.node != _node ||
        run.settings.target !=
            (host ? ScriptTarget.host : ScriptTarget.createVm) ||
        (!host && run.settings.hostname != 'proxmie-haos-pilot')) {
      throw const FormatException();
    }
    debugPrint('$_prefix RESTORED phase=${run.phase.name} step=${run.step}');
    if (mode == 'vm-cache-partial') {
      final facts =
          jsonDecode(
                await _shell(c, _cachePartial(run, saved['baseline'] as Map)),
              )
              as Map;
      if (facts['cachedPartial'] != true ||
          facts['existingGuestsPreserved'] != true) {
        throw const FormatException();
      }
      final store = c.read(installationStoreProvider);
      await store.save(
        (await store.load()).where((r) => r.id != run.id).toList(),
      );
      await file.delete();
      debugPrint(
        '$_prefix PASS failed download partial retained privately; no VM created; old runner removed; a fresh review is required',
      );
      return;
    }
    if (mode == 'vm-inspect') {
      final facts = jsonDecode(
        await _shell(
          c,
          "python3 -c ${_q("import json,os,subprocess; p='/var/lib/proxmie-installs/${run.id}'; c=json.loads(subprocess.check_output(['pvesh','get','/nodes/proxmox/qemu/${run.settings.vmid}/config','--output-format','json'])) if os.path.isfile('/etc/pve/qemu-server/${run.settings.vmid}.conf') else {}; print(json.dumps({'downloadBytes':os.path.getsize(p+'/image.xz') if os.path.isfile(p+'/image.xz') else 0,'qcowBytes':os.path.getsize(p+'/image.qcow2') if os.path.isfile(p+'/image.qcow2') else 0,'guestExists':bool(c),'config':{k:v for k,v in c.items() if k in ['name','cores','memory','bios','machine','onboot','scsihw','scsi0','efidisk0','unused0','boot','net0','lock','agent']}}))")}",
        ),
      );
      debugPrint('$_prefix VM_PROGRESS ${jsonEncode(facts)}');
      return;
    }
    if (mode.endsWith('reconcile')) {
      stage = 'reconcile';
      for (var n = 0; n < 180; n++) {
        await controller.reconcile(run);
        final state = c.read(installationsProvider);
        if (state.failure != null) throw state.failure!;
        run = state.records.singleWhere((r) => r.id == run.id);
        debugPrint('$_prefix STATUS phase=${run.phase.name} step=${run.step}');
        if ({
          InstallationPhase.complete,
          InstallationPhase.failed,
        }.contains(run.phase)) {
          if (run.phase != InstallationPhase.complete) {
            throw const FormatException();
          }
          final audit =
              jsonDecode(
                    await _shell(
                      c,
                      _audit(run, saved['baseline'] as Map, false),
                    ),
                  )
                  as Map;
          if (audit.values.any((v) => v != true)) throw const FormatException();
          debugPrint(
            '$_prefix PASS independent ${host ? 'CPU policy readback' : 'HAOS stopped VM import/configuration'}; restart recovery; no replay',
          );
          return;
        }
        await Future<void>.delayed(const Duration(seconds: 5));
      }
      throw const FormatException();
    }
    stage = 'cleanup';
    if (mode == 'vm-failed-cleanup') {
      await _shell(c, '''
python3 - <<'P'
import os,stat,json,hashlib,subprocess
p='/var/lib/proxmie-installs/'+${_q(run.id)}
with open(p+'/state.json') as f:s=json.load(f)
assert s['id']==${_q(run.id)} and s['phase']=='failed' and s['step']=='creating' and s['settings']==${_q(run.settings.digest)} and s['code']==${_q(run.runnerDigest)}
assert subprocess.run(['systemctl','is-active','--quiet','proxmie-'+s['id']+'.service']).returncode!=0
c=json.loads(subprocess.check_output(['pvesh','get','/nodes/proxmox/qemu/'+str(s['vmid'])+'/config','--output-format','json']))
assert c['description'].strip()=='proxmie:'+s['id']+':'+s['settings']+':'+s['code'] and c['name']=='proxmie-haos-pilot'
assert subprocess.check_output(['qm','status',str(s['vmid'])],text=True).strip()=='status: stopped'
x=p+'/image.xz';st=os.lstat(x);assert stat.S_ISREG(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o600 and st.st_size==510014132
assert hashlib.file_digest(open(x,'rb'),'sha256').hexdigest()==${_q(InstallationAdapters.bySlug('haos-vm')!.artifactSha256)}
d='/var/lib/proxmie-installs/downloads';st=os.lstat(d);assert stat.S_ISDIR(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o700
y=d+'/'+${_q(InstallationAdapters.bySlug('haos-vm')!.artifactSha256)}+'.xz';assert not os.path.lexists(y)
os.rename(x,y)
f=os.open(d,os.O_RDONLY|os.O_DIRECTORY);os.fsync(f);os.close(f)
print('{"verifiedArtifactRetained":true}')
P
''');
    }
    final result =
        jsonDecode(await _shell(c, _audit(run, saved['baseline'] as Map, true)))
            as Map;
    if (result.values.any((v) => v != true)) throw const FormatException();
    final store = c.read(installationStoreProvider);
    await store.save(
      (await store.load()).where((r) => r.id != run.id).toList(),
    );
    await file.delete();
    debugPrint(
      '$_prefix PASS ${host ? 'original CPU governors restored' : 'owned HAOS VM removed; absence verified'}; runner removed; existing guests unchanged',
    );
  } catch (error) {
    debugPrint(
      '$_prefix FAIL stage=$stage category=${error is ConnectionFailure ? error.problem.name : 'contract'}; no replay',
    );
    label.value = 'Check failed at $stage; inspect saved run';
  } finally {
    c.read(liveInventoryProvider.notifier).setMonitoring(lease, false);
    c.dispose();
  }
}

Future<void> _until(bool Function() ready) async {
  for (var n = 0; n < 120 && !ready(); n++) {
    await Future<void>.delayed(const Duration(milliseconds: 500));
  }
  if (!ready()) throw const FormatException();
}

Future<String> _shell(ProviderContainer c, String script) async {
  final v = c.read(liveConnectionProvider).verification!;
  final auth = await c
      .read(liveConnectionProvider.notifier)
      .authenticationForRequest(v);
  final shell = await c.read(installationShellOpenerProvider)(v, auth, _node);
  try {
    return await shell.run(script);
  } finally {
    await shell.close();
  }
}

String _q(String value) => InstallationRunner.quote(value);
const _baseline = r'''
python3 - <<'P'
import hashlib,json,subprocess
c=subprocess.check_output(['pct','config','100']);assert b'hostname: heimdall-dashboard' in c.splitlines()
g=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
print(json.dumps({'config100':hashlib.sha256(c).hexdigest(),'status100':subprocess.check_output(['pct','status','100'],text=True).strip(),'guests':sorted((r['type'],r['vmid'],r['status']) for r in g)}))
P
''';

String _audit(InstallationRecord r, Map baseline, bool cleanup) =>
    '''
python3 - <<'P'
import hashlib,json,os,subprocess,shutil,stat,re
s=json.loads(${_q(jsonEncode(r.settings.toJson()))});b=json.loads(${_q(jsonEncode(baseline))})
id=${_q(r.id)};p='/var/lib/proxmie-installs/'+id
with open(p+'/state.json') as f:state=json.load(f)
assert state['id']==id and state['settings']==${_q(r.settings.digest)} and state['code']==${_q(r.runnerDigest)}
assert subprocess.run(['systemctl','is-active','--quiet','proxmie-'+id+'.service']).returncode!=0
result={}
if s['target']=='host':
 with open(p+'/previous.json') as f:rows=json.load(f)
 assert 1<=len(rows)<=256
 for row in rows:
  assert re.fullmatch(r'policy[0-9]+',row['policy']) and row['current'] in ('performance','powersave','schedutil','ondemand','conservative','userspace')
  path='/sys/devices/system/cpu/cpufreq/'+row['policy']+'/scaling_governor';assert os.path.realpath(path)==path
  with open(path) as f:assert f.read().strip() in (s['governor'],row['current'])
 if ${cleanup ? 'True' : 'False'}:
  for row in rows:
   path='/sys/devices/system/cpu/cpufreq/'+row['policy']+'/scaling_governor'
   with open(path,'w') as f:f.write(row['current'])
 for row in rows:
  with open('/sys/devices/system/cpu/cpufreq/'+row['policy']+'/scaling_governor') as f:assert f.read().strip()==(row['current'] if ${cleanup ? 'True' : 'False'} else s['governor'])
 result['policyReadback']=True
else:
 vmid=str(s['vmid']);marker='proxmie:'+id+':'+state['settings']+':'+state['code']
 c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+s['node']+'/qemu/'+vmid+'/config','--output-format','json']))
 assert c['description'] in (marker,marker+'\\n') and c['name']=='proxmie-haos-pilot' and c['onboot']==0
 assert subprocess.check_output(['qm','status',vmid],text=True).strip()=='status: stopped'
 assert c['bios']=='ovmf' and c['machine'].startswith('q35') and c['boot']=='order=scsi0' and int(c['cores'])==2 and int(c['memory'])==4096
 assert 'size=32G' in c['scsi0'].split(',') and 'efitype=4m' in c['efidisk0'] and 'pre-enrolled-keys=0' in c['efidisk0'] and c['agent']=='enabled=1'
 assert 'bridge=vmbr0' in c['net0'].split(',') and not any(k.startswith('unused') for k in c)
 vol=c['scsi0'].split(',')[0];assert vol.startswith(s['storage']+':')
 path=subprocess.check_output(['pvesm','path',vol],text=True).strip()
 info=json.loads(subprocess.check_output(['qemu-img','info','--output=json',path]));assert info['format']=='raw' and info['virtual-size']==32*1073741824
 result['vmIndependentConfig']=True
 if ${cleanup ? 'True' : 'False'}:
  subprocess.run(['qm','destroy',vmid,'--purge','1'],check=True,stdout=subprocess.DEVNULL)
  guests=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
  assert all(g['vmid']!=s['vmid'] for g in guests);result['absent']=True
if ${cleanup ? 'True' : 'False'}:
 st=os.lstat(p);assert stat.S_ISDIR(st.st_mode) and st.st_uid==0
 shutil.rmtree(p);assert not os.path.lexists(p);result['runnerRemoved']=True
assert hashlib.sha256(subprocess.check_output(['pct','config','100'])).hexdigest()==b['config100']
assert subprocess.check_output(['pct','status','100'],text=True).strip()==b['status100']
g=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
current=sorted([r['type'],r['vmid'],r['status']] for r in g if ${cleanup || r.settings.target == ScriptTarget.host ? 'True' : "r['vmid']!=${r.settings.vmid}"})
assert current==b['guests'];result['existingGuestsPreserved']=True
print(json.dumps(result))
P
''';

Future<void> _generic(ProviderContainer c, String mode, Directory cache) async {
  final journal = c.read(upstreamRunsProvider.notifier);
  final records = c.read(upstreamRunsProvider).records;
  final live = c.read(liveConnectionProvider);
  final verification = live.verification!;
  final receipt = File('${cache.path}/proxmie-roadmap6-generic.json');
  if (mode == 'generic-error') {
    final probe = r"""
import os,json,glob,stat,re,subprocess
r={'files':0,'categories':[],'jqPresent':subprocess.run(['sh','-c','command -v jq >/dev/null'],capture_output=True).returncode==0,'libInstalled':subprocess.run(['dpkg-query','-W','-f=${db:Status-Status}','libnet-ssleay-perl'],capture_output=True).stdout==b'installed'}
for p in (glob.glob('/root/.install-*.log.errinfo')+glob.glob('/tmp/*.log')+glob.glob('/tmp/*.log.errinfo'))[:12]:
 s=os.lstat(p)
 if not stat.S_ISREG(s.st_mode) or s.st_size>65536:continue
 text=open(p).read(65536).lower();r['files']+=1
 for label,words in {'dns':['could not resolve','temporary failure resolving'],'network':['failed to connect','could not connect','network is unreachable'],'space':['no space left'],'tls':['certificate verification failed'],'apt':['apt update','apt install','apt-get'],'dpkg':['dpkg was interrupted','error processing'],'proxy':['proxy']}.items():
  if any(w in text for w in words) and label not in r['categories']:r['categories'].append(label)
 matches=re.findall(r'^exit_code=([0-9]{1,3})$',text,re.M)
 if matches:r['recordedExit']=int(matches[-1])
 commands=re.findall(r'^command=(.*)$',text,re.M)
 if commands:
  c=commands[-1];r['commandCategory']=next((k for k in ('curl','apt','whiptail','fetch_and_deploy','systemctl','dpkg','_forge','get_lxc_ip','return','changepass','exit','json','release') if k in c),'other')
 lines=re.findall(r'^line=([0-9]{1,5})$',text,re.M)
 if lines:r['sourceLine']=int(lines[-1])
print(json.dumps(r))
""";
    final result = await _shell(
      c,
      'pct exec 116 --keep-env 0 -- python3 -I -c ${_q(probe)}',
    );
    debugPrint('$_prefix UPSTREAM_ERROR ${jsonEncode(jsonDecode(result))}');
    return;
  }
  if (mode == 'generic-diagnose') {
    final probe = r"""
import os,json,subprocess
r={'proxyEnvironment':any(os.environ.get(k) for k in ('http_proxy','https_proxy','HTTP_PROXY','HTTPS_PROXY','ALL_PROXY','all_proxy'))}
for key,url in {'api':'https://api.github.com/repos/webmin/webmin/releases/latest','asset':'https://github.com/webmin/webmin/releases/download/2.670/webmin_2.670_all.deb'}.items():
 for ipv4 in (False,True):
  p=subprocess.run(['curl','-fsSL','--connect-timeout','3','--max-time','8','-o','/dev/null']+(['--ipv4'] if ipv4 else [])+[url],capture_output=True,timeout=10)
  r[key+('IPv4' if ipv4 else 'Default')]=p.returncode
print(json.dumps(r))
""";
    final result = await _shell(c, 'python3 -c ${_q(probe)}');
    debugPrint('$_prefix NETWORK node=${jsonEncode(jsonDecode(result))}');
    final guestResult = await _shell(
      c,
      'pct exec 116 --keep-env 0 -- python3 -c ${_q(probe)}',
    );
    debugPrint('$_prefix NETWORK guest=${jsonEncode(jsonDecode(guestResult))}');
    return;
  }
  if (mode == 'generic-inspect') {
    final facts = await _shell(c, r"""
python3 - <<'P'
import json,subprocess
c=json.loads(subprocess.check_output(['pvesh','get','/nodes/proxmox/lxc/116/config','--output-format','json']))
assert c['hostname']=='proxmie-adguard-pilot' and c['description'].startswith('proxmie:install-') and c['unprivileged']==1
r={}
for name,cmd in {'python3':'command -v python3 >/dev/null','whiptail':'command -v whiptail >/dev/null','root':'test \"$(id -u)\" = 0','hostname':'test \"$(hostname)\" = proxmie-adguard-pilot','notNode':'test ! -d /etc/pve','webminAbsent':'test ! -e /etc/webmin'}.items():
 r[name]=subprocess.run(['pct','exec','116','--','sh','-c',cmd],capture_output=True,timeout=10).returncode==0
print(json.dumps(r))
P
""");
    debugPrint(
      '$_prefix GENERIC_PREFLIGHT ${jsonEncode(jsonDecode(facts))} records=${records.length}',
    );
    return;
  }
  if (mode == 'generic-cleanup') {
    if (records.length != 1 ||
        records.single.target.id != 116 ||
        records.single.reviewed) {
      throw const FormatException();
    }
    await PlatformSecureStorage.connectionRecords.delete(key: _key);
    if (await PlatformSecureStorage.connectionRecords.read(key: _key) != null) {
      throw const FormatException();
    }
    if (await receipt.exists()) await receipt.delete();
    debugPrint(
      '$_prefix PASS isolated generic journal removed; production attempts unchanged',
    );
    return;
  }
  if (mode != 'generic-submit') {
    if (records.length != 1 ||
        records.single.slug != 'webmin' ||
        records.single.target.id != 116 ||
        records.single.fingerprint != verification.certificate.fingerprint) {
      throw const FormatException();
    }
    final run = records.single;
    debugPrint(
      '$_prefix RESTORED generic=${run.evidence.name} exit=${run.exitCode} consoles=0 submissions=0',
    );
    if (mode == 'generic-reconcile') {
      await journal.reconcile(run);
      final saved = c.read(upstreamRunsProvider).records.single;
      if (saved.exitCode == null ||
          saved.evidence != UpstreamRunEvidence.exited ||
          saved.reviewed) {
        throw const FormatException();
      }
      debugPrint(
        '$_prefix PASS missed generic exit=${saved.exitCode} recovered from private target receipt; no replay',
      );
      return;
    }
    final result = await _shell(c, r'''
python3 - <<'P'
import json,subprocess
c=json.loads(subprocess.check_output(['pvesh','get','/nodes/proxmox/lxc/116/config','--output-format','json']))
assert c['hostname']=='proxmie-adguard-pilot' and c['description'].startswith('proxmie:install-')
assert subprocess.check_output(['pct','status','116'],text=True).strip()=='status: running'
script="test -f /etc/webmin/version; test -x /usr/share/webmin/miniserv.pl; systemctl is-active --quiet webmin; curl -kfsS --max-time 8 https://127.0.0.1:10000/ >/dev/null; test -x /opt/AdGuardHome/AdGuardHome; systemctl is-active --quiet AdGuardHome; curl -fsS --max-time 8 http://127.0.0.1:3000/ >/dev/null; ss -H -ltn 'sport = :10000' | grep -q ':10000'"
p=subprocess.run(['pct','exec','116','--','bash','-ec',script],capture_output=True,timeout=25)
assert p.returncode==0
print('{"webminPackageServiceHTTPS":true,"adguardPreserved":true}')
P
''');
    final facts = jsonDecode(result) as Map;
    if (facts.values.any((v) => v != true)) throw const FormatException();
    debugPrint(
      '$_prefix PASS independent Webmin files/service/HTTPS/listener and existing AdGuard verification',
    );
    return;
  }
  if (records.isNotEmpty) {
    throw const FormatException();
  }
  final baseline = jsonDecode(await _shell(c, _baseline)) as Map;
  await receipt.writeAsString(jsonEncode({'baseline': baseline}), flush: true);
  await _shell(c, r'''
python3 - <<'P'
import json,subprocess
c=json.loads(subprocess.check_output(['pvesh','get','/nodes/proxmox/lxc/116/config','--output-format','json']))
assert c['hostname']=='proxmie-adguard-pilot' and c['description'].startswith('proxmie:install-') and c['unprivileged']==1
status=subprocess.check_output(['pct','status','116'],text=True).strip()
if status=='status: stopped':subprocess.run(['pct','start','116'],check=True,stdout=subprocess.DEVNULL)
else:assert status=='status: running'
subprocess.run(['pct','exec','116','--keep-env','0','--','bash','-ec','apt-get update -qq -o Acquire::ForceIPv4=true && apt-get install -y -qq -o Acquire::ForceIPv4=true --no-install-recommends jq'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=180)
print('{"owned":true,"webminJqPrerequisite":true}')
P
''');
  final entry = c.read(scriptCatalogProvider).catalog!.entry('webmin');
  if (entry == null) throw const FormatException();
  final script = UpstreamScript.fromEntry(entry)!;
  if (!script.allowsGuest ||
      script.source.path !=
          '/community-scripts/ProxmoxVE/blob/main/tools/addon/webmin.sh') {
    throw const FormatException();
  }
  final target = ConsoleTarget(
    live.saved!.id,
    _node,
    GuestKind.container,
    116,
    ConsoleMode.terminal,
  );
  final consoleTarget = ConsoleTarget.node(live.saved!.id, _node);
  final subscription = c.listen(
    consoleSessionProvider(consoleTarget),
    (_, _) {},
  );
  final console = c.read(consoleSessionProvider(consoleTarget).notifier);
  StreamSubscription<String>? output;
  UpstreamTerminalExecution? execution;
  var promptAnswered = false;
  final entered = Completer<void>();
  final nonce = NodeShell.nonce();
  var buffer = '';
  UpstreamRun? attempt;
  final saves = <Future<void>>[];
  try {
    output = const Utf8Decoder(allowMalformed: true)
        .bind(console.incoming)
        .listen((text) {
          execution?.acceptOutput(text);
          buffer = (buffer + text).replaceAll('\r', '');
          if (buffer.length > 16384) {
            buffer = buffer.substring(buffer.length - 8192);
          }
          if (buffer.contains('\nPROXMIE_GUEST_$nonce\n') &&
              !entered.isCompleted) {
            entered.complete();
          }
          if (buffer.contains('Proceed?') && !promptAnswered) {
            promptAnswered = true;
            Future<void>.delayed(
              const Duration(milliseconds: 200),
              () => console.submitText('\r'),
            );
            debugPrint(
              '$_prefix PROMPT Webmin confirmation observed; Enter sent once',
            );
          }
        });
    await console.open();
    if (c.read(consoleSessionProvider(consoleTarget)).phase !=
        ConsolePhase.connected) {
      throw const FormatException();
    }
    console.resize(100, 30);
    execution = UpstreamTerminalExecution(
      submit: console.submitText,
      changed: () {},
    );
    await execution.prepare(requireReceipt: true);
    execution.interrupt();
    debugPrint(
      '$_prefix GENERIC node shell readiness verified; entering owned guest',
    );
    final guestShell =
        'test ! -d /etc/pve && test "\$(hostname)" = proxmie-adguard-pilot && test "\$(id -u)" = 0 || exit 1; '
        'export TERM=xterm-256color; printf "\\nPROXMIE_GUEST_%s\\n" "$nonce"; exec bash --noprofile --norc -i';
    console.submitText(
      'pct exec 116 --keep-env 0 -- bash -c ${_q(guestShell)}\r',
    );
    await entered.future.timeout(const Duration(seconds: 20));
    debugPrint(
      '$_prefix GENERIC exact guest shell verified; no installer sent yet',
    );
    execution = UpstreamTerminalExecution(
      submit: console.submitText,
      changed: () {
        final evidence = switch (execution?.phase) {
          UpstreamTerminalPhase.submitted =>
            UpstreamRunEvidence.submissionAttempted,
          UpstreamTerminalPhase.running => UpstreamRunEvidence.started,
          // Omit final observation: a new process must retrieve the target receipt.
          _ => null,
        };
        if (attempt != null && evidence != null) {
          saves.add(journal.observe(attempt.id, verification, evidence));
        }
      },
    );
    await execution.prepare(requireReceipt: true);
    attempt = await journal.reserve(target, script, verification);
    await journal.verifySubmission(attempt, verification);
    if (!execution.start(
      script,
      resultId: attempt.id,
      resultDigest: attempt.resultDigest,
    )) {
      throw const FormatException();
    }
    debugPrint('$_prefix GENERIC submitted once on owned LXC 116');
    for (
      var n = 0;
      n < 900 && execution.phase != UpstreamTerminalPhase.exited;
      n++
    ) {
      await Future<void>.delayed(const Duration(seconds: 1));
    }
    await Future.wait(saves);
    if (!promptAnswered || execution.exitCode != 0) {
      debugPrint(
        '$_prefix GENERIC result phase=${execution.phase.name} exit=${execution.exitCode} prompt=$promptAnswered',
      );
      throw const FormatException();
    }
    debugPrint(
      '$_prefix PASS actual cached Webmin upstream script, interactive prompt, exit=0; local final update deliberately omitted',
    );
  } finally {
    execution?.interrupt();
    console.close();
    await output?.cancel();
    subscription.close();
  }
}

String _cachePartial(InstallationRecord r, Map baseline) =>
    '''
python3 - <<'P'
import json,os,stat,shutil,subprocess,hashlib
p='/var/lib/proxmie-installs/'+${_q(r.id)};b=json.loads(${_q(jsonEncode(baseline))})
with open(p+'/state.json') as f:s=json.load(f)
assert s['id']==${_q(r.id)} and s['settings']==${_q(r.settings.digest)} and s['code']==${_q(r.runnerDigest)} and s['phase']=='failed' and s['step']=='installing'
assert subprocess.run(['systemctl','is-active','--quiet','proxmie-'+s['id']+'.service']).returncode!=0
subprocess.run(['pvesh','get','/cluster/nextid','--vmid',str(s['vmid'])],check=True,stdout=subprocess.DEVNULL)
x=p+'/image.xz';st=os.lstat(x);assert stat.S_ISREG(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o600 and 0<st.st_size<510014132
assert not os.path.lexists(p+'/image.qcow2')
d='/var/lib/proxmie-installs/downloads';os.umask(0o077)
if not os.path.lexists(d):os.mkdir(d,0o700)
st=os.lstat(d);assert stat.S_ISDIR(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o700
y=d+'/'+${_q(InstallationAdapters.bySlug('haos-vm')!.artifactSha256)}+'.xz';assert not os.path.lexists(y)
os.rename(x,y)
f=os.open(y,os.O_RDONLY|os.O_NOFOLLOW);os.fsync(f);os.close(f)
f=os.open(d,os.O_RDONLY|os.O_DIRECTORY);os.fsync(f);os.close(f)
shutil.rmtree(p)
assert hashlib.sha256(subprocess.check_output(['pct','config','100'])).hexdigest()==b['config100']
assert subprocess.check_output(['pct','status','100'],text=True).strip()==b['status100']
g=json.loads(subprocess.check_output(['pvesh','get','/cluster/resources','--type','vm','--output-format','json']))
assert sorted([r['type'],r['vmid'],r['status']] for r in g)==b['guests']
print('{"cachedPartial":true,"existingGuestsPreserved":true}')
P
''';
