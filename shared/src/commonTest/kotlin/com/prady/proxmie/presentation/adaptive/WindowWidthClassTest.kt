package com.prady.proxmie.presentation.adaptive

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The roadmap's breakpoints: Compact < 600dp, Medium < 840dp, else Expanded. */
class WindowWidthClassTest {

    @Test
    fun breakpointsLandWhereTheRoadmapSays() {
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(320.dp))
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(599.dp))
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(600.dp))
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(839.dp))
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(840.dp))
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(1600.dp))
    }

    @Test
    fun phonesGetABottomBarAndWiderWindowsARail() {
        assertFalse(WindowWidthClass.Compact.usesRail)
        assertTrue(WindowWidthClass.Medium.usesRail)
        assertTrue(WindowWidthClass.Expanded.usesRail)
    }

    @Test
    fun gridCellsNeverShrinkBelowATappableCard() {
        val minimum = 280.dp
        WindowWidthClass.entries.forEach { widthClass ->
            assertTrue(
                widthClass.gridMinCellWidth >= minimum,
                "$widthClass grid cell ${widthClass.gridMinCellWidth} is too narrow",
            )
        }
    }

    @Test
    fun wideWindowsCapTheirContentWidth() {
        assertEquals(640.dp, WindowWidthClass.Medium.contentMaxWidth())
        assertEquals(720.dp, WindowWidthClass.Expanded.contentMaxWidth())
    }
}
