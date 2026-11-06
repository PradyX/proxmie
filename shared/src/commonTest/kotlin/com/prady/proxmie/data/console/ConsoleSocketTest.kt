package com.prady.proxmie.data.console

import com.prady.proxmie.core.network.TlsCertificateMissing
import com.prady.proxmie.core.network.TlsHandshakeFailure
import com.prady.proxmie.core.network.TlsUnreachable
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ConsoleSocketTest {

    @Test
    fun anUnreachableEndpointIsReportedAsUnreachable() {
        val failure = consoleOpenFailure(TlsUnreachable("synthetic"))
        assertEquals(ConnectionProblem.unreachable, failure.problem)
    }

    @Test
    fun aTlsHandshakeFailureIsACertificateProblem() {
        assertEquals(
            ConnectionProblem.certificateChanged,
            consoleOpenFailure(TlsHandshakeFailure(null)).problem,
        )
        assertEquals(
            ConnectionProblem.certificateChanged,
            consoleOpenFailure(TlsCertificateMissing()).problem,
        )
    }

    @Test
    fun anAlreadyClassifiedSocketFailurePassesThroughUnchanged() {
        val original = ConnectionFailure(
            ConnectionProblem.unsupported,
            "This server did not allow a console for this sign-in.",
        )
        assertSame(original, consoleOpenFailure(ConsoleSocketFailure(original)))
    }

    @Test
    fun anythingElseIsARefusedSessionRatherThanAClaimedSuccess() {
        val failure = consoleOpenFailure(RuntimeException("synthetic"))
        assertEquals(ConnectionProblem.response, failure.problem)
    }
}
