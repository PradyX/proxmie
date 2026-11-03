package com.prady.proxmie.core.crypto

/**
 * Minimal X.509 leaf parser: walks Certificate -> tbsCertificate and pulls
 * the issuer/subject names plus the validity window. Exists so iOS (where
 * Kotlin/Native cannot reach the certificate-value dictionaries) reads the
 * same fields every other platform gets from its TLS stack.
 */
data class ParsedCertificate(
    val fingerprintHex: String,
    val subject: String,
    val issuer: String,
    val validFromMillis: Long,
    val validUntilMillis: Long,
)

fun parseDerCertificate(der: ByteArray): ParsedCertificate {
    val reader = DerReader(der)
    val tbs = reader.readSequence().readSequence()
    if (tbs.peekTag() == 0xA0) tbs.skipValue() // explicit [0] version
    tbs.skipValue() // serialNumber INTEGER
    tbs.skipValue() // signature AlgorithmIdentifier
    val issuer = tbs.readName()
    val validity = tbs.readSequence()
    val notBefore = validity.readTime()
    val notAfter = validity.readTime()
    val subject = tbs.readName()
    return ParsedCertificate(
        fingerprintHex = sha256Hex(der),
        subject = subject,
        issuer = issuer,
        validFromMillis = notBefore,
        validUntilMillis = notAfter,
    )
}

private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    var y = year
    y -= if (month <= 2) 1 else 0
    val era = if (y >= 0) y / 400 else (y - 399) / 400
    val yoe = y - era * 400
    val mp = (month + 9) % 12
    val doy = (153 * mp + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468L
}

private class DerReader(private val bytes: ByteArray, start: Int = 0, end: Int = bytes.size) {
    var pos: Int = start
        private set
    private val limit: Int = end

    fun peekTag(): Int {
        if (pos >= limit) throw IllegalArgumentException("truncated certificate")
        return bytes[pos].toInt() and 0xFF
    }

    private fun readLength(): Int {
        if (pos >= limit) throw IllegalArgumentException("truncated certificate")
        val first = bytes[pos++].toInt() and 0xFF
        if (first < 128) return first
        val count = first and 0x7F
        if (count == 0 || count > 4 || pos + count > limit) {
            throw IllegalArgumentException("bad certificate length")
        }
        var length = 0
        repeat(count) { length = (length shl 8) or (bytes[pos++].toInt() and 0xFF) }
        if (length < 0 || pos + length > limit) throw IllegalArgumentException("bad certificate length")
        return length
    }

    fun readBytes(tag: Int): ByteArray {
        val actual = peekTag()
        if (actual != tag) throw IllegalArgumentException("expected tag $tag, got $actual")
        pos++
        val length = readLength()
        if (pos + length > limit) throw IllegalArgumentException("truncated certificate")
        val out = bytes.copyOfRange(pos, pos + length)
        pos += length
        return out
    }

    fun readSequence(): DerReader {
        val content = readBytes(0x30)
        return DerReader(content)
    }

    fun skipValue() {
        peekTag()
        pos++
        // NOTE: read on its own line. `pos += readLength()` evaluates the
        // property getter before the call, discarding the callee's advance.
        val length = readLength()
        pos += length
        if (pos > limit) throw IllegalArgumentException("truncated certificate")
    }

    fun readOid(): String {
        val raw = readBytes(0x06)
        if (raw.isEmpty()) throw IllegalArgumentException("empty OID")
        val parts = mutableListOf<Long>()
        val first = raw[0].toInt() and 0xFF
        parts.add((first / 40).toLong())
        parts.add((first % 40).toLong())
        var value = 0L
        for (i in 1 until raw.size) {
            val b = raw[i].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F).toLong()
            if (b and 0x80 == 0) {
                parts.add(value)
                value = 0
            }
        }
        return parts.joinToString(".")
    }

    fun readString(): String {
        val tag = peekTag()
        if (tag and 0x20 != 0) throw IllegalArgumentException("constructed string in name")
        pos++
        val length = readLength()
        val out = bytes.copyOfRange(pos, pos + length)
        pos += length
        return out.decodeToString()
    }

    fun readName(): String {
        val name = readSequence()
        val parts = mutableListOf<String>()
        while (name.pos < name.limit) {
            val set = name.readBytes(0x31)
            val setReader = DerReader(set)
            while (setReader.pos < setReader.limit) {
                val atv = setReader.readSequence()
                val oid = atv.readOid()
                val value = atv.readString()
                val short = when (oid) {
                    "2.5.4.3" -> "CN"
                    "2.5.4.6" -> "C"
                    "2.5.4.7" -> "L"
                    "2.5.4.8" -> "ST"
                    "2.5.4.10" -> "O"
                    "2.5.4.11" -> "OU"
                    "2.5.4.4" -> "SN"
                    "2.5.4.42" -> "GN"
                    "1.2.840.113549.1.9.1" -> "E"
                    else -> oid
                }
                parts.add("$short=$value")
            }
        }
        return parts.joinToString(", ")
    }

    fun readTime(): Long {
        val tag = peekTag()
        if (tag != 0x17 && tag != 0x18) throw IllegalArgumentException("expected time, got $tag")
        pos++
        val length = readLength()
        val text = bytes.copyOfRange(pos, pos + length).decodeToString()
        pos += length
        if (!text.endsWith('Z')) throw IllegalArgumentException("non-UTC time")
        val digits = text.dropLast(1)
        val (year, rest) = if (tag == 0x17) {
            if (digits.length != 12) throw IllegalArgumentException("bad UTCTime")
            val yy = digits.substring(0, 2).toIntOrNull() ?: throw IllegalArgumentException("bad UTCTime")
            (if (yy >= 50) 1900 + yy else 2000 + yy) to digits.substring(2)
        } else {
            if (digits.length != 14) throw IllegalArgumentException("bad GeneralizedTime")
            (digits.substring(0, 4).toIntOrNull() ?: throw IllegalArgumentException("bad GeneralizedTime")) to digits.substring(4)
        }
        if (rest.length != 10) throw IllegalArgumentException("bad time")
        val month = rest.substring(0, 2).toIntOrNull() ?: throw IllegalArgumentException("bad time")
        val day = rest.substring(2, 4).toIntOrNull() ?: throw IllegalArgumentException("bad time")
        val hour = rest.substring(4, 6).toIntOrNull() ?: throw IllegalArgumentException("bad time")
        val minute = rest.substring(6, 8).toIntOrNull() ?: throw IllegalArgumentException("bad time")
        val second = rest.substring(8, 10).toIntOrNull() ?: throw IllegalArgumentException("bad time")
        val days = daysFromCivil(year, month, day)
        return (days * 86400L + hour * 3600L + minute * 60L + second) * 1000L
    }
}
