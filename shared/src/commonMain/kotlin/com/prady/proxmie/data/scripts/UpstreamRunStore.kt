package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.UpstreamResult
import com.prady.proxmie.domain.scripts.UpstreamTmux
import com.prady.proxmie.domain.scripts.newInstallNonce
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Monotonic observations from the original shell; never proof of installation. */
enum class UpstreamRunEvidence { reserved, submissionAttempted, started, exited }

/**
 * One durable installer attempt. The journal stores only submission identity
 * and bounded shell evidence: no ticket, password, command text or transcript.
 */
data class UpstreamRun(
    val id: String,
    val connectionId: String,
    val node: String,
    val slug: String,
    val source: String,
    val fingerprint: String,
    val at: String,
    val reviewed: Boolean = false,
    val evidence: UpstreamRunEvidence = UpstreamRunEvidence.reserved,
    val exitCode: Int? = null,
    val resultVersion: Int = 1,
    val tmuxVersion: Int = 1,
) {
    val sessionName: String?
        get() = if (tmuxVersion == 1) UpstreamTmux.session(id) else null

    val resultDigest: String
        get() = UpstreamResult.digest(
            buildMap {
                put("id", id)
                put("target", "$connectionId:$node:node")
                put("source", source)
                put("fingerprint", fingerprint)
                put("at", at)
                put("version", resultVersion)
                if (tmuxVersion != 0) put("tmuxVersion", tmuxVersion)
            },
        )

    fun json(): JsonObject = buildJsonObject {
        put("id", id)
        put("connectionId", connectionId)
        put("node", node)
        put("slug", slug)
        put("source", source)
        put("fingerprint", fingerprint)
        put("at", at)
        put("reviewed", reviewed)
        put("evidence", evidence.name)
        if (exitCode == null) put("exitCode", JsonNull) else put("exitCode", exitCode)
        put("resultVersion", resultVersion)
        put("tmuxVersion", tmuxVersion)
    }
}

/**
 * Port of Flutter's `UpstreamRunsController` storage. The journal is read and
 * validated before every mutation; corruption preserves the saved bytes and
 * disables new submissions instead of guessing.
 */
class UpstreamRunStore(private val prefs: PreferenceStore) {
    private val mutex = Mutex()

    suspend fun load(): List<UpstreamRun> = mutex.withLock { read() }

    private suspend fun read(): List<UpstreamRun> {
        val raw = prefs.read(Key) ?: return emptyList()
        return decode(raw)
    }

