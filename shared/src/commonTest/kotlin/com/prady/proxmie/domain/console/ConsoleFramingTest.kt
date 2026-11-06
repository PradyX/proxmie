package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConsoleFramingTest {

    @Test
    fun anOkFrameIsAcceptedAndItsTrailingOutputKept() {
        val handshake = ConsoleFraming.handshake("OKhello".encodeToByteArray())
        assertTrue(handshake.connected)
        assertEquals("hello", handshake.rest.decodeToString())
    }

    @Test
    fun aBareOkFrameHasNoTrailingOutput() {
        val handshake = ConsoleFraming.handshake("OK".encodeToByteArray())
        assertTrue(handshake.connected)
        assertEquals(0, handshake.rest.size)
    }

    @Test
    fun anythingElseIsNotASession() {
        assertFalse(ConsoleFraming.handshake("NO".encodeToByteArray()).connected)
        assertFalse(ConsoleFraming.handshake("O".encodeToByteArray()).connected)
        assertFalse(ConsoleFraming.handshake(ByteArray(0)).connected)
        assertEquals(0, ConsoleFraming.handshake("NO".encodeToByteArray()).rest.size)
    }

    @Test
    fun inputDeclaresUtf8ByteLengthNotUtf16Length() {
        val frame = ConsoleFraming.input("é")
        // "é" is one UTF-16 unit but two UTF-8 bytes.
        assertEquals("0:2:", frame.copyOfRange(0, 4).decodeToString())
        assertEquals("é", frame.copyOfRange(4, frame.size).decodeToString())
    }

    @Test
    fun inputKeepsControlBytesInsideThePayload() {
        val frame = ConsoleFraming.input("ls\n")
        assertEquals("0:3:", frame.copyOfRange(0, 4).decodeToString())
        assertEquals("ls\n", frame.copyOfRange(4, frame.size).decodeToString())
    }

    @Test
    fun resizeIsFramedAndOutOfRangeSizesAreRefused() {
        assertEquals("1:80:24:", ConsoleFraming.resize(80, 24).decodeToString())
        assertFailsWith<IllegalArgumentException> { ConsoleFraming.resize(0, 24) }
        assertFailsWith<IllegalArgumentException> { ConsoleFraming.resize(80, 1001) }
    }

    @Test
    fun keepAliveIsTheOneByteTwo() {
        assertEquals("2", ConsoleFraming.keepAlive.decodeToString())
        assertEquals(1, ConsoleFraming.keepAlive.size)
    }

    @Test
    fun loginIsTheIdentityAndTicketOnOneLine() {
        assertEquals(
            "root@pam:PVE:root@pam:abc:def\n",
            ConsoleFraming.login("root@pam", "PVE:root@pam:abc:def").decodeToString(),
        )
    }
}
