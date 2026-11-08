package com.prady.proxmie.di

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.services.ServiceIconLibrary
import com.prady.proxmie.data.services.ServiceIconSource
import com.prady.proxmie.presentation.screens.scripts.ScriptsViewModel
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull

private class GraphPreferences : PreferenceStore {
    private val values = mutableMapOf<String, String>()

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        values[key] = value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

/**
 * Resolves the parts of the app graph that need no platform context. A binding
 * registered only under its concrete type resolves fine at compile time and
 * only fails when the app starts, so this guards against that class of crash.
 */
class KoinGraphTest {
    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    private fun graph() = startKoin {
        allowOverride(true)
        modules(
            appModules(),
            module { single<PreferenceStore> { GraphPreferences() } },
        )
    }

    @Test
    fun theServiceIconLibraryResolvesFromTheAppGraph() {
        val app = graph()
        assertNotNull(app.koin.get<ServiceIconSource>())
        assertNotNull(app.koin.get<ServiceIconLibrary>())
    }

    @Test
    fun theScriptsViewModelResolvesFromTheAppGraph() {
        val app = graph()
        assertNotNull(app.koin.get<ScriptsViewModel>())
    }
}
