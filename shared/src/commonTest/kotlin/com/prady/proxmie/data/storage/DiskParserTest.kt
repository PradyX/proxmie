package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.storage.SmartHealth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DiskParserTest {
    private val parser = DiskParser()

    private fun disk(device: String, extra: Map<String, Any?> = emptyMap()) =
        mapOf<String, Any?>("devpath" to device) + extra

    @Test
    fun theDiskListKeepsOnlyValidUniqueDevicePaths() {
        val disks = parser.disks(
            listOf(
                disk("/dev/sdb", mapOf("model" to "Samsung", "size" to 1_000)),
                disk("/dev/sda", mapOf("size" to 500, "health" to "PASSED")),
                disk("/dev/sda"),
                disk("/dev/not a device"),
                mapOf("model" to "no path"),
                "not a row",
            ),
        )
        assertEquals(listOf("/dev/sda", "/dev/sdb"), disks.map { it.device })
        assertEquals(500L, disks.first().size)
        assertEquals("Samsung", disks.last().model)
    }

    @Test
    fun aNonListDiskAnswerFailsInsteadOfLookingEmpty() {
        assertFailsWith<ConnectionFailure> { parser.disks(mapOf("data" to emptyList<Any>())) }
    }

    @Test
    fun smartMapsTheClosedHealthVocabulary() {
        assertEquals(
            SmartHealth.passed,
            parser.smart(mapOf("health" to "PASSED"), "/dev/sda", kotlin.time.Instant.fromEpochMilliseconds(0)).health,
        )
        assertEquals(
            SmartHealth.failing,
            parser.smart(mapOf("health" to "FAILED"), "/dev/sda", kotlin.time.Instant.fromEpochMilliseconds(0)).health,
        )
        // An unfamiliar word is kept as unknown, never translated into a pass.
        assertEquals(
            SmartHealth.unknown,
            parser.smart(mapOf("health" to "SPUN UP"), "/dev/sda", kotlin.time.Instant.fromEpochMilliseconds(0)).health,
        )
    }

    @Test
    fun smartWithNeitherHealthNorAttributesIsNotAReport() {
        assertFailsWith<ConnectionFailure> {
            parser.smart(emptyMap<String, Any?>(), "/dev/sda", kotlin.time.Instant.fromEpochMilliseconds(0))
        }
    }

    @Test
    fun attributesAreBoundedAndUnreadableValuesStayNull() {
        val report = parser.smart(
            mapOf(
                "health" to "OK",
                "type" to "sat",
                "attributes" to listOf(
                    mapOf("id" to 5, "name" to "Reallocated_Sector_Ct", "value" to "100", "raw" to "0"),
                    mapOf("name" to ""),
                    "not a row",
                ),
            ),
            "/dev/sdb",
            kotlin.time.Instant.fromEpochMilliseconds(0),
        )
        assertEquals(1, report.attributes.size)
        assertEquals(5, report.attributes.single().id)
        assertNull(report.attributes.single().threshold)
        assertEquals("sat", report.type)
    }

    @Test
    fun anInvalidDevicePathIsRejectedBeforeAnyReportIsBuilt() {
        assertFailsWith<ConnectionFailure> {
            parser.smart(mapOf("health" to "PASSED"), "sda", kotlin.time.Instant.fromEpochMilliseconds(0))
        }
    }
}
