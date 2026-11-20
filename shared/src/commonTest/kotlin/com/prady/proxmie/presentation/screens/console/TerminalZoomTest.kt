package com.prady.proxmie.presentation.screens.console

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The terminal's pinch is a font scale, and every step is a reflow the guest is
 * told about, so a pinch has to land on the same tenths every time and never
 * leave 0.6×–2.6×.
 */
class TerminalZoomTest {

    @Test
    fun aPinchSnapsToTenths() {
        assertEquals(1.2f, steppedZoom(1.234f), 0.001f)
        assertEquals(1.3f, steppedZoom(1.27f), 0.001f)
        assertEquals(1f, steppedZoom(1f), 0.001f)
        assertEquals(1.8f, steppedZoom(1.77f), 0.001f)
    }

    @Test
    fun theScaleStopsAtBothEnds() {
        assertEquals(0.6f, steppedZoom(0.1f), 0.001f)
        assertEquals(0.6f, steppedZoom(0.649f), 0.001f)
        assertEquals(2.6f, steppedZoom(9f), 0.001f)
        assertEquals(2.6f, steppedZoom(2.649f), 0.001f)
    }
}
