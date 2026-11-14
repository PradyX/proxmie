package com.prady.proxmie.presentation.screens.settings

import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.data.connections.ConnectionRemover
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeRemover(var failure: ConnectionFailure? = null) : ConnectionRemover {
    var calls = 0
    override suspend fun remove(): ConnectionFailure? {
        calls++
        return failure
    }
}

class SettingsViewModelTest {

    @Test
    fun controlsWriteThroughToTheAppearanceRecord() = runTest {
        val viewModel = SettingsViewModel(AppearanceRepository(), FakeRemover())
        viewModel.setMode(ThemeMode.dark)
        viewModel.setAccent(Accent.omarchyTokyoNight)
        viewModel.setSurface(SurfaceStyle.frosted)
        viewModel.setHomeStyle(HomeStyle.bento)
        viewModel.setContrast(1.5f)
        viewModel.setGlassOpacity(0.6f)
        viewModel.setTextScale(2f)
        val state = viewModel.state.value
        assertEquals(ThemeMode.dark, state.mode)
        assertEquals(Accent.omarchyTokyoNight, state.accent)
        assertEquals(SurfaceStyle.frosted, state.surface)
        assertEquals(HomeStyle.bento, state.homeStyle)
        assertEquals(1.5f, state.contrast)
        assertEquals(0.6f, state.glassOpacity)
        assertEquals(2f, state.effectiveTextScale)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun removalPublishesSuccessAndSurfacesFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val remover = FakeRemover()
            val viewModel = SettingsViewModel(AppearanceRepository(), remover)
            viewModel.removeConnection()
            runCurrent()
            assertTrue(viewModel.removal.value.removed)
            assertNull(viewModel.removal.value.error)
            assertEquals(1, remover.calls)
            viewModel.consumeRemovalResult()
            assertTrue(!viewModel.removal.value.removed)

            remover.failure = ConnectionFailure(
                com.prady.proxmie.domain.connections.ConnectionProblem.storage,
                "Synthetic removal failure",
            )
            val failed = SettingsViewModel(AppearanceRepository(), remover)
            failed.removeConnection()
            runCurrent()
            assertEquals("Synthetic removal failure", failed.removal.value.error)
            assertTrue(!failed.removal.value.removed)
            assertEquals(2, remover.calls)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
