package com.prady.proxmie.presentation.screens.monitoring

import com.prady.proxmie.domain.monitoring.RrdMetric
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RrdLiveReadTest {

    @Test
    fun onlyTheMetricsTheLiveReadCoversTakeItsSample() {
        val live = RrdLiveRead(cpu = 0.12, memory = 0.5)

        assertEquals(0.12, live.fraction(RrdMetric.cpu))
        assertEquals(0.5, live.fraction(RrdMetric.memory))
        assertNull(
            live.fraction(RrdMetric.netIn),
            "the status read has no rate for the network chart",
        )
        assertNull(
            live.fraction(RrdMetric.diskWrite),
            "the status read has no rate for the disk chart",
        )
    }

    @Test
    fun anUnreportedLiveValueLeavesTheChartAlone() {
        assertNull(RrdLiveRead(cpu = null, memory = null).fraction(RrdMetric.cpu))
    }
}
