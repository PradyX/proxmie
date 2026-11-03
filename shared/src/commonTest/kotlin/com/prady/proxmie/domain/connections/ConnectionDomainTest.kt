package com.prady.proxmie.domain.connections

import com.prady.proxmie.core.network.decodeComponent
import com.prady.proxmie.core.network.encodeComponent
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.companion.label
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val stamp = Instant.parse("2026-10-03T12:00:00Z")
private const val PIN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

private fun hexSeconds(at: Instant): String = (at.toEpochMilliseconds() / 1000).toString(16)

private fun ticketResponse(
    user: String = "fixture@pve",
    issued: Instant = stamp,
): Map<String, Any?> = mapOf(
    "username" to user,
    "ticket" to "PVE:$user:${hexSeconds(issued)}::c3ludGhldGlj",
    "CSRFPreventionToken" to "12345678:c3ludGhldGlj",
)

private fun challengePayload(
    now: Instant = stamp,
    username: String = "fixture@pve",
    factorsJson: String = """{"totp":true,"recovery":[1,2]}""",
    needTfa: Any? = 1,
): Map<String, Any?> = buildMap {
    if (needTfa != null) put("NeedTFA", needTfa)
    put("username", username)
    put("ticket", "PVE:!tfa!${encodeComponent(factorsJson)}:${hexSeconds(now)}::signature")
}

private fun fixtureConnection() = SavedConnection(
    id = "server-${"a".repeat(32)}",
    name = "Test server",
    primary = ServerAddress.parse("https://primary.example:8006"),
    kind = AddressKind.other,
    tokenId = "fixture@pve!companion",
    primaryFingerprint = PIN,
    localBackup = ServerAddress.parse("https://backup.example:8006"),
    backupFingerprint = PIN,
)

class ConnectionDomainTest {

    @Test
    fun addressHintsFollowTailscaleAndPrivateRanges() {
        for (host in listOf("100.64.0.0", "100.127.255.255")) {
            assertEquals(AddressKind.tailscale, ServerAddress.parse(host).hint, host)
        }
        for (host in listOf("100.63.255.255", "100.128.0.0", "100.200.1.2")) {
            assertEquals(AddressKind.other, ServerAddress.parse(host).hint, host)
        }
        assertEquals(AddressKind.tailscale, ServerAddress.parse("https://PVE.LAB.TS.NET:8006").hint)
        assertEquals(AddressKind.other, ServerAddress.parse("pve.ts.net.evil.example").hint)
        assertEquals(AddressKind.other, ServerAddress.parse("notts.net").hint)
        assertEquals(AddressKind.tailscale, ServerAddress.parse("https://[fd7a:115c:a1e0::7]:8006").hint)
        assertEquals(AddressKind.other, ServerAddress.parse("https://[fd7a:115c:a1e1::7]:8006").hint)
        for (host in listOf("10.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.1.5")) {
            assertEquals(AddressKind.local, ServerAddress.parse(host).hint, host)
        }
        for (host in listOf("172.15.255.255", "172.32.0.0", "pve.local", "pve", "8.8.8.8")) {
            assertEquals(AddressKind.other, ServerAddress.parse(host).hint, host)
        }
        assertEquals("Tailscale", AddressKind.tailscale.label)
        assertEquals("Local network", AddressKind.local.label)
        assertEquals("Other / unsure", AddressKind.other.label)
    }

    @Test
    fun addressNormalizationKeepsSchemeAndPort() {
        assertEquals("https://192.168.1.10:8006", ServerAddress.parse("  192.168.1.10:8006  ").url)
        assertEquals("http://pve.local:8123", ServerAddress.parse("http://pve.local:8123/").url)
        assertEquals("https://pve.local", ServerAddress.parse("pve.local").url)
        assertEquals(
            "https://[fd7a:115c:a1e0::7]:8006",
            ServerAddress.parse("https://[fd7a:115c:a1e0::7]:8006").url,
        )
    }

    @Test
    fun addressRejectsCredentialsPageUrlsAndBadEndpoints() {
        for (input in listOf(
            "",
            "https://",
            "ftp://pve.local",
            "https://root:secret@pve.local",
            "https://pve.local/?token=secret",
            "https://pve.local/#console",
            "https://pve.local/dashboard",
            "999.168.1.1",
            "bad host",
            "https://host:0",
            "https://host:70000",
            "https://host:abc",
            "https://[broken]:8006",
        )) {
            assertFailsWith<IllegalArgumentException>(input) { ServerAddress.parse(input) }
        }
    }

