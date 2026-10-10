import 'dart:convert';

import 'package:crypto/crypto.dart';

import '../domain/installation.dart';
import '../domain/script_catalog.dart';
import 'installation_runner.dart';

/// Selected noninteractive adapters. No catalog command or upstream helper runs.
abstract final class ExpandedInstallationRunner {
  static String _q(String value) => InstallationRunner.quote(value);
  static String codeDigest(InstallationAdapter adapter) => sha256
      .convert(
        utf8.encode(
          'proxmie-selected-targets-3\n${adapter.slug}\n${adapter.applicationVersion}\n${adapter.artifactUrl}\n${adapter.artifactSha256}\n$_common\n$_vm\n$_addon\n$_host\n$_policies\n$_guestCheck\n$_glances',
        ),
      )
      .toString();

  /// Bounded read-only discovery returns only allowlisted configuration facts.
  static String inspect(String node, ScriptTarget target, {int? vmid}) {
    if (!RegExp(r'^[A-Za-z0-9_.-]{1,64}$').hasMatch(node) ||
        !{ScriptTarget.host, ScriptTarget.guestAddon}.contains(target) ||
        (target == ScriptTarget.guestAddon && (vmid == null || vmid <= 100))) {
      throw InstallationSettings.invalid;
    }
    return '''
python3 - <<'PROXMIE_TARGET'
import hashlib,json,os,re,subprocess
node=${_q(node)}
$_policies
$_guestCheck
${target == ScriptTarget.host ? "rows=policies();print(json.dumps({'digest':digest(rows),'governors':sorted(set.intersection(*(set(r['available']) for r in rows))), 'currentGovernors':sorted(set(r['current'] for r in rows)), 'policyCount':len(rows)}))" : "vmid=$vmid\nc=guest_config(node,vmid)\ntry:guest_check(vmid)\nexcept TargetPreflightError as error:error.report();raise SystemExit(0)\nprint(json.dumps({'digest':digest(c),'hostname':c['hostname']}))"}
PROXMIE_TARGET
''';
  }

  static String preflight(InstallationSettings settings) {
    settings.validate();
    return '''
set -euo pipefail
test "\$(id -u)" = 0
test "\$(uname -m)" = x86_64
v=\$(pveversion | cut -d/ -f2); case "\$v" in 8.*|9.*) ;; *) exit 1;; esac
for c in pvesh python3 systemd-run sha256sum flock base64; do command -v "\$c" >/dev/null; done
python3 - <<'PROXMIE_PREFLIGHT'
import hashlib,json,os,re,shutil,subprocess
s=json.loads(${_q(jsonEncode(settings.toJson()))})
$_policies
$_guestCheck
${switch (settings.target) {
      ScriptTarget.createVm => r'''
for command in ('qm','pvesm','qemu-img','xz','curl'): assert shutil.which(command)
subprocess.run(['pvesh','get','/cluster/nextid','--vmid',str(s['vmid'])],check=True,stdout=subprocess.DEVNULL)
links=json.loads(subprocess.check_output(['ip','-j','link','show','dev',s['bridge']]))
assert len(links)==1 and 'UP' in links[0]['flags']
st=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+s['node']+'/storage/'+s['storage']+'/status','--output-format','json']))
assert st['active']==1 and st['enabled']==1 and 'images' in st['content'].split(',')
assert int(st['avail']) >= (s['diskGiB']+1)*1073741824
assert shutil.disk_usage('/var/lib').free >= 6*1073741824
assert s['cores'] <= int(subprocess.check_output(['nproc']))
assert next(int(l.split()[1])*1024 for l in open('/proc/meminfo') if l.startswith('MemAvailable:')) >= (s['memoryMiB']+256)*1048576
''',
      ScriptTarget.guestAddon => r'''
c=guest_config(s['node'],s['vmid']);assert c['hostname']==s['hostname'] and digest(c)==s['targetDigest']
try:guest_check(s['vmid'])
except TargetPreflightError as error:error.report();raise SystemExit(0)
''',
      ScriptTarget.host => r'''
