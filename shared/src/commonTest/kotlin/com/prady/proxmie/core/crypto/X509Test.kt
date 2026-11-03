package com.prady.proxmie.core.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun tlv(tag: Int, content: ByteArray): ByteArray {
    val lenBytes = when {
        content.size < 128 -> byteArrayOf(content.size.toByte())
        content.size < 256 -> byteArrayOf(0x81.toByte(), content.size.toByte())
        else -> byteArrayOf(0x82.toByte(), (content.size ushr 8).toByte(), content.size.toByte())
    }
    return byteArrayOf(tag.toByte()) + lenBytes + content
}

private fun seqOf(vararg parts: ByteArray): ByteArray =
    tlv(0x30, parts.reduce { a, b -> a + b })

private fun oid(vararg arcs: Long): ByteArray {
    val body = mutableListOf<Byte>()
    body.add((arcs[0] * 40 + arcs[1]).toByte())
    for (arc in arcs.drop(2)) {
        var v = arc
        val groups = mutableListOf<Byte>()
        groups.add((v and 0x7F).toByte())
        v = v ushr 7
        while (v > 0) {
            groups.add(((v and 0x7F) or 0x80).toByte())
            v = v ushr 7
        }
        body.addAll(groups.reversed())
    }
    return tlv(0x06, body.toByteArray())
}

private fun atv(oidArcs: String, value: String): ByteArray {
    val arcs = oidArcs.split(".").map { it.toLong() }.toLongArray()
    return seqOf(oid(*arcs), tlv(0x0C, value.toByteArray()))
}

private fun name(vararg rdns: ByteArray): ByteArray =
    seqOf(*rdns.map { tlv(0x31, it) }.toTypedArray())

private fun fixtureCert(notBefore: String, beforeTag: Int, notAfter: String, afterTag: Int): ByteArray {
    fun time(tag: Int, text: String) = tlv(tag, text.toByteArray())
    val tbs = seqOf(
        tlv(0xA0, tlv(0x02, byteArrayOf(2))),
        tlv(0x02, byteArrayOf(1)),
        seqOf(oid(1, 2, 840, 113549, 1, 1, 11), tlv(0x05, byteArrayOf())),
        name(atv("2.5.4.3", "test-ca")),
        seqOf(time(beforeTag, notBefore), time(afterTag, notAfter)),
        name(atv("2.5.4.3", "test-subject"), atv("2.5.4.10", "Test Org")),
    )
    return seqOf(
        tbs,
        seqOf(oid(1, 2, 840, 113549, 1, 1, 11), tlv(0x05, byteArrayOf())),
        tlv(0x03, byteArrayOf(0, 1, 2, 3)),
    )
}

class X509Test {
    @Test
    fun parsesNamesAndValidityWindow() {
        val cert = fixtureCert("261003120000Z", 0x17, "271003120000Z", 0x17)
        val parsed = parseDerCertificate(cert)
        assertEquals("CN=test-subject, O=Test Org", parsed.subject)
        assertEquals("CN=test-ca", parsed.issuer)
        assertEquals(Instant.parse("2026-10-03T12:00:00Z").toEpochMilliseconds(), parsed.validFromMillis)
        assertEquals(Instant.parse("2027-10-03T12:00:00Z").toEpochMilliseconds(), parsed.validUntilMillis)
        assertEquals(64, parsed.fingerprintHex.length)
        assertTrue(parsed.fingerprintHex.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun parsesGeneralizedTimeAndLegacyYears() {
        val cert = fixtureCert("500101000000Z", 0x17, "20500101000000Z", 0x18)
        val parsed = parseDerCertificate(cert)
        assertEquals(Instant.parse("1950-01-01T00:00:00Z").toEpochMilliseconds(), parsed.validFromMillis)
        assertEquals(Instant.parse("2050-01-01T00:00:00Z").toEpochMilliseconds(), parsed.validUntilMillis)
    }

    @Test
    fun rejectsTruncatedAndForeignInput() {
        assertFailsWith<IllegalArgumentException> { parseDerCertificate(byteArrayOf(0x30, 0x03, 0x01)) }
        assertFailsWith<IllegalArgumentException> { parseDerCertificate("not-a-cert".toByteArray()) }
    }
}