    @Test
    fun passwordCredentialTrimsIdKeepsSecretAndValidates() {
        val password = PasswordCredential(" fixture@pam ", "  synthetic password  ")
        assertEquals("fixture@pam", password.id)
        assertEquals("  synthetic password  ", password.secretForStorage)
        assertEquals("PasswordCredential(redacted)", password.toString())
        for (user in listOf("fixture", "fixture@pve!token", "fixture\r\n@pve")) {
            assertFailsWith<ConnectionFailure>(user) { PasswordCredential(user, "synthetic") }
        }
        assertFailsWith<ConnectionFailure> { PasswordCredential("fixture@pve", "") }
    }

    @Test
    fun ticketHeadersIsolateCookieAndCsrfFromTokenAuth() {
        val session = TicketAuthentication.parse(ticketResponse(), "fixture@pve", stamp)
        val get = session.headersFor("GET")
        assertEquals(setOf("Cookie"), get.keys)
        assertEquals(
            ticketResponse()["ticket"],
            decodeComponent(get.getValue("Cookie").substringAfter("PVEAuthCookie=")),
        )
        assertEquals(
            ticketResponse()["CSRFPreventionToken"],
            session.headersFor("POST")["CSRFPreventionToken"],
        )
        assertTrue(session.headersFor("DELETE").containsKey("CSRFPreventionToken"))
        assertFalse(session.headersFor("POST").containsKey("Authorization"))
        assertEquals("TicketAuthentication(redacted)", session.toString())
        assertEquals(
            setOf("Authorization"),
            ApiToken("fixture@pve!companion", "synthetic-not-a-real-token").headersFor("POST").keys,
        )
        assertTrue(session.usableAt(stamp))
    }

    @Test
    fun malformedMismatchedExpiredAndInjectedTicketsNeverAuthenticate() {
        for (payload in listOf(
            null,
            emptyList<Any?>(),
            emptyMap<String, Any?>(),
            ticketResponse(user = "other@pve"),
            ticketResponse().minus("CSRFPreventionToken"),
            ticketResponse() + mapOf("CSRFPreventionToken" to "12345678:csrf\r\ninjected: header"),
            ticketResponse() + mapOf("ticket" to "${ticketResponse()["ticket"]}\r\ninjected: header"),
            ticketResponse() + mapOf("ticket" to "PVE:other@pve:12345678::signature"),
            ticketResponse(issued = stamp - 2.hours),
            ticketResponse() + mapOf("NeedTFA" to 1),
            ticketResponse() + mapOf("NeedTFA" to true),
            ticketResponse() + mapOf("ticket" to "PVE:!tfa!synthetic-challenge"),
            ticketResponse() + mapOf("ticket" to "PVE:tfa!fixture@pve:12345678::signature"),
            ticketResponse() + mapOf("ticket" to "PVE:u2f!fixture@pve:12345678::signature"),
        )) {
            assertFailsWith<ConnectionFailure> { TicketAuthentication.parse(payload, "fixture@pve", stamp) }
        }
        assertFailsWith<ConnectionFailure> {
            TicketAuthentication.parse(challengePayload(), "fixture@pve", stamp)
        }
    }

    @Test
    fun challengeOffersOnlyAdvertisedFactorsAndRedactsItself() {
        val challenge = SecondFactorChallenge.fromLogin(challengePayload(), "fixture@pve", stamp)!!
        assertContentEquals(listOf(SecondFactor.totp, SecondFactor.recovery), challenge.factors)
        assertEquals("SecondFactorChallenge(redacted)", challenge.toString())
        assertEquals(
            "SecondFactorRequired(redacted)",
            SecondFactorRequired(challenge).toString(),
        )
        assertNull(
            SecondFactorChallenge.fromLogin(mapOf("ticket" to "complete"), "fixture@pve", stamp),
        )
        val hardware = SecondFactorChallenge.fromLogin(
            challengePayload(factorsJson = """{"webauthn":{"publicKey":{}},"recovery":[]}"""),
            "fixture@pve",
            stamp,
        )!!
        assertTrue(hardware.factors.isEmpty())
        assertTrue(hardware.hardwareKeyAvailable)
        val yubico = SecondFactorChallenge.fromLogin(
            challengePayload(factorsJson = """{"yubico":true}"""),
            "fixture@pve",
            stamp,
        )!!
        assertContentEquals(listOf(SecondFactor.yubico), yubico.factors)

        for (payload in listOf(
            challengePayload(username = "other@pve"),
            challengePayload().minus("NeedTFA"),
            challengePayload().let {
                it + mapOf("ticket" to "PVE:!tfa!invalid:12345678::signature")
            },
            challengePayload(factorsJson = """{"totp":"true"}"""),
            challengePayload(factorsJson = """{"recovery":["secret"]}"""),
            challengePayload().let {
                it + mapOf("ticket" to "${challengePayload()["ticket"]}\r\ninjected: header")
            },
            challengePayload(now = stamp - 5.minutes),
        )) {
            assertFailsWith<ConnectionFailure> {
                SecondFactorChallenge.fromLogin(payload, "fixture@pve", stamp)
            }
        }
    }

