package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/** spiceproxy's fixed port on a Proxmox node. */
const val SPICE_PROXY_PORT = 3128

/** The longest CONNECT head accepted before the answer counts as malformed. */
const val SPICE_CONNECT_HEAD_LIMIT = 4096

/**
 * A link to one VM's SPICE endpoint that survived the CONNECT tunnel and the
 * certificate check. No SPICE channel is opened yet: phase 3 owns the channel
 * handshake, so this record only says the path works.
 */
data class SpiceLink(
    val proxy: String,
    val endpoint: String,
    val subject: String,
)

/** Opens one link for a ticket; the engine seam keeps tests off the network. */
fun interface SpiceLinker {
    suspend fun establish(ticket: SpiceTicket, proxyHost: String): SpiceLink
}

/**
 * Plain SPICE is refused: Proxmox only offers the TLS port through spiceproxy,
 * and the ticket password is a bearer credential that must not cross a socket
 * without TLS.
 */
internal val spicePlainRefused = ConnectionFailure(
    ConnectionProblem.unsupported,
    "This VM's SPICE endpoint has no TLS port, so Proxmie will not open it. Proxmox " +
        "publishes a TLS port only when the node has SPICE TLS configured.",
)

internal val spiceNoSubject = ConnectionFailure(
    ConnectionProblem.certificateChanged,
    "The server did not name a certificate subject for this SPICE endpoint, so the " +
        "certificate could not be checked. Nothing was connected.",
)

internal val spiceSubjectMismatch = ConnectionFailure(
    ConnectionProblem.certificateChanged,
    "The SPICE endpoint presented a certificate that does not match the subject the server " +
        "named. The link was closed before anything else was sent.",
)

internal val spiceTicketExpired = ConnectionFailure(
    ConnectionProblem.response,
    "The SPICE ticket expired before the link could be opened. Ask the server for a fresh " +
        "endpoint and try again.",
)

internal val spiceEndpointInvalid = ConnectionFailure(
    ConnectionProblem.address,
    "This SPICE endpoint cannot be dialled safely, so nothing was sent to it.",
)

internal val spiceProxyMalformed = ConnectionFailure(
    ConnectionProblem.response,
    "The node's SPICE proxy answered with something that is not a tunnel response. " +
        "Nothing was sent past it.",
)

internal val spiceProxyInterrupted = ConnectionFailure(
    ConnectionProblem.unreachable,
    "The connection to the node's SPICE proxy was interrupted before the link was verified. " +
        "Nothing was kept from this attempt.",
)

internal val spiceEndpointTimeout = ConnectionFailure(
    ConnectionProblem.unreachable,
    "The server did not answer the SPICE request in time. Try again.",
)

internal val spiceLinkTimeout = ConnectionFailure(
    ConnectionProblem.unreachable,
    "The SPICE link did not open in time. Nothing was kept from this attempt.",
)

internal val spiceConnectionChanged = ConnectionFailure(
    ConnectionProblem.cancelled,
    "The connection changed after this endpoint was read, so it was dropped. " +
        "Check SPICE again.",
)

internal val spiceTlsFailed = ConnectionFailure(
    ConnectionProblem.certificateChanged,
    "The SPICE endpoint's certificate could not be verified, so the link was refused.",
)

internal fun spiceProxyRefused(status: Int) = ConnectionFailure(
    ConnectionProblem.response,
    "The node's SPICE proxy refused the tunnel (HTTP $status).",
)

internal fun spiceUnreachable(proxy: String) = ConnectionFailure(
    ConnectionProblem.unreachable,
    "The node's SPICE proxy could not be reached at $proxy. Check that the node allows " +
        "SPICE from here and try again.",
)

/** What spiceproxy said about one CONNECT. */
sealed interface SpiceConnectAnswer {
    data object Established : SpiceConnectAnswer
    data class Refused(val status: Int) : SpiceConnectAnswer
    data object Malformed : SpiceConnectAnswer
}

/**
 * The one request spiceproxy understands: `CONNECT <host>:<port>` naming the
 * VM's SPICE endpoint. A URL in that position is refused by the proxy, so the
 * authority is built here and anything that is not a plain host is a refusal.
 */
fun spiceConnectRequest(host: String, port: Int): ByteArray? {
    val dial = spiceDialHost(host) ?: return null
    if (port !in 1..65535) return null
    val authority = if (':' in dial) "[$dial]:$port" else "$dial:$port"
    return (
        "CONNECT $authority HTTP/1.1\r\n" +
            "Host: $authority\r\n" +
            "\r\n"
        ).encodeToByteArray()
}

/**
 * A host from the ticket is dialled only as a plain hostname or IP literal.
 * Spaces, slashes and line breaks would change the CONNECT line, so they are a
 * refusal rather than something to escape.
 */
