package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The CONNECT line and the subject comparison are the two places where a
 * mistake becomes a security problem, so both are pinned here without a socket.
 */
class SpiceLinkProtocolTest {

    @Test
    fun theConnectLineNamesAHostAndPort() {
        val request = spiceConnectRequest("10.0.0.5", 61000)

        assertEquals(
            "CONNECT 10.0.0.5:61000 HTTP/1.0\r\nHost: 10.0.0.5:61000\r\n\r\n",
            request?.decodeToString(),
        )
    }

    @Test
    fun aProxmoxRoutingTokenIsTheConnectAuthority() {
        val token = "pvespiceproxy:668616dd:0:pve-mini::3ff537ec3fe802487ce459062f111422f4b79219"

        assertEquals(
            "CONNECT $token:61001 HTTP/1.0\r\nHost: $token:61001\r\n\r\n",
            spiceConnectRequest(token, 61001)?.decodeToString(),
        )
    }

    @Test
    fun anIpv6TargetIsBracketed() {
        assertEquals(
            "CONNECT [fd00::5]:61000 HTTP/1.0\r\nHost: [fd00::5]:61000\r\n\r\n",
            spiceConnectRequest("fd00::5", 61000)?.decodeToString(),
        )
    }

    @Test
    fun aHostThatWouldChangeTheRequestIsRefused() {
        assertNull(spiceConnectRequest("pve1/../admin", 61000))
        assertNull(spiceConnectRequest("pve1\r\nX-Injected: 1", 61000))
        assertNull(spiceConnectRequest("pve 1", 61000))
        assertNull(spiceConnectRequest("", 61000))
    }

    @Test
    fun aHostThatCarriesItsOwnPortIsRefused() {
        assertNull(spiceConnectRequest("pve1:8006", 61000))
        assertNull(spiceConnectRequest("10.0.0.5:8006", 61000))
        assertNull(spiceDialHost("pve1:8006"))
        assertEquals("fd00::5", spiceDialHost("fd00::5"))
        assertEquals("fd00::5", spiceDialHost("[fd00::5]"))
    }

    @Test
    fun aPortOutsideTheSocketRangeIsRefused() {
        assertNull(spiceConnectRequest("pve1", 0))
        assertNull(spiceConnectRequest("pve1", -1))
        assertNull(spiceConnectRequest("pve1", 65536))
    }

    @Test
    fun onlyA2xxAnswerIsATunnel() {
        assertEquals(
            SpiceConnectAnswer.Established,
            parseSpiceConnectAnswer("HTTP/1.1 200 Connection established\r\n\r\n".encodeToByteArray()),
        )
        assertEquals(
            SpiceConnectAnswer.Refused(403),
            parseSpiceConnectAnswer("HTTP/1.1 403 Forbidden\r\n\r\n".encodeToByteArray()),
        )
    }

    @Test
    fun anythingElseIsMalformed() {
        assertEquals(SpiceConnectAnswer.Malformed, parseSpiceConnectAnswer(ByteArray(0)))
        assertEquals(
            SpiceConnectAnswer.Malformed,
            parseSpiceConnectAnswer("SIP/2.0 200 OK\r\n\r\n".encodeToByteArray()),
        )
        assertEquals(
            SpiceConnectAnswer.Malformed,
            parseSpiceConnectAnswer("HTTP/1.1\r\n\r\n".encodeToByteArray()),
        )
        assertEquals(
            SpiceConnectAnswer.Malformed,
            parseSpiceConnectAnswer("HTTP/1.1 700 Nope\r\n\r\n".encodeToByteArray()),
        )
        assertEquals(
            SpiceConnectAnswer.Malformed,
            parseSpiceConnectAnswer(ByteArray(SPICE_CONNECT_HEAD_LIMIT + 1)),
        )
    }

    @Test
    fun theServerSubjectMustAppearInTheCertificate() {
        assertTrue(spiceSubjectMatches("CN=pve1", "CN=pve1, OU=PVE Cluster Node"))
        assertTrue(spiceSubjectMatches("CN=pve1, OU=PVE", "OU=PVE,CN=pve1"))
        assertTrue(spiceSubjectMatches("cn=pve1", "CN=PVE1"))
        assertFalse(spiceSubjectMatches("CN=pve1", "CN=pve2, OU=PVE"))
        assertFalse(spiceSubjectMatches("CN=pve1, OU=PVE", "CN=pve1, OU=Other"))
    }

    @Test
    fun aWildcardMatchesExactlyOneLabel() {
        assertTrue(spiceSubjectMatches("CN=*.lab", "CN=pve.lab"))
        assertFalse(spiceSubjectMatches("CN=*.lab", "CN=a.pve.lab"))
        assertFalse(spiceSubjectMatches("CN=*.lab", "CN=lab"))
    }

    @Test
    fun nothingMatchesAnEmptyOrMalformedExpectation() {
        assertFalse(spiceSubjectMatches("", "CN=pve1"))
        assertFalse(spiceSubjectMatches("CN=pve1", ""))
        assertFalse(spiceSubjectMatches("nonsense", "CN=pve1"))
        assertFalse(spiceSubjectMatches("CN=pve1", "nonsense"))
    }
}
