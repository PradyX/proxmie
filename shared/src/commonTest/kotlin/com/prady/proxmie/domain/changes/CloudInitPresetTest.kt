package com.prady.proxmie.domain.changes

import com.prady.proxmie.data.changes.ChangeParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val PRESET = "preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"

private fun encodeBase64(data: ByteArray): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    var i = 0
    while (i < data.size) {
        val b0 = data[i].toInt() and 0xFF
        val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
        val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
        out.append(alphabet[b0 shr 2])
        out.append(alphabet[((b0 and 0x3) shl 4) or (b1 shr 4)])
        out.append(if (i + 1 < data.size) alphabet[((b1 and 0xF) shl 2) or (b2 shr 6)] else '=')
        out.append(if (i + 2 < data.size) alphabet[b2 and 0x3F] else '=')
        i += 3
    }
    return out.toString()
}

/** A syntactically valid public key: the wire blob names its own algorithm. */
private fun publicKey(algo: String = "ssh-ed25519", inner: String = "ssh-ed25519"): String {
    val algoBytes = inner.encodeToByteArray()
    val body = byteArrayOf(
        (algoBytes.size shr 24).toByte(),
        (algoBytes.size shr 16).toByte(),
        (algoBytes.size shr 8).toByte(),
        algoBytes.size.toByte(),
    ) + algoBytes + byteArrayOf(0, 0, 0, 32) + ByteArray(32) { (it + 1).toByte() }
    return "$algo ${encodeBase64(body)} fixture-comment"
}

private fun preset(
    id: String = PRESET,
    connectionId: String = CONNECTION,
    name: String = "Linux DHCP",
    user: String = "operator",
    sshKeys: String = publicKey(),
    ipv4: String = "dhcp",
    gateway: String = "",
    nameserver: String = "",
    searchDomain: String = "",
) = CloudInitPreset(
    id = id, connectionId = connectionId, name = name, user = user, sshKeys = sshKeys,
    ipv4 = ipv4, gateway = gateway, nameserver = nameserver, searchDomain = searchDomain,
)

class CloudInitPresetTest {

    @Test
    fun aMinimalPresetProducesItsExactConfiguration() {
        assertEquals(
            mapOf(
                "ciuser" to "operator",
                "sshkeys" to publicKey(),
                "ipconfig0" to "ip=dhcp",
                "citype" to "nocloud",
            ),
            preset().configuration,
        )
    }

    @Test
    fun aStaticPresetCarriesGatewayDnsAndSearchDomain() {
        val configuration = preset(
            ipv4 = "10.0.0.5/24", gateway = "10.0.0.1",
            nameserver = "1.1.1.1 8.8.8.8", searchDomain = "example.com",
        ).configuration
        assertEquals("ip=10.0.0.5/24,gw=10.0.0.1", configuration["ipconfig0"])
        assertEquals("1.1.1.1 8.8.8.8", configuration["nameserver"])
        assertEquals("example.com", configuration["searchdomain"])
    }

    @Test
    fun idsArePinnedToTheirExactShapes() {
        assertFailsWith<ConnectionFailure> { preset(id = "preset-short").configuration }
        assertFailsWith<ConnectionFailure> {
            preset(connectionId = "conn-1").configuration
        }
    }

    @Test
    fun userAndNameFollowTheSameStrictRulesAsTheServer() {
        assertFailsWith<ConnectionFailure> { preset(user = "Operator").configuration }
        assertFailsWith<ConnectionFailure> { preset(user = "9lives").configuration }
        assertFailsWith<ConnectionFailure> { preset(name = "   ").configuration }
        assertFailsWith<ConnectionFailure> { preset(name = "a".repeat(81)).configuration }
        assertFailsWith<ConnectionFailure> { preset(name = "bad\u0007name").configuration }
    }

    @Test
    fun networkFieldsRejectAnythingThatIsNotAnAddress() {
        assertFailsWith<ConnectionFailure> { preset(ipv4 = "10.0.0.5").configuration }
        assertFailsWith<ConnectionFailure> { preset(ipv4 = "10.0.0.5/33").configuration }
        assertFailsWith<ConnectionFailure> { preset(ipv4 = "10.0.0.256/24").configuration }
        assertFailsWith<ConnectionFailure> { preset(ipv4 = "dhcp", gateway = "10.0.0.1").configuration }
        assertFailsWith<ConnectionFailure> {
            preset(ipv4 = "10.0.0.5/24", gateway = "not-an-address").configuration
        }
        assertFailsWith<ConnectionFailure> { preset(nameserver = "999.1.1.1").configuration }
        assertFailsWith<ConnectionFailure> { preset(searchDomain = "-bad-.example").configuration }
    }

    @Test
    fun privateKeysAndForeignBlobsNeverBecomePresets() {
        val private = "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----"
        assertFailsWith<ConnectionFailure> { preset(sshKeys = private).configuration }
        assertFailsWith<ConnectionFailure> { preset(sshKeys = "ssh-rsa not-base64!!").configuration }
        // The wire blob names ssh-rsa but the line claims ssh-ed25519.
        assertFailsWith<ConnectionFailure> {
            preset(sshKeys = publicKey(algo = "ssh-ed25519", inner = "ssh-rsa")).configuration
        }
        assertFailsWith<ConnectionFailure> { preset(sshKeys = "ssh-unknown AAAAC3BW failed").configuration }
        assertFailsWith<ConnectionFailure> {
            preset(sshKeys = List(17) { publicKey() }.joinToString("\n")).configuration
        }
    }

    @Test
    fun presetsSurviveASaveAndReloadRoundTrip() {
        val original = preset(
            ipv4 = "10.0.0.5/24", gateway = "10.0.0.1",
            nameserver = "1.1.1.1", searchDomain = "example.com",
        )
        assertEquals(original, CloudInitPreset.fromMap(original.toMap()))
    }

    @Test
    fun applyingAPresetFillsOnlyTheKeysTheBodyDoesNotCarry() {
        val merged = ChangeParser.applyPreset(
            mapOf("vmid" to 200, "name" to "tools"),
            preset(),
            CONNECTION,
        )
        assertEquals(200, merged["vmid"])
        assertEquals("operator", merged["ciuser"])
        assertEquals("ip=dhcp", merged["ipconfig0"])
        assertEquals("nocloud", merged["citype"])
    }

    @Test
    fun aPresetNeverCrossesConnectionsOrSilentlyMixesIdentities() {
        assertFailsWith<ConnectionFailure> {
            ChangeParser.applyPreset(mapOf("vmid" to 200), preset(), "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.applyPreset(mapOf("vmid" to 200, "ciuser" to "someone-else"), preset(), CONNECTION)
        }
        // Agreeing on the same value is not a conflict.
        val merged = ChangeParser.applyPreset(
            mapOf("vmid" to 200, "ciuser" to "operator"), preset(), CONNECTION,
        )
        assertEquals("operator", merged["ciuser"])
    }
}
