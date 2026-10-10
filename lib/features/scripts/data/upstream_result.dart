import 'dart:convert';

import 'package:crypto/crypto.dart';

import '../../connections/domain/live_connection.dart';

/// Private, bounded command evidence on the execution target. No transcript,
/// detached installer, prompt automation or application-success inference.
abstract final class UpstreamResult {
  static String quote(String value) => "'${value.replaceAll("'", "'\\''")}'";
  static String digest(Map<String, Object?> identity) =>
      sha256.convert(utf8.encode(jsonEncode(identity))).toString();

  static void _validate(String id, String digest) {
    if (!RegExp(r'^upstream-[a-f0-9]{32}$').hasMatch(id) ||
        !RegExp(r'^[a-f0-9]{64}$').hasMatch(digest)) {
      throw const FormatException('Invalid script result identity');
    }
  }

  static String wrap(String command, String id, String digest) {
    _validate(id, digest);
    // The exclusive directory is the no-replay claim. The start receipt must
    // reach disk before downloading or executing any upstream code.
    final writer =
        '''
import os,sys,json,stat
assert os.getuid()==0
b='/var/lib/proxmie-upstream'
os.umask(0o077)
if not os.path.lexists(b):os.mkdir(b,0o700)
s=os.lstat(b);assert stat.S_ISDIR(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o700
p=b+'/$id'
if sys.argv[1]=='start':os.mkdir(p,0o700)
s=os.lstat(p);assert stat.S_ISDIR(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o700
r={'id':'$id','digest':'$digest','phase':'started','exitCode':None}
if sys.argv[1]!='start':
 r['phase']='exited';r['exitCode']=int(sys.argv[1]);assert 0<=r['exitCode']<=255
f=os.open(p+'/next',os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
with os.fdopen(f,'w') as h:json.dump(r,h);h.flush();os.fsync(h.fileno())
os.replace(p+'/next',p+'/result.json')
for d in (p,b,os.path.dirname(b)):
 f=os.open(d,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW);os.fsync(f);os.close(f)
''';
    return '__proxmie_record() { python3 -I -c ${quote(writer)} "\$1"; }; '
        '__proxmie_record start || exit 125; '
        'trap \'__proxmie_rc=\$?; trap - EXIT; __proxmie_record "\$__proxmie_rc"\' EXIT; '
        "trap 'exit 129' HUP; trap 'exit 130' INT; trap 'exit 143' TERM; "
        '$command';
  }

  static String read(String id, String digest, {int? guestId}) {
    _validate(id, digest);
    if (guestId != null && (guestId < 100 || guestId > 999999999)) {
      throw const FormatException();
    }
    final code =
        '''
import os,json,stat
b='/var/lib/proxmie-upstream';p=b+'/$id'
for d in (b,p):
 s=os.lstat(d);assert stat.S_ISDIR(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o700
f=os.open(p+'/result.json',os.O_RDONLY|os.O_NOFOLLOW)
with os.fdopen(f) as h:
 s=os.fstat(h.fileno());assert stat.S_ISREG(s.st_mode) and s.st_uid==0 and stat.S_IMODE(s.st_mode)==0o600 and s.st_size<=1024
 r=json.load(h)
assert r['id']=='$id' and r['digest']=='$digest'
assert r['phase'] in ('started','exited')
v=r['exitCode'];assert (v is None if r['phase']=='started' else type(v)==int and 0<=v<=255)
print(json.dumps(r))
''';
    return '${guestId == null ? '' : 'pct exec $guestId -- '}python3 -I -c ${quote(code)}';
  }

  static int? parse(Object? value, String id, String digest) {
    _validate(id, digest);
    if (value is! Map ||
        value['id'] != id ||
        value['digest'] != digest ||
        !{'started', 'exited'}.contains(value['phase'])) {
      throw NodeResultFailure.failure;
    }
    final code = value['exitCode'];
    if (value['phase'] == 'started'
        ? code != null
        : code is! int || code < 0 || code > 255) {
      throw NodeResultFailure.failure;
    }
    return code as int?;
  }
}

abstract final class NodeResultFailure {
  static const failure = ConnectionFailure(
    ConnectionProblem.response,
    'The saved command result is unavailable or does not match this attempt. Inspect the target; nothing was resent.',
  );
}
