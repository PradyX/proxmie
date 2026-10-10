import 'dart:convert';

import 'package:crypto/crypto.dart';

import '../domain/installation.dart';
import '../domain/script_catalog.dart';
import 'expanded_installation_runner.dart';

/// Our bounded creator and guest-only installers. Community Scripts' entry
/// and engine are reviewed provenance, not code fetched or sourced at runtime.
abstract final class InstallationRunner {
  static String quote(String text) => "'${text.replaceAll("'", "'\"'\"'")}'";
  static String codeDigest(InstallationAdapter adapter) =>
      adapter.target != ScriptTarget.createLxc
      ? ExpandedInstallationRunner.codeDigest(adapter)
      : sha256
            .convert(
              utf8.encode(
                '${InstallationAdapter.runnerRevision}\n$_runner\n${guestScript(adapter)}',
              ),
            )
            .toString();

  static String guestScript(InstallationAdapter adapter) {
    if (InstallationAdapters.bySlug(adapter.slug) != adapter) {
      throw InstallationSettings.invalid;
    }
    if (adapter.target != ScriptTarget.createLxc) {
      throw InstallationSettings.invalid;
    }
    final common =
        '''
set -euo pipefail
# Installation design reviewed against Community Scripts ${InstallationAdapter.sourceRevision}.
# Copyright (c) 2021-2026 tteck / community-scripts ORG. MIT notice in app assets.
P_GUEST_STAGE=10
trap 'exit "\$P_GUEST_STAGE"' ERR
test "\$(. /etc/os-release; echo "\$ID:\$VERSION_ID")" = debian:13
P_GUEST_STAGE=11
test "\$(dpkg --print-architecture)" = amd64
P_GUEST_STAGE=12
# pct start can return before DHCP and DNS are ready. Wait without replaying any install.
network_ready=false
for n in \$(seq 1 60); do
  if ip -4 route show default | grep -q '^default ' && timeout 5 getent ahostsv4 github.com >/dev/null; then network_ready=true; break; fi
  sleep 1
done
test "\$network_ready" = true
export DEBIAN_FRONTEND=noninteractive
P_GUEST_STAGE=13
apt-get update -qq -o APT::Update::Error-Mode=any -o Acquire::ForceIPv4=true
P_GUEST_STAGE=14
apt-get install -y -qq -o DPkg::Lock::Timeout=60 -o Acquire::ForceIPv4=true --no-install-recommends ca-certificates curl
P_GUEST_STAGE=15
curl --ipv4 --proto '=https' --tlsv1.2 --fail --location --connect-timeout 15 --max-time 300 \\
  ${quote(adapter.artifactUrl)} -o /tmp/proxmie-application
P_GUEST_STAGE=16
printf '%s  /tmp/proxmie-application\\n' ${quote(adapter.artifactSha256)} | sha256sum --check --status
P_GUEST_STAGE=17
''';
    return common + (adapter.slug == 'adguard' ? _adguard : _ntfy);
  }

  static String preflight(InstallationSettings settings) {
    settings.validate();
    if (settings.target != ScriptTarget.createLxc) {
      return ExpandedInstallationRunner.preflight(settings);
    }
    return '''
set -euo pipefail
test "\$(id -u)" = 0
test "\$(uname -m)" = x86_64
v=\$(pveversion | cut -d/ -f2); case "\$v" in 8.*|9.*) ;; *) exit 1;; esac
for c in pct pvesh pvesm python3 systemd-run sha256sum flock base64; do command -v "\$c" >/dev/null; done
pvesh get /cluster/nextid --vmid ${settings.vmid} >/dev/null
test -f "\$(pvesm path ${quote(settings.template)})"
python3 - <<'PROXMIE_PREFLIGHT'
import json, subprocess
s=json.loads(${quote(jsonEncode(settings.toJson()))})
links=json.loads(subprocess.check_output(['ip','-j','link','show','dev',s['bridge']]))
assert len(links)==1 and 'UP' in links[0]['flags']
status=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+s['node']+'/storage/'+s['storage']+'/status','--output-format','json']))
assert status['active']==1 and status['enabled']==1 and 'rootdir' in status['content'].split(',')
# The storage API reports bytes. pvesm's display table reports KiB and has no JSON option.
assert int(status['avail']) >= (s['diskGiB']+1)*1073741824
available=next(int(line.split()[1])*1024 for line in open('/proc/meminfo') if line.startswith('MemAvailable:'))
assert available >= (s['memoryMiB']+256)*1048576
assert s['cores'] <= int(subprocess.check_output(['nproc']))
print('{"preflight":"ok","architecture":"x86_64"}')
PROXMIE_PREFLIGHT
''';
  }

  static String launch(InstallationRecord record, InstallationAdapter adapter) {
    record.settings.validate();
    if (!RegExp(r'^install-[a-f0-9]{32}$').hasMatch(record.id) ||
        record.runnerDigest != codeDigest(adapter)) {
      throw InstallationSettings.invalid;
    }
    if (adapter.target != record.settings.target) {
      throw InstallationSettings.invalid;
    }
    if (adapter.target != ScriptTarget.createLxc) {
      return ExpandedInstallationRunner.launch(record, adapter);
    }
    final settings = record.settings;
    final marker =
        'proxmie:${record.id}:${settings.digest}:${record.runnerDigest}';
    final runner =
        '''
#!/bin/bash
set -Eeuo pipefail
export P_RUN=${quote(record.id)} P_DIR=${quote('/var/lib/proxmie-installs/${record.id}')} P_NODE=${quote(settings.node)}
export P_SETTINGS=${quote(settings.digest)} P_CODE=${quote(record.runnerDigest)}
export P_VMID=${settings.vmid} P_MARKER=${quote(marker)}
P_TEMPLATE=${quote(settings.template)}
P_HOSTNAME=${quote(settings.hostname)}
P_ROOTFS=${quote('${settings.storage}:${settings.diskGiB}')}
P_CORES=${settings.cores} P_MEMORY=${settings.memoryMiB}
P_NET=${quote(settings.net0)}
P_INSTALLER=${quote(base64Encode(utf8.encode(guestScript(adapter))))}
$_runner
''';
    return detached(record, runner);
  }

  static String detached(
    InstallationRecord record,
    String runner, {
    int runtimeSeconds = 1800,
  }) =>
      '''
set -euo pipefail
umask 077
python3 - <<'PROXMIE_DIRECTORY'
import os, stat
root='/var/lib/proxmie-installs'
os.makedirs(root,mode=0o700,exist_ok=True)
s=os.lstat(root)
assert stat.S_ISDIR(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o700
os.mkdir(root+${quote('/${record.id}')},0o700)
PROXMIE_DIRECTORY
dir=${quote('/var/lib/proxmie-installs/${record.id}')}
printf '%s' ${quote(base64Encode(utf8.encode(runner)))} | base64 --decode > "\$dir/runner.sh"
chmod 600 "\$dir/runner.sh"
systemd-run --quiet --collect --unit=${quote('proxmie-${record.id}')} \\
  --property=RuntimeMaxSec=$runtimeSeconds --property=UMask=0077 \\
  --property=StandardOutput=null --property=StandardError=null /bin/bash "\$dir/runner.sh"
printf '{"accepted":true}\\n'
''';

  /// Readback never relaunches an installer or modifies a guest. A lost
  /// completion file, stopped runner, or identity mismatch remains uncertain.
  static String status(InstallationRecord record) {
    if (!RegExp(r'^install-[a-f0-9]{32}$').hasMatch(record.id)) {
      throw InstallationSettings.invalid;
    }
    if (record.settings.target != ScriptTarget.createLxc) {
      return ExpandedInstallationRunner.status(record);
    }
    final expected = {
      'id': record.id,
      'settings': record.settings.digest,
      'code': record.runnerDigest,
      'vmid': record.settings.vmid,
      'node': record.settings.node,
    };
    return '''
python3 - <<'PROXMIE_STATUS'
import json, os, stat, subprocess
e=json.loads(${quote(jsonEncode(expected))})
p='/var/lib/proxmie-installs/'+e['id']+'/state.json'
try:
 s=os.lstat(p)
 assert stat.S_ISREG(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o600 and s.st_size<8192
 with open(p) as f: r=json.load(f)
 assert all(r[k]==e[k] for k in ('id','settings','code','vmid'))
 if r['phase']=='complete':
  c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+e['node']+'/lxc/'+str(e['vmid'])+'/config','--output-format','json']))
  marker='proxmie:'+e['id']+':'+e['settings']+':'+e['code']
  assert c['description'] in (marker,marker+'\\n')
  assert c['unprivileged']==1 and c['onboot']==0
  assert subprocess.check_output(['pct','status',str(e['vmid'])],text=True).strip() in ('status: stopped','status: running')
  assert r['verified'] is True
 elif r['phase']=='running':
  if subprocess.run(['systemctl','is-active','--quiet','proxmie-'+e['id']+'.service']).returncode!=0:
   r['phase']='uncertain';r['step']='interrupted'
 print(json.dumps(r))
except Exception:
 print(json.dumps(dict(e,phase='uncertain',step='unverified',verified=False)))
PROXMIE_STATUS
''';
  }

  static const _runner = r'''
umask 077
write_state() {
  P_PHASE="$1" P_STEP="$2" P_VERIFIED="${3:-false}" P_FAILURE="${4:-0}" python3 - <<'PROXMIE_STATE'
import json, os
d={'id':os.environ['P_RUN'],'settings':os.environ['P_SETTINGS'],'code':os.environ['P_CODE'],
   'vmid':int(os.environ['P_VMID']),'phase':os.environ['P_PHASE'],'step':os.environ['P_STEP'],
   'verified':os.environ['P_VERIFIED']=='true','failureCode':int(os.environ['P_FAILURE'])}
p=os.environ['P_DIR']+'/state.json'
with open(p+'.new','w') as f:
 json.dump(d,f);f.flush();os.fsync(f.fileno())
os.chmod(p+'.new',0o600)
os.replace(p+'.new',p)
fd=os.open(os.environ['P_DIR'],os.O_DIRECTORY);os.fsync(fd);os.close(fd)
PROXMIE_STATE
}
P_STEP=preparing
trap 'write_state failed "$P_STEP" false "$?" || true' ERR
trap 'write_state failed interrupted || true; exit 1' TERM INT
exec 9>/var/lib/proxmie-installs/creation.lock
flock --nonblock 9
write_state running preparing
# PVE allocates the reviewed ID atomically. There is no alternate-ID fallback.
pvesh get /cluster/nextid --vmid "$P_VMID" >/dev/null
P_STEP=creating
write_state running "$P_STEP"
# Keep the journal private; PVE's guest setup needs its normal file mask.
# An inherited 077 mask can make the guest's files/directories inaccessible to _apt.
(umask 022; pct create "$P_VMID" "$P_TEMPLATE" --hostname "$P_HOSTNAME" --rootfs "$P_ROOTFS" \
  --cores "$P_CORES" --memory "$P_MEMORY" --swap 0 --net0 "$P_NET" \
  --unprivileged 1 --onboot 0 --start 0 --description "$P_MARKER")
owns_guest() {
  python3 - <<'PROXMIE_OWNERSHIP'
import json,os,subprocess
c=json.loads(subprocess.check_output(['pvesh','get','/nodes/'+os.environ['P_NODE']+'/lxc/'+os.environ['P_VMID']+'/config','--output-format','json']))
marker=os.environ['P_MARKER']
# PVE canonicalizes a stored description with one trailing newline.
assert c['description'] in (marker,marker+'\n') and c['unprivileged']==1 and c['onboot']==0
PROXMIE_OWNERSHIP
}
owns_guest
P_STEP=starting
write_state running "$P_STEP"
(umask 022; pct start "$P_VMID")
P_STEP=installing
write_state running "$P_STEP"
owns_guest
# Debian first boot can retain a DHCPv6 attempt after PVE writes manual IPv6.
# End only that pending client on the reviewed eth0; leave IPv4 DHCP intact.
ensure_manual_ipv6() {
(umask 022; python3 - <<'PROXMIE_MANUAL_IPV6'
import os,re,subprocess,time
vmid=os.environ['P_VMID']
def guest(args,check=True):
 return subprocess.run(['pct','exec',vmid,'--']+args,capture_output=True,text=True,timeout=10,check=check)
try:
 config=guest(['ifquery','eth0']).stdout
 assert re.search(r'^iface\s+eth0\s+inet6\s+manual\s*$',config,re.M)
 ready=False
 for _ in range(30):
  clients=guest(['ps','-C','dhclient','-o','pid=,args='],False)
  assert clients.returncode in (0,1)
  rows=clients.stdout.splitlines();assert len(rows)<=8
  pending=False
  for row in rows:
   parts=row.split();assert len(parts)>=2 and parts[0].isdigit() and int(parts[0])>1
   args=parts[1:]
   if os.path.basename(args[0])=='dhclient' and '-6' in args and args[-1]=='eth0':
    pending=True;guest(['kill','-TERM',parts[0]])
  state=guest(['systemctl','show','networking.service','--property=ActiveState','--value']).stdout.strip()
  # The service can spawn DHCPv6 after pct start and the first empty ps read.
  # Require completed first-boot networking plus a subsequent no-client read.
  if state=='active' and not pending:ready=True;break
  assert state in ('active','activating','inactive')
  time.sleep(1)
 assert ready

except Exception:
 raise SystemExit(12)
PROXMIE_MANUAL_IPV6
)
}
ensure_manual_ipv6
printf '%s' "$P_INSTALLER" | base64 --decode | (umask 022; pct exec "$P_VMID" -- bash -se)
P_STEP=verifying
write_state running "$P_STEP"
owns_guest
# The guest installer verifies exact binary version, active service, and HTTP.
P_STEP=stopping
write_state running "$P_STEP"
ensure_manual_ipv6
(umask 022; pct shutdown "$P_VMID" --timeout 60)
test "$(pct status "$P_VMID")" = 'status: stopped'
owns_guest
write_state complete complete true
trap - ERR TERM INT
''';

  static const _adguard = r'''
mkdir -p /opt
tar -xzf /tmp/proxmie-application -C /opt
rm /tmp/proxmie-application
test -x /opt/AdGuardHome/AdGuardHome
P_GUEST_STAGE=18
/opt/AdGuardHome/AdGuardHome --version | grep -F 'v0.107.79' >/dev/null
cat > /etc/systemd/system/AdGuardHome.service <<'PROXMIE_SERVICE'
[Unit]
Description=AdGuard Home
After=network-online.target
Wants=network-online.target
[Service]
ExecStart=/opt/AdGuardHome/AdGuardHome -s run
WorkingDirectory=/opt/AdGuardHome
Restart=on-failure
[Install]
WantedBy=multi-user.target
PROXMIE_SERVICE
P_GUEST_STAGE=19
systemctl daemon-reload
systemctl enable --now AdGuardHome
P_GUEST_STAGE=20
for n in $(seq 1 30); do
  if systemctl is-active --quiet AdGuardHome && curl --fail --silent --max-time 3 http://127.0.0.1:3000/ >/dev/null; then exit 0; fi
  sleep 1
done
exit "$P_GUEST_STAGE"
''';
  static const _ntfy = r'''
mv /tmp/proxmie-application /tmp/proxmie-application.deb
apt-get install -y -qq -o Acquire::ForceIPv4=true /tmp/proxmie-application.deb
rm /tmp/proxmie-application.deb
P_GUEST_STAGE=18
ntfy --version | grep -F '2.29.0' >/dev/null
P_GUEST_STAGE=19
systemctl enable --now ntfy
P_GUEST_STAGE=20
for n in $(seq 1 30); do
  if systemctl is-active --quiet ntfy && curl --fail --silent --max-time 3 http://127.0.0.1/v1/health | grep -F '"healthy":true' >/dev/null; then exit 0; fi
  sleep 1
done
exit "$P_GUEST_STAGE"
''';
}