rows=policies();assert digest(rows)==s['targetDigest']
assert all(s['governor'] in r['available'] for r in rows)
''',
      _ => throw InstallationSettings.invalid,
    }}
print('{"preflight":"ok","architecture":"x86_64"}')
PROXMIE_PREFLIGHT
''';
  }

  static String launch(InstallationRecord record, InstallationAdapter adapter) {
    final s = record.settings;
    s.validate();
    if (s.target != adapter.target ||
        adapter.withdrawn ||
        InstallationAdapters.bySlug(adapter.slug) != adapter) {
      throw InstallationSettings.invalid;
    }
    final runner =
        '''
#!/bin/bash
set -Eeuo pipefail
export P_RUN=${_q(record.id)} P_DIR=${_q('/var/lib/proxmie-installs/${record.id}')}
export P_NODE=${_q(s.node)} P_VMID=${s.vmid} P_SETTINGS=${_q(s.digest)} P_CODE=${_q(record.runnerDigest)}
export P_PLAN=${_q(jsonEncode(s.toJson()))}
export P_MARKER=${_q('proxmie:${record.id}:${s.digest}:${record.runnerDigest}')}
export P_URL=${_q(adapter.artifactUrl)} P_HASH=${_q(adapter.artifactSha256)}
$_common
${switch (s.target) {
          ScriptTarget.createVm => _vm,
          ScriptTarget.guestAddon => _addon,
          ScriptTarget.host => _host,
          _ => throw InstallationSettings.invalid,
        }}
''';
    return InstallationRunner.detached(
      record,
      runner,
      runtimeSeconds: s.target == ScriptTarget.createVm ? 4500 : 1800,
    );
  }

  static String status(InstallationRecord record) =>
      '''
python3 - <<'PROXMIE_STATUS'
import hashlib,json,os,re,stat,subprocess
s=json.loads(${_q(jsonEncode(record.settings.toJson()))})
e=json.loads(${_q(jsonEncode({'id': record.id, 'settings': record.settings.digest, 'code': record.runnerDigest, 'vmid': record.settings.vmid}))})
$_policies
$_guestCheck
try:
 p='/var/lib/proxmie-installs/'+e['id']+'/state.json'
 st=os.lstat(p);assert stat.S_ISREG(st.st_mode) and st.st_uid==0 and stat.S_IMODE(st.st_mode)==0o600 and st.st_size<8192
 with open(p) as f:r=json.load(f)
 assert all(r[k]==e[k] for k in e)
 if r['phase']=='complete':
  assert r['verified'] is True
${switch (record.settings.target) {
        ScriptTarget.createVm => "  c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+s['node']+'/qemu/'+str(s['vmid'])+'/config','--output-format','json']))\n  assert c['description'] in ('proxmie:'+e['id']+':'+e['settings']+':'+e['code'],'proxmie:'+e['id']+':'+e['settings']+':'+e['code']+'\\n')\n  assert c['name']==s['hostname'] and c['onboot']==0 and c['bios']=='ovmf' and c['boot']=='order=scsi0' and 'scsi0' in c and 'efidisk0' in c\n  assert r['evidence']=='appliance'",
        ScriptTarget.guestAddon => "  c=guest_config(s['node'],s['vmid'],False);assert digest(c)==s['targetDigest'] and c['hostname']==s['hostname']\n  assert r['evidence']=='glances-local-server'",
        ScriptTarget.host => "  assert r['evidence']=='governor-readback'\n  assert type(r['policies'])==int and 1<=r['policies']<=256",
        _ => throw InstallationSettings.invalid,
      }}
 elif r['phase']=='running' and subprocess.run(['systemctl','is-active','--quiet','proxmie-'+e['id']+'.service']).returncode!=0:
  r['phase']='uncertain';r['step']='interrupted'
 print(json.dumps(r))
except Exception:
 print(json.dumps(dict(e,phase='uncertain',step='unverified',verified=False)))
PROXMIE_STATUS
''';

  // Hash canonical structured config, rather than the presentation of pct config.
  static const _guestCheck = r'''
def digest(value):
 return hashlib.sha256(json.dumps(value,sort_keys=True,separators=(',',':')).encode()).hexdigest()
def guest_config(node,vmid,require_running=True):
 assert vmid>100
 c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+node+'/lxc/'+str(vmid)+'/config','--output-format','json'],timeout=10))
 c.pop('digest',None)
 assert c['unprivileged']==1 and c['ostype']=='debian' and not c.get('lock')
 assert subprocess.check_output(['pct','status',str(vmid)],text=True,timeout=10).strip() in (('status: running',) if require_running else ('status: running','status: stopped'))
 return c
class TargetPreflightError(Exception):
 def __init__(self,reason):self.reason=reason
 def report(self):print(json.dumps({'preflight':'blocked','reason':self.reason,'architecture':'x86_64'}))
def guest_check(vmid):
 command=r"""set -euo pipefail
stage=1
trap 'exit "$stage"' ERR
test "$(. /etc/os-release; echo "$ID:$VERSION_ID")" = debian:13
stage=2
test "$(dpkg --print-architecture)" = amd64
stage=3
test ! -e /etc/pve
test ! -e /etc/glances
test ! -e /etc/systemd/system/glances.service
test ! -L /etc/systemd/system/glances.service
test ! -e /etc/systemd/system/glances.service.d
test ! -e /opt/glances;test ! -L /opt/glances
! command -v glances >/dev/null
! dpkg-query -W -f='${db:Status-Status}' glances 2>/dev/null | grep -Fx installed
stage=4
test "$(df --output=avail / | tail -n 1)" -gt 1048576
stage=5
for c in dpkg-query apt-get bash systemctl ss;do command -v "$c" >/dev/null;done
stage=6
test "$(readlink -f /root)" = /root
"""
 r=subprocess.run(['pct','exec',str(vmid),'--','bash','-c',command],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=15)
 if r.returncode!=0:
  raise TargetPreflightError({1:'guest-os',2:'guest-architecture',3:'existing-glances',4:'guest-space',5:'guest-commands',6:'guest-root'}.get(r.returncode,'guest-unavailable'))
''';

  static const _policies = r'''
def policies():
 base='/sys/devices/system/cpu/cpufreq'
 rows=[]
 for name in sorted(os.listdir(base)):
  if not re.fullmatch(r'policy[0-9]+',name):continue
  p=base+'/'+name
  assert os.path.realpath(p)==p and os.path.isdir(p)
  for key in ('scaling_governor','scaling_available_governors'):
   assert os.path.realpath(p+'/'+key)==p+'/'+key
  with open(p+'/scaling_governor') as f:current=f.read(128).strip()
  with open(p+'/scaling_available_governors') as f:available=f.read(1024).split()
  allowed={'performance','powersave','schedutil','ondemand','conservative','userspace'}
  assert current in allowed and available and set(available)<=allowed
  rows.append({'policy':name,'current':current,'available':sorted(set(available))})
 assert 1<=len(rows)<=256
 return rows
''';

  static const _common = r'''
umask 077
write_state() {
 P_PHASE="$1" P_STEP="$2" P_VERIFIED="${3:-false}" python3 - <<'PROXMIE_STATE'
import json,os
s=json.loads(os.environ['P_PLAN'])
d={'id':os.environ['P_RUN'],'settings':os.environ['P_SETTINGS'],'code':os.environ['P_CODE'],
'vmid':int(os.environ['P_VMID']),'phase':os.environ['P_PHASE'],'step':os.environ['P_STEP'],
'verified':os.environ['P_VERIFIED']=='true'}
if d['verified']:
 d['evidence']={'createVm':'appliance','guestAddon':'glances-local-server','host':'governor-readback'}[s['target']]
 if s['target']=='host':
  with open(os.environ['P_DIR']+'/previous.json') as f:d['policies']=len(json.load(f))
p=os.environ['P_DIR']+'/state.json'
with open(p+'.new','w') as f:json.dump(d,f);f.flush();os.fsync(f.fileno())
os.chmod(p+'.new',0o600);os.replace(p+'.new',p)
fd=os.open(os.environ['P_DIR'],os.O_DIRECTORY);os.fsync(fd);os.close(fd)
PROXMIE_STATE
}
P_STEP=preparing
trap 'write_state failed "$P_STEP" || true' ERR
trap 'write_state failed interrupted || true; exit 1' TERM INT
exec 9>/var/lib/proxmie-installs/creation.lock
flock --nonblock 9
write_state running preparing
''';

  static const _vm = r'''
P_STEP=installing
write_state running "$P_STEP"
# Large appliances can exceed ten minutes on a slow link. Keep a private,
# hash-named partial artifact for an explicitly reviewed later attempt. A final
# full checksum remains mandatory before creating any VM.
P_DOWNLOAD=$(python3 - <<'PROXMIE_DOWNLOAD'
import os,re,stat
b='/var/lib/proxmie-installs/downloads';os.umask(0o077)
assert re.fullmatch(r'[a-f0-9]{64}',os.environ['P_HASH'])
if not os.path.lexists(b):os.mkdir(b,0o700)
s=os.lstat(b);assert stat.S_ISDIR(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o700
p=b+'/'+os.environ['P_HASH']+'.xz'
if os.path.lexists(p):
 s=os.lstat(p);assert stat.S_ISREG(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o600 and s.st_size<=734003200
print(p)
PROXMIE_DOWNLOAD
)
if ! { test -f "$P_DOWNLOAD" && printf '%s  %s\n' "$P_HASH" "$P_DOWNLOAD" | sha256sum --check --status 2>/dev/null; }; then
 curl --ipv4 --proto '=https' --tlsv1.2 --fail --location --connect-timeout 15 --max-time 3600 --speed-limit 1024 --speed-time 120 --max-filesize 734003200 --continue-at - "$P_URL" -o "$P_DOWNLOAD"
fi
printf '%s  %s\n' "$P_HASH" "$P_DOWNLOAD" | sha256sum --check --status
mv "$P_DOWNLOAD" "$P_DIR/image.xz"
printf '%s  %s/image.xz\n' "$P_HASH" "$P_DIR" | sha256sum --check --status
python3 - <<'PROXMIE_IMAGE'
import json,lzma,os,subprocess
s=json.loads(os.environ['P_PLAN']);d=os.environ['P_DIR']
with lzma.open(d+'/image.xz') as src,open(d+'/image.qcow2','xb') as dst:
 size=0
 while True:
  b=src.read(1048576)
  if not b:break
  size+=len(b);assert size<=4*1073741824
  dst.write(b)
info=json.loads(subprocess.check_output(['qemu-img','info','--output=json',d+'/image.qcow2']))
assert info['format']=='qcow2' and not info.get('backing-filename') and info['virtual-size']<=s['diskGiB']*1073741824
PROXMIE_IMAGE
P_STEP=creating
write_state running "$P_STEP"
python3 - <<'PROXMIE_VM'
import json,os,re,subprocess
s=json.loads(os.environ['P_PLAN']);vmid=str(s['vmid']);node=s['node'];marker=os.environ['P_MARKER']
def run(args):return subprocess.run(args,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
def config():
 c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+node+'/qemu/'+vmid+'/config','--output-format','json']))
 assert c['description'] in (marker,marker+'\n') and c['name']==s['hostname'] and c['onboot']==0
 assert subprocess.check_output(['qm','status',vmid],text=True).strip()=='status: stopped'
 return c
run(['pvesh','get','/cluster/nextid','--vmid',vmid])
net='virtio,bridge='+s['bridge']+(',tag='+str(s['vlan']) if s['vlan'] is not None else '')
run(['qm','create',vmid,'--name',s['hostname'],'--description',marker,'--cores',str(s['cores']),
 '--memory',str(s['memoryMiB']),'--machine','q35','--bios','ovmf','--ostype','l26',
 '--scsihw','virtio-scsi-pci','--net0',net,'--onboot','0','--agent','enabled=1','--serial0','socket'])
c=config();assert not any(k.startswith(('scsi','sata','ide','unused','efidisk')) and k!='scsihw' for k in c)
run(['qm','importdisk',vmid,os.environ['P_DIR']+'/image.qcow2',s['storage'],'--format','raw'])
c=config();unused=[k for k in c if re.fullmatch(r'unused[0-9]+',k)]
assert unused==['unused0']
vol=c['unused0'];assert vol.startswith(s['storage']+':') and ',' not in vol and '\n' not in vol
# Bind the imported volume from structured config, never parse terminal output.
run(['qm','set',vmid,'--scsi0',vol+',discard=on,ssd=1','--efidisk0',s['storage']+':0,efitype=4m,pre-enrolled-keys=0','--boot','order=scsi0'])
c=config();assert 'unused0' not in c and c['scsi0'].split(',')[0]==vol
if 'size='+str(s['diskGiB'])+'G' not in c['scsi0'].split(','):
 run(['qm','resize',vmid,'scsi0',str(s['diskGiB'])+'G'])
c=config();assert c['bios']=='ovmf' and c['machine'].startswith('q35') and c['boot']=='order=scsi0'
for key,expected in (('cores',s['cores']),('memory',s['memoryMiB'])):
 v=c[key];assert type(v) in (int,str) and str(v).isascii() and str(v).isdecimal() and int(v)==expected
assert 'size='+str(s['diskGiB'])+'G' in c['scsi0'].split(',') and 'efitype=4m' in c['efidisk0']
PROXMIE_VM
P_STEP=verifying
write_state running "$P_STEP"
# Keep only the small private runner/evidence files for recovery.
rm "$P_DIR/image.xz" "$P_DIR/image.qcow2"
write_state complete complete true
trap - ERR TERM INT
''';

  static String get _addon =>
      '''
P_STEP=installing
write_state running "\$P_STEP"
python3 - <<'PROXMIE_ADDON'
import hashlib,json,os,re,subprocess
$_guestCheck
s=json.loads(os.environ['P_PLAN'])
c=guest_config(s['node'],s['vmid']);assert c['hostname']==s['hostname'] and digest(c)==s['targetDigest']
guest_check(s['vmid'])
script=${jsonEncode(_glances)}
subprocess.run(['pct','exec',str(s['vmid']),'--','bash','-se'],input=script,text=True,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
c=guest_config(s['node'],s['vmid']);assert digest(c)==s['targetDigest']
PROXMIE_ADDON
P_STEP=verifying
write_state running "\$P_STEP"
write_state complete complete true
trap - ERR TERM INT
''';

  static String get _glances =>
      '''
set -euo pipefail
umask 022
test "\$(. /etc/os-release; echo "\$ID:\$VERSION_ID")" = debian:13
test "\$(dpkg --print-architecture)" = amd64
test ! -e /etc/pve
test ! -e /opt/glances; test ! -L /opt/glances
! command -v glances >/dev/null
! dpkg-query -W -f='\${db:Status-Status}' glances 2>/dev/null | grep -Fx installed
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq -o APT::Update::Error-Mode=any -o Acquire::ForceIPv4=true
apt-get install -y -qq -o DPkg::Lock::Timeout=60 -o Acquire::ForceIPv4=true --no-install-recommends ca-certificates curl
work=\$(mktemp -d /tmp/proxmie-glances.XXXXXXXX)
trap 'rm -rf "\$work"' EXIT
curl --ipv4 --proto '=https' --tlsv1.2 --fail --location --connect-timeout 15 --max-time 300 --max-filesize 8388608 ${_q(InstallationAdapters.bySlug('glances')!.artifactUrl)} -o "\$work/application.deb"
printf '%s  %s/application.deb\\n' ${_q(InstallationAdapters.bySlug('glances')!.artifactSha256)} "\$work" | sha256sum --check --status
# This reviewed Debian package supplies the CLI and loopback XML-RPC service.
# Do not run the upstream pip/uv installer or enable a web/public listener.
apt-get install -y -qq -o DPkg::Lock::Timeout=60 -o Acquire::ForceIPv4=true --no-install-recommends "\$work/application.deb"
test "\$(dpkg-query -W -f='\${Version}' glances)" = '4.3.1+dfsg-1'
glances --version | grep -E '^Glances version:[[:space:]]+4[.]3[.]1[[:space:]]*\$' >/dev/null
systemctl enable --now glances
for n in \$(seq 1 30); do
  if systemctl is-active --quiet glances && test "\$(ss -H -ltn 'sport = :61209' | awk '{print \$4}')" = '127.0.0.1:61209'; then exit 0; fi
  sleep 1
done
exit 1
''';

  static String get _host =>
      '''
P_STEP=installing
write_state running "\$P_STEP"
python3 - <<'PROXMIE_GOVERNOR'
import hashlib,json,os,re
$_policies
$_guestCheck
s=json.loads(os.environ['P_PLAN']);rows=policies()
assert digest(rows)==s['targetDigest'] and all(s['governor'] in r['available'] for r in rows)
p=os.environ['P_DIR']+'/previous.json'
with open(p,'x') as f:json.dump(rows,f);f.flush();os.fsync(f.fileno())
os.chmod(p,0o600)
fd=os.open(os.environ['P_DIR'],os.O_DIRECTORY);os.fsync(fd);os.close(fd)
expected=[dict(r) for r in rows]
for i,r in enumerate(rows):
 # Fail on topology/state change before each write. Do not touch cron/services.
 assert policies()==expected
 path='/sys/devices/system/cpu/cpufreq/'+r['policy']+'/scaling_governor'
 with open(path,'w') as f:f.write(s['governor'])
 expected[i]['current']=s['governor']
assert policies()==expected
PROXMIE_GOVERNOR
P_STEP=verifying
write_state running "\$P_STEP"
write_state complete complete true
trap - ERR TERM INT
''';
}