fun spiceDialHost(host: String): String? {
    val trimmed = host.trim()
    if (trimmed.isEmpty() || trimmed.length > 255) return null
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
        val inner = trimmed.substring(1, trimmed.length - 1)
        if (inner.isEmpty() || ':' !in inner || !inner.all(::isHexHostCharacter)) return null
        return inner
    }
    if (':' in trimmed) {
        // Unbracketed, a colon is either an IPv6 literal or `host:port`.
        // Only the literal may be dialled: a port here would move the CONNECT
        // target away from the ticket's own port.
        if (trimmed.count { it == ':' } < 2) return null
        if (!trimmed.all(::isHexHostCharacter)) return null
        return trimmed
    }
    if (!trimmed.all(::isPlainHostCharacter)) return null
    return trimmed
}

private fun isPlainHostCharacter(character: Char): Boolean =
    character in 'a'..'z' ||
        character in 'A'..'Z' ||
        character in '0'..'9' ||
        character == '.' ||
        character == '-'

private fun isHexHostCharacter(character: Char): Boolean =
    character in 'a'..'f' ||
        character in 'A'..'F' ||
        character in '0'..'9' ||
        character == ':' ||
        character == '.'

/**
 * Reads the proxy's head line. Only a 2xx CONNECT is a tunnel; a refusal keeps
 * its status so the screen can name it, and anything else is malformed.
 */
fun parseSpiceConnectAnswer(head: ByteArray): SpiceConnectAnswer {
    if (head.isEmpty() || head.size > SPICE_CONNECT_HEAD_LIMIT) {
        return SpiceConnectAnswer.Malformed
    }
    val text = head.decodeToString()
    if ('\u0000' in text || '\uFFFD' in text) return SpiceConnectAnswer.Malformed
    val line = text.substringBefore("\r\n")
    if (line.length > 512) return SpiceConnectAnswer.Malformed
    val parts = line.split(' ')
    if (parts.size < 2) return SpiceConnectAnswer.Malformed
    if (!Regex("""HTTP/\d(\.\d)?""").matches(parts[0])) return SpiceConnectAnswer.Malformed
    val status = parts[1].toIntOrNull() ?: return SpiceConnectAnswer.Malformed
    if (status !in 100..599) return SpiceConnectAnswer.Malformed
    return if (status in 200..299) {
        SpiceConnectAnswer.Established
    } else {
        SpiceConnectAnswer.Refused(status)
    }
}

/**
 * SPICE's trust anchor is the `host-subject` the server sent: every entry it
 * names must appear in the certificate's subject. Comparison ignores case and
 * surrounding spaces, as X.500 string comparison does, and a leading `*.` in
 * an expected value matches exactly one label (`*.lab` matches `pve.lab`).
 *
 * An empty expectation never matches: a certificate is not accepted merely
 * because the server named nothing.
 */
fun spiceSubjectMatches(expected: String, presented: String): Boolean {
    if (expected.isBlank() || presented.isBlank()) return false
    val expectedEntries = subjectEntries(expected) ?: return false
    val presentedEntries = subjectEntries(presented) ?: return false
    if (expectedEntries.isEmpty() || presentedEntries.isEmpty()) return false
    return expectedEntries.all { (type, value) ->
        presentedEntries.any { (presentedType, presentedValue) ->
            presentedType.equals(type, ignoreCase = true) &&
                spiceValueMatches(value, presentedValue)
        }
    }
}

private fun spiceValueMatches(expected: String, presented: String): Boolean {
    if (!expected.startsWith("*.")) return expected.equals(presented, ignoreCase = true)
    val suffix = expected.substring(1)
    if (presented.length <= suffix.length) return false
    if (!presented.endsWith(suffix, ignoreCase = true)) return false
    val label = presented.substring(0, presented.length - suffix.length)
    return label.isNotEmpty() && '.' !in label
}

/** `CN=pve1, OU=PVE` split into pairs, honouring `\,` escapes; null if malformed. */
private fun subjectEntries(distinguishedName: String): List<Pair<String, String>>? {
    val entries = mutableListOf<Pair<String, String>>()
    val current = StringBuilder()
    var escaped = false
    for (character in distinguishedName) {
        when {
            escaped -> {
                current.append(character)
                escaped = false
            }
            character == '\\' -> escaped = true
            character == ',' || character == ';' -> {
                if (!addEntry(current.toString(), entries)) return null
                current.clear()
            }
            character == '\n' || character == '\r' -> return null
            else -> current.append(character)
        }
    }
    if (escaped) return null
    if (!addEntry(current.toString(), entries)) return null
    return entries
}

private fun addEntry(text: String, entries: MutableList<Pair<String, String>>): Boolean {
    val entry = text.trim()
    if (entry.isEmpty()) return true
    val equals = entry.indexOf('=')
    if (equals <= 0) return false
    val type = entry.substring(0, equals).trim()
    var value = entry.substring(equals + 1).trim()
    if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
        value = value.substring(1, value.length - 1).trim()
    }
    if (type.isEmpty() || !type.all { it.isLetter() || it == '-' || it == ' ' }) return false
    if (value.isEmpty()) return false
    entries += type to value
    return true
}
