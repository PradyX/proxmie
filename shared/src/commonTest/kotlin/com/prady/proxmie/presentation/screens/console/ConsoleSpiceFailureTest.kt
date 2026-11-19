package com.prady.proxmie.presentation.screens.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * HTTP 500 is Proxmox's usual answer for a VM with no SPICE display, but it is
 * not the only one: the copy names the status instead of asserting a cause.
 */
class ConsoleSpiceFailureTest {

    @Test
    fun anHttp500IsReportedAsAStatus() {
        val copy = spiceFailure(
            ConnectionFailure(
                ConnectionProblem.response,
                "synthetic refusal",
                httpStatus = 500,
            ),
        )

        assertTrue(copy.contains("HTTP 500"))
        assertTrue(copy.contains("qxl"))
        assertFalse(copy.contains("has no SPICE display"))
    }

    @Test
    fun anotherStatusIsReportedWithItsNumber() {
        val copy = spiceFailure(
            ConnectionFailure(ConnectionProblem.response, "synthetic", httpStatus = 403),
        )

        assertTrue(copy.contains("HTTP 403"))
    }

    @Test
    fun aClassifiedFailureKeepsItsOwnWords() {
        val copy = spiceFailure(
            ConnectionFailure(
                ConnectionProblem.certificateChanged,
                "The SPICE endpoint presented a certificate that does not match.",
            ),
        )

        assertEquals(
            "The SPICE endpoint presented a certificate that does not match.",
            copy,
        )
    }

    @Test
    fun anUnclassifiedFailureStillSaysSomethingUseful() {
        assertEquals(
            "The server did not return a SPICE endpoint.",
            spiceFailure(RuntimeException()),
        )
        assertEquals("synthetic detail", spiceFailure(RuntimeException("synthetic detail")))
    }
}