    suspend fun reserve(
        connectionId: String,
        node: String,
        slug: String,
        source: String,
        fingerprint: String,
        at: String,
    ): UpstreamRun = mutex.withLock {
        val records = read().toMutableList()
        if (records.any {
                !it.reviewed && it.connectionId == connectionId && it.node == node
            }
        ) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Review the earlier script attempt on this node before starting another.",
            )
        }
        if (records.size >= Limit) {
            val oldest = records.filter { it.reviewed }.minByOrNull { it.at }
                ?: throw storageFailure
            records.remove(oldest)
        }
        val run = UpstreamRun(
            id = "upstream-${newInstallNonce()}",
            connectionId = connectionId,
            node = node,
            slug = slug,
            source = source,
            fingerprint = fingerprint,
            at = at,
        )
        save(records + run)
        run
    }

    suspend fun observe(
        id: String,
        evidence: UpstreamRunEvidence,
        exitCode: Int? = null,
    ) = mutex.withLock {
        val records = read()
        val current = records.firstOrNull { it.id == id } ?: return@withLock
        if (current.reviewed) return@withLock
        if (evidence == UpstreamRunEvidence.exited) {
            if (exitCode == null || exitCode !in 0..255) throw storageFailure
        } else if (exitCode != null) {
            throw storageFailure
        }
        if (evidence.ordinal <= current.evidence.ordinal) return@withLock
        save(
            records.map { run ->
                if (run.id == id) {
                    run.copy(evidence = evidence, exitCode = exitCode)
                } else {
                    run
                }
            },
        )
    }

    suspend fun acknowledge(id: String) = mutex.withLock {
        val records = read()
        if (records.none { it.id == id }) return@withLock
        save(records.map { if (it.id == id) it.copy(reviewed = true) else it })
    }

    suspend fun forgetConnection(connectionId: String) = mutex.withLock {
        val records = read()
        if (records.none { it.connectionId == connectionId }) return@withLock
        save(records.filterNot { it.connectionId == connectionId })
    }

    private suspend fun save(records: List<UpstreamRun>) {
        val raw = encode(records)
        decode(raw)
        prefs.write(Key, raw)
        if (prefs.read(Key) != raw) throw storageFailure
    }

    companion object {
        const val Key = "proxmie.scripts.upstream-runs.v1"
        const val Limit = 50

        val storageFailure = ConnectionFailure(
            ConnectionProblem.storage,
            "Script attempts could not be verified in secure storage. " +
                "Existing data was preserved.",
        )

        private val ID = Regex("^upstream-[a-f0-9]{32}$")
        private val SLUG = Regex("^[a-z0-9][a-z0-9_-]{0,99}$")
        private val FINGERPRINT = Regex("^[a-f0-9]{64}$")
        private val SOURCE = Regex(
            "^https://raw\\.githubusercontent\\.com/community-scripts/ProxmoxVE/" +
                "[A-Za-z0-9_./-]+$",
        )

        fun encode(records: List<UpstreamRun>): String = buildJsonObject {
            put("schemaVersion", 4)
            put("records", buildJsonArray { records.forEach { add(it.json()) } })
        }.toString()

        /** Accepts schema 1..4; older rows keep unknown evidence as reserved. */
        fun decode(raw: String): List<UpstreamRun> {
            try {
                if (raw.length > 128 * 1024) throw storageFailure
                val root = Json.parseToJsonElement(raw).jsonObject
                val version = (root["schemaVersion"] as? JsonPrimitive)?.intOrNull
                    ?: throw storageFailure
                val rows = root["records"] as? JsonArray ?: throw storageFailure
                if (version !in 1..4 || rows.size > Limit) throw storageFailure
                val records = rows.map { element ->
                    val row = element as? JsonObject ?: throw storageFailure
                    val id = row.string("id") ?: throw storageFailure
                    val slug = row.string("slug") ?: throw storageFailure
                    val source = row.string("source") ?: throw storageFailure
                    val fingerprint = row.string("fingerprint") ?: throw storageFailure
                    val connectionId = row.string("connectionId") ?: throw storageFailure
                    val node = row.string("node") ?: throw storageFailure
                    val at = row.string("at") ?: throw storageFailure
                    val reviewed = (row["reviewed"] as? JsonPrimitive)
                        ?.takeIf { !it.isString }
                        ?.contentOrNull
                        ?.toBooleanStrictOrNull()
                        ?: throw storageFailure
                    if (!ID.matches(id) || !SLUG.matches(slug) || !SOURCE.matches(source) ||
                        !FINGERPRINT.matches(fingerprint) ||
                        connectionId.isBlank() || connectionId.length > 128 ||
                        node.isBlank() || node.length > 64 || at.isBlank() ||
                        at.length > 64
                    ) {
                        throw storageFailure
                    }
                    val evidence = if (version == 1) {
                        UpstreamRunEvidence.reserved
                    } else {
                        UpstreamRunEvidence.entries.firstOrNull {
                            it.name == row.string("evidence")
                        } ?: throw storageFailure
                    }
                    val exit = if (version == 1) null else row["exitCode"]
                    val exitCode = if (exit == null || exit == JsonNull) {
                        null
                    } else {
                        ((exit as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull)
                            ?: throw storageFailure
                    }
                    if ((evidence == UpstreamRunEvidence.exited) != (exitCode != null)) {
                        throw storageFailure
                    }
                    if (evidence == UpstreamRunEvidence.exited &&
                        exitCode !in 0..255
                    ) {
                        throw storageFailure
                    }
                    val resultVersion = if (version < 3) 0 else row.int("resultVersion")
                    val tmuxVersion = if (version < 4) 0 else row.int("tmuxVersion")
                    if (resultVersion !in 0..1 || tmuxVersion !in 0..1 ||
                        (tmuxVersion == 1 && resultVersion != 1)
                    ) {
                        throw storageFailure
                    }
                    UpstreamRun(
                        id = id,
                        connectionId = connectionId,
                        node = node,
                        slug = slug,
                        source = source,
                        fingerprint = fingerprint,
                        at = at,
                        reviewed = reviewed,
                        evidence = evidence,
                        exitCode = exitCode,
                        resultVersion = resultVersion,
                        tmuxVersion = tmuxVersion,
                    )
                }
                if (records.map { it.id }.toSet().size != records.size) throw storageFailure
                return records
            } catch (failure: ConnectionFailure) {
                throw failure
            } catch (_: Throwable) {
                throw storageFailure
            }
        }

        private fun JsonObject.string(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun JsonObject.int(key: String): Int =
            (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                ?: throw storageFailure
    }
}
