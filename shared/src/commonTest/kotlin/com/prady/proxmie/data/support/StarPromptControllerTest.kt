package com.prady.proxmie.data.support

import com.prady.proxmie.data.preferences.PreferenceStore
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StarPromptControllerTest {

    @Test
    fun anUnluckyRollKeepsTheAppQuiet() = runTest {
        val controller = StarPromptController(MemoryPreferences(), chance = 0.0)

        controller.consider()

        assertFalse(controller.prompt.value)
    }

    @Test
    fun oneRollPerLaunchNeverRaisesTheSamePromptTwice() = runTest {
        val random = CountingRandom()
        val controller = StarPromptController(MemoryPreferences(), chance = 1.0, random = random)

        controller.consider()
        controller.consider()

        assertTrue(controller.prompt.value)
        assertEquals(1, random.rolls)
    }

    @Test
    fun aDismissalIsSharedAcrossLaunches() = runTest {
        val store = MemoryPreferences()
        val first = StarPromptController(store, chance = 1.0)
        first.consider()
        assertTrue(first.prompt.value)

        first.dismiss()
        assertFalse(first.prompt.value)
        assertEquals("true", store.read(StarPromptController.AnsweredKey))

        val nextLaunch = StarPromptController(store, chance = 1.0)
        nextLaunch.consider()

        assertFalse(nextLaunch.prompt.value)
    }

    @Test
    fun withoutAStoreThePromptStaysInMemoryOnly() = runTest {
        val random = CountingRandom()
        val controller = StarPromptController(store = null, chance = 1.0, random = random)

        controller.consider()

        assertTrue(controller.prompt.value)
        assertEquals(1, random.rolls)
    }
}

private class CountingRandom : Random() {
    var rolls = 0

    /** A lucky roll: the lowest possible value, always under any chance. */
    override fun nextDouble(): Double {
        rolls++
        return 0.0
    }

    override fun nextBits(bitCount: Int): Int = 0
}

private class MemoryPreferences : PreferenceStore {
    private val values = mutableMapOf<String, String>()

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        values[key] = value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}
