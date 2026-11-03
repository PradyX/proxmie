package com.prady.proxmie.data.connections

import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

private val fixtureCert = CertificateDetails(
    fingerprint = "a".repeat(64),
    subject = "Synthetic test endpoint",
    issuer = "Synthetic test issuer",
    validFrom = Instant.parse("2020-01-01T00:00:00Z"),
    validUntil = Instant.parse("2100-01-01T00:00:00Z"),
)

private val stubTransport = object : ProxmoxTransport {
    override suspend fun inspect(address: ServerAddress, expectedFingerprint: String?) = fixtureCert
    override suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?> = throw UnsupportedOperationException()
    override suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? = throw UnsupportedOperationException()
    override suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): kotlinx.serialization.json.JsonElement = throw UnsupportedOperationException()
}

private fun fixtureData() = mapOf<String, Any?>(
    "version" to mapOf("version" to "9.1.2", "release" to "9.1", "repoid" to "12345678"),
    "permissions" to mapOf("/" to mapOf("Sys.Audit" to 1), "/vms/100" to mapOf("VM.Audit" to 0)),
)

class ProxmoxClientTest {
    private val client = ProxmoxClient(stubTransport)
    private val address = ServerAddress.parse("https://primary.example:8006")
    private val now = Instant.parse("2026-10-03T12:00:00Z")

    @Test
    fun verificationParsesVersionAndPrivilegeMap() {
        val verification = client.buildVerification(address, fixtureCert, fixtureData(), now)
        assertEquals("9.1.2", verification.version)
        assertEquals("9.1", verification.release)
        assertEquals(2, verification.privilegeCount)
        assertEquals(now, verification.checkedAt)
        assertEquals("https://primary.example:8006", verification.activeUrl)
        assertTrue(verification.certificate === fixtureCert)
    }

    @Test
    fun verificationRejectsMalformedPayloads() {
        val bad = listOf(
            emptyMap<String, Any?>(),
            mapOf("version" to mapOf("version" to "nine", "release" to "9.1")),
            mapOf(
                "version" to mapOf("version" to "9.1.2", "release" to "nine"),
                "permissions" to emptyMap<String, Any?>(),
            ),
            mapOf(
                "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
                "permissions" to mapOf("vms" to mapOf("Sys.Audit" to 1)),
            ),
            mapOf(
                "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
                "permissions" to mapOf("/" to mapOf("Sys.Audit" to 2)),
            ),
            mapOf(
                "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
            ),
        )
        for (payload in bad) {
            val failure = assertFailsWith<ConnectionFailure> {
                client.buildVerification(address, fixtureCert, payload, now)
            }
            assertEquals(ConnectionProblem.response, failure.problem)
        }
    }
}
