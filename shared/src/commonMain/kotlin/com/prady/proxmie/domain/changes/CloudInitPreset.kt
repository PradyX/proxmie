package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.random.Random

/**
 * A reusable cloud-init identity for provisioning, 1:1 with Flutter's
 * `CloudInitPreset`. Only public SSH keys have a representation here —
 * passwords and private keys can never be stored in a preset or appear in a
 * creation receipt.
 *
 * One deliberate divergence: Flutter URL-encodes the keys in [configuration]
 * because its transport posts raw strings. The Ktor transport here sends
 * `FormDataContent`, which encodes values itself, so [configuration] carries
 * the validated raw keys and encoding happens exactly once, at send time.
 */
data class CloudInitPreset(
    val id: String,
    val connectionId: String,
    val name: String,
    val user: String,
    val sshKeys: String,
    val ipv4: String = "dhcp",
    val gateway: String = "",
    val nameserver: String = "",
    val searchDomain: String = "",
) {
    /** The only keys a preset may contribute to a provisioning body. */
    val configuration: Map<String, String> get() {
        validate()
        return buildMap {
            put("ciuser", user)
            put("sshkeys", publicKeys(sshKeys))
            put("ipconfig0", "ip=$ipv4" + if (gateway.isEmpty()) "" else ",gw=$gateway")
            if (nameserver.isNotEmpty()) put("nameserver", nameserver)
            if (searchDomain.isNotEmpty()) put("searchdomain", searchDomain)
            put("citype", "nocloud")
        }
    }

    fun toMap(): Map<String, String> {
        validate()
        return mapOf(
            "id" to id,
            "connectionId" to connectionId,
            "name" to name,
            "user" to user,
            "sshKeys" to publicKeys(sshKeys),
            "ipv4" to ipv4,
            "gateway" to gateway,
            "nameserver" to nameserver,
            "searchDomain" to searchDomain,
        )
    }

    private fun validate() {
        if (!ID.matches(id) || !CONNECTION_ID.matches(connectionId)) throw invalid
        if (!USER.matches(user) ||
            name.trim().isEmpty() || name.length > 80 || CONTROL.containsMatchIn(name)
        ) {
            throw invalid
        }
        if (ipv4 != "dhcp") {
            val pieces = ipv4.split("/")
            val prefix = if (pieces.size == 2) pieces[1].toIntOrNull() else null
            if (prefix == null || prefix < 0 || prefix > 32 || !ipv4Address(pieces[0])) {
                throw invalid
            }
        }
        if ((gateway.isNotEmpty() && (ipv4 == "dhcp" || !ipv4Address(gateway))) ||
            (nameserver.isNotEmpty() && nameserver.split(" ").any { !ipv4Address(it) }) ||
            (searchDomain.isNotEmpty() && !hostname(searchDomain))
        ) {
            throw invalid
        }
        publicKeys(sshKeys)
    }

    companion object {
        val fields = setOf("ciuser", "sshkeys", "ipconfig0", "nameserver", "searchdomain", "citype")

        val invalid = ConnectionFailure(
            ConnectionProblem.response,
            "This cloud-init preset is not valid. Check its user, public keys and network fields.",
        )

        private val ID = Regex("^preset-[a-f0-9]{32}$")
        private val CONNECTION_ID = Regex("^server-[a-f0-9]{32}$")
        private val USER = Regex("^[a-z_][a-z0-9_-]{0,31}$")
        private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
        private val LABEL = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
        private val ALGORITHMS = setOf(
            "ssh-ed25519", "ssh-rsa",
            "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521",
        )

        fun newPresetId(): String = buildString {
            append("preset-")
            repeat(4) { append(Random.nextInt().toUInt().toString(16).padStart(8, '0')) }
        }

        fun fromMap(data: Map<String, String>): CloudInitPreset {
            val preset = CloudInitPreset(
                id = data["id"].orEmpty(),
                connectionId = data["connectionId"].orEmpty(),
                name = data["name"].orEmpty(),
                user = data["user"].orEmpty(),
                sshKeys = data["sshKeys"].orEmpty(),
                ipv4 = data["ipv4"] ?: "dhcp",
                gateway = data["gateway"].orEmpty(),
                nameserver = data["nameserver"].orEmpty(),
                searchDomain = data["searchDomain"].orEmpty(),
            )
            preset.validate()
            return preset
        }

        fun ipv4Address(text: String): Boolean {
            val parts = text.split(".")
            if (parts.size != 4) return false
            return parts.all { part ->
                part.isNotEmpty() && part.length <= 3 &&
                    part.all { it.isDigit() } &&
                    (part == "0" || !part.startsWith("0")) &&
                    part.toInt() <= 255
            }
        }

        /**
         * Validates the cloud-init fields that may be written after a clone.
         * The preset owns the same validation, but a clone body travels through
         * the transport separately and must not be trusted because of its origin.
         */
        fun validateConfiguration(values: Map<String, String>) {
            if (values.keys.any { it !in fields }) throw invalid
            if (!USER.matches(values["ciuser"].orEmpty())) throw invalid
            val ipconfig = values["ipconfig0"] ?: throw invalid
            if (!ipconfig.startsWith("ip=")) throw invalid
            val pieces = ipconfig.removePrefix("ip=").split(",")
            val address = pieces.firstOrNull().orEmpty()
            if (address != "dhcp") {
                val parts = address.split("/")
                val prefix = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size != 2 || prefix == null || prefix !in 0..32 ||
                    !ipv4Address(parts[0])
                ) {
                    throw invalid
                }
            }
            pieces.drop(1).forEach { piece ->
                if (!piece.startsWith("gw=") || !ipv4Address(piece.removePrefix("gw="))) {
                    throw invalid
                }
            }
            if (address == "dhcp" && pieces.size > 1) throw invalid
            values["nameserver"]?.let { names ->
                if (names.isBlank() || names.split(" ").any { !ipv4Address(it) }) throw invalid
            }
            values["searchdomain"]?.let { if (!hostname(it)) throw invalid }
            if (values["citype"] != "nocloud") throw invalid
            publicKeys(values["sshkeys"].orEmpty())
        }

        /** Decodes the URL form Proxmox may return for a cloud-init value. */
        fun decodeComponent(text: String): String {
            if ('%' !in text) return text
            val bytes = mutableListOf<Byte>()
            var index = 0
            while (index < text.length) {
                if (text[index] == '%' && index + 2 < text.length) {
                    val value = text.substring(index + 1, index + 3).toIntOrNull(16)
                    if (value != null) {
                        bytes += value.toByte()
                        index += 3
                        continue
                    }
                }
                bytes += text[index].toString().encodeToByteArray().toList()
                index++
            }
            return bytes.toByteArray().decodeToString()
        }

        fun hostname(text: String): Boolean =
            text.length <= 253 && text.split(".").all { LABEL.matches(it) }

        /**
         * Returns the canonical key text. Every line must name a known
         * algorithm and its base64 body must decode to a wire key that carries
         * the same algorithm — a pasted private key or a mismatched blob is
         * refused rather than stored.
         */
        fun publicKeys(text: String): String {
            if (text.length > 16384 || text.contains("PRIVATE KEY")) throw invalid
            val lines = text.trim().split("\n").map { it.trim() }
            if (lines.isEmpty() || lines.size > 16) throw invalid
            for (line in lines) {
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 2 || parts[0] !in ALGORITHMS || CONTROL.containsMatchIn(line)) {
                    throw invalid
                }
                val data = try {
                    decodeBase64(parts[1])
                } catch (_: IllegalArgumentException) {
                    throw invalid
                }
                if (data.size < 32 || data.size > 8192) throw invalid
                val length = ((data[0].toInt() and 0xFF) shl 24) or
                    ((data[1].toInt() and 0xFF) shl 16) or
                    ((data[2].toInt() and 0xFF) shl 8) or
                    (data[3].toInt() and 0xFF)
                if (length < 1 || length + 4 > data.size ||
                    data.copyOfRange(4, length + 4).decodeToString() != parts[0]
                ) {
                    throw invalid
                }
            }
            return lines.joinToString("\n")
        }

        private val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        private fun decodeBase64(text: String): ByteArray {
            if (text.isEmpty() || text.length % 4 != 0) throw IllegalArgumentException("length")
            var padding = 0
            if (text.endsWith("==")) padding = 2 else if (text.endsWith("=")) padding = 1
            val out = ByteArray(text.length / 4 * 3 - padding)
            var o = 0
            var i = 0
            while (i < text.length) {
                var n = 0
                var valid = 4
                for (k in 0 until 4) {
                    val c = text[i + k]
                    val v = when {
                        c == '=' -> { valid--; 0 }
                        else -> BASE64.indexOf(c).also { if (it < 0) throw IllegalArgumentException("char") }
                    }
                    n = (n shl 6) or v
                }
                out[o++] = (n shr 16).toByte()
                if (valid > 2) out[o++] = (n shr 8).toByte()
                if (valid > 3) out[o++] = n.toByte()
                i += 4
            }
            return out
        }
    }
}
