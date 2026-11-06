package com.prady.proxmie.domain.scripts

import com.prady.proxmie.core.crypto.sha256Hex
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Port of Flutter's `UpstreamResult`: private, bounded command evidence on the
 * execution target. It never stores a transcript, never detaches the installer
 * and never infers application success from shell output.
 */
object UpstreamResult {
    private val ID = Regex("^upstream-[a-f0-9]{32}$")
    private val DIGEST = Regex("^[a-f0-9]{64}$")

    val failure = ConnectionFailure(
        ConnectionProblem.response,
        "The saved command result is unavailable or does not match this attempt. " +
            "Inspect the target; nothing was resent.",
    )

    fun quote(value: String): String = shellQuote(value)

    /** Lowercase hex SHA-256 over the reference's compact JSON identity. */
    fun digest(identity: Map<String, Any?>): String {
        val encoded = JsonObject(
            identity.mapValues { (_, value) ->
                when (value) {
                    null -> JsonNull
                    is Int -> JsonPrimitive(value)
                    is Boolean -> JsonPrimitive(value)
                    else -> JsonPrimitive(value.toString())
                }
            },
        )
        return sha256Hex(encoded.toString().encodeToByteArray())
    }

    fun validate(id: String, digest: String) {
        if (!ID.matches(id) || !DIGEST.matches(digest)) throw failure
    }

    /**
     * The exclusive receipt directory is the no-replay claim. The start receipt
     * must reach disk before any upstream code runs; the EXIT trap records the
     * one status the shell actually observed.
     */
    fun wrap(command: String, id: String, digest: String): String {
        validate(id, digest)
        val writer = """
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
""".trimIndent()
        return "__proxmie_record() { python3 -I -c ${quote(writer)} \"${'$'}1\"; }; " +
            "__proxmie_record start || exit 125; " +
            "trap '__proxmie_rc=${'$'}?; trap - EXIT; __proxmie_record \"${'$'}__proxmie_rc\"' EXIT; " +
            "trap 'exit 129' HUP; trap 'exit 130' INT; trap 'exit 143' TERM; " +
            command
    }

    /** Read-only lookup. It never creates a directory, session or command. */
    fun read(id: String, digest: String, guestId: Int? = null): String {
        validate(id, digest)
        if (guestId != null && (guestId < 100 || guestId > 999999999)) throw failure
        val code = """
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
""".trimIndent()
        val read = "python3 -I -c ${quote(code)}"
        return if (guestId == null) read else "pct exec $guestId -- $read"
    }

    /**
     * Parses one receipt. A started receipt returns null (still running); an
     * exited receipt returns its exact 0..255 status. Anything else is refused.
     */
    fun parse(raw: String, id: String, digest: String): Int? {
        validate(id, digest)
        val row = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (_: Throwable) {
            throw failure
        }
        val phase = (row["phase"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val sameId = (row["id"] as? JsonPrimitive)?.contentOrNull == id
        val sameDigest = (row["digest"] as? JsonPrimitive)?.contentOrNull == digest
        if (!sameId || !sameDigest || phase !in setOf("started", "exited")) throw failure
        val exit = row["exitCode"]
        if (phase == "started") {
            if (exit != null && exit != JsonNull) throw failure
            return null
        }
        val primitive = exit as? JsonPrimitive ?: throw failure
        if (primitive.isString || primitive.booleanOrNull != null) throw failure
        val code = primitive.contentOrNull?.toIntOrNull() ?: throw failure
        if (code !in 0..255) throw failure
        return code
    }
}