    @Test
    fun onlyOfferedFactorsSubmitAndCodesNormalize() {
        val challenge = SecondFactorChallenge.fromLogin(challengePayload(), "fixture@pve", stamp)!!
        val totp = challenge.responseForm(SecondFactor.totp, " 123456 ", stamp)
        assertEquals(setOf("username", "tfa-challenge", "password"), totp.keys)
        assertEquals("totp:123456", totp["password"])
        assertEquals(
            "recovery:abcd-1234-abcd-1234",
            challenge.responseForm(SecondFactor.recovery, "ABCD-1234-ABCD-1234", stamp)["password"],
        )
        for ((factor, code) in listOf(
            SecondFactor.totp to "123",
            SecondFactor.recovery to "123456",
            SecondFactor.yubico to "c".repeat(44),
        )) {
            assertFailsWith<ConnectionFailure>("$factor/$code") {
                challenge.responseForm(factor, code, stamp)
            }
        }
        assertFailsWith<ConnectionFailure> {
            challenge.responseForm(SecondFactor.totp, "123456", stamp + 5.minutes)
        }
    }

    @Test
    fun savedConnectionRoundTripsAndValidatesStorage() {
        val saved = fixtureConnection()
        assertEquals(saved, SavedConnection.fromMap(saved.toMap()))
        assertEquals("fixture@pve!companion", saved.credentialId)
        assertTrue(saved.backupVerified)
        assertEquals(saved.primary, saved.profile.primary)
        assertFailsWith<ConnectionFailure> {
            SavedConnection.fromMap(saved.toMap() + mapOf("id" to "bogus"))
        }.also { assertEquals(ConnectionProblem.storage, it.problem) }
    }

    @Test
    fun liveStateLabelsFollowPhaseAndFailure() {
        assertEquals("Disconnected", LiveConnectionState().label)
        assertEquals("Connecting", LiveConnectionState(phase = LivePhase.connecting).label)
        assertEquals("Verify sign-in", LiveConnectionState(phase = LivePhase.secondFactor).label)
        val verification = com.prady.proxmie.domain.connections.ConnectionVerification(
            version = "9.1.2",
            release = "9.1",
            permissions = mapOf("/" to setOf("Sys.Audit")),
            checkedAt = stamp,
            activeUrl = "https://primary.example:8006",
            certificate = com.prady.proxmie.domain.connections.CertificateDetails(
                fingerprint = PIN,
                subject = "Synthetic test endpoint",
                issuer = "Synthetic test issuer",
                validFrom = Instant.parse("2020-01-01T00:00:00Z"),
                validUntil = Instant.parse("2100-01-01T00:00:00Z"),
            ),
        )
        assertEquals(1, verification.privilegeCount)
        assertEquals(
            "Connected",
            LiveConnectionState(phase = LivePhase.connected, verification = verification).label,
        )
        assertEquals(
            "Sign-in needed",
            LiveConnectionState(
                phase = LivePhase.failed,
                failure = ConnectionFailure(ConnectionProblem.authentication, "x"),
            ).label,
        )
        assertEquals(
            "Access limited",
            LiveConnectionState(
                phase = LivePhase.failed,
                failure = ConnectionFailure(ConnectionProblem.permission, "x"),
            ).label,
        )
        for (problem in listOf(ConnectionProblem.certificate, ConnectionProblem.certificateChanged)) {
            assertEquals(
                "Review certificate",
                LiveConnectionState(
                    phase = LivePhase.failed,
                    failure = ConnectionFailure(problem, "x"),
                ).label,
            )
        }
    }
}
