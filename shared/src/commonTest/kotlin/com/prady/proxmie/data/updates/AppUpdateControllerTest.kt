package com.prady.proxmie.data.updates

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.updates.AppUpdateCheck
import com.prady.proxmie.domain.updates.AppUpdateGateway
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdateControllerTest {

    @Test
    fun anAvailableReleaseRaisesOnePrompt() = runTest {
        val gateway = FakeUpdateGateway(AppUpdateCheck.Available("Google Play", 151))
        val controller = AppUpdateController(gateway, MemoryPreferences())

        controller.check()

        assertEquals("Google Play", controller.prompt.value?.storeLabel)
        assertEquals(1, gateway.checks)
    }

    @Test
    fun currentSideloadedAndDebugBuildsStaySilent() = runTest {
        listOf(AppUpdateCheck.UpToDate, AppUpdateCheck.Unsupported).forEach { result ->
            val controller = AppUpdateController(FakeUpdateGateway(result), MemoryPreferences())
            controller.check()
            assertNull(controller.prompt.value)
        }
    }

    @Test
    fun aFailingGatewayNeverInterruptsStartup() = runTest {
        val controller = AppUpdateController(ThrowingUpdateGateway(), MemoryPreferences())

        controller.check()

        assertNull(controller.prompt.value)
    }

    @Test
    fun theCheckRunsOncePerLaunch() = runTest {
        val gateway = FakeUpdateGateway(AppUpdateCheck.UpToDate)
        val controller = AppUpdateController(gateway, MemoryPreferences())

        controller.check()
        controller.check()

        assertEquals(1, gateway.checks)
    }

    @Test
    fun aDeclinedReleaseIsNotOfferedAgainButTheNextOneIs() = runTest {
        val store = MemoryPreferences()
        val first = AppUpdateController(
            FakeUpdateGateway(AppUpdateCheck.Available("Google Play", 151)),
            store,
        )
        first.check()
        first.dismiss()
        assertNull(first.prompt.value)
        assertEquals("151", store.read(AppUpdateController.DismissedKey))

        val nextLaunch = AppUpdateController(
            FakeUpdateGateway(AppUpdateCheck.Available("Google Play", 151)),
            store,
        )
        nextLaunch.check()
        assertNull(nextLaunch.prompt.value)

        val laterRelease = AppUpdateController(
            FakeUpdateGateway(AppUpdateCheck.Available("Google Play", 152)),
            store,
        )
        laterRelease.check()
        assertEquals(152, laterRelease.prompt.value?.availableVersionCode)
    }

    @Test
    fun startingTheUpdateClosesThePromptOnlyWhenTheStoreFlowShown() = runTest {
        val gateway = FakeUpdateGateway(AppUpdateCheck.Available("Google Play", 151), starts = false)
        val controller = AppUpdateController(gateway, MemoryPreferences())
        controller.check()

        assertFalse(controller.startUpdate())
        assertEquals(151, controller.prompt.value?.availableVersionCode)

        gateway.starts = true
        assertTrue(controller.startUpdate())
        assertNull(controller.prompt.value)
    }
}

private class FakeUpdateGateway(
    private val result: AppUpdateCheck,
    var starts: Boolean = true,
) : AppUpdateGateway {
    var checks = 0

    override suspend fun check(): AppUpdateCheck {
        checks++
        return result
    }

    override suspend fun startUpdate(update: AppUpdateCheck.Available): Boolean = starts
}

private class ThrowingUpdateGateway : AppUpdateGateway {
    override suspend fun check(): AppUpdateCheck = error("no Play Store")

    override suspend fun startUpdate(update: AppUpdateCheck.Available): Boolean = false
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
