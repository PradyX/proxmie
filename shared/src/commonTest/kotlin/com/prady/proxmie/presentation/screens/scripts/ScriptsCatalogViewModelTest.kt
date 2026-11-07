package com.prady.proxmie.presentation.screens.scripts

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.scripts.CatalogPage
import com.prady.proxmie.data.scripts.CatalogPageSource
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.data.scripts.ScriptFavoritesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class CatalogPreferences(initial: String? = null) : PreferenceStore {
    val values = mutableMapOf<String, String>()
    var failWrites = false
    var corruptReadBack = false

    init {
        if (initial != null) values[ScriptFavoritesStore.Key] = initial
    }

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        if (failWrites) throw IllegalStateException("write failed")
        values[key] = if (corruptReadBack) "$value " else value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private fun catalogPage(): String {
    val initData = """
        {
          "categories":[{"id":"tools","name":"Tools","sort_order":1}],
          "scripts":[
            {"id":"s1","slug":"adguard","name":"AdGuard","description":"DNS","categories":["tools"]},
            {"id":"s2","slug":"nginx","name":"Nginx","description":"Web","categories":["tools"]}
          ]
        }
    """.trimIndent()
    val literal = JsonPrimitive("""{"initData":$initData}""").toString()
    return "<html><script>self.__next_f.push([1,$literal])</script></html>"
}

private fun repository() = CommunityScriptsRepository(
    CatalogPageSource { CatalogPage(catalogPage()) },
)

@OptIn(ExperimentalCoroutinesApi::class)
class ScriptsCatalogViewModelTest {

    @Test
    fun loadsFavoritesAndFiltersTheCatalog() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CatalogPreferences("""{"schemaVersion":1,"values":["adguard"]}""")
            val viewModel = ScriptsCatalogViewModel(repository(), ScriptFavoritesStore(prefs))
            advanceUntilIdle()

            assertTrue(viewModel.state.value.favoritesReady)
            assertEquals(setOf("adguard"), viewModel.state.value.favorites)
            assertEquals(2, viewModel.state.value.visible.size)

            viewModel.setFavoritesOnly(true)
            assertEquals(listOf("adguard"), viewModel.state.value.visible.map { it.slug })

            viewModel.setQuery("nginx")
            assertTrue(viewModel.state.value.visible.isEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun togglingPersistsSortedAndPublishesOnlyAfterTheSave() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CatalogPreferences("""{"schemaVersion":1,"values":["adguard"]}""")
            val viewModel = ScriptsCatalogViewModel(repository(), ScriptFavoritesStore(prefs))
            advanceUntilIdle()

            viewModel.toggleFavorite("nginx")
            assertTrue(viewModel.state.value.favoritesSaving)
            assertEquals(setOf("adguard"), viewModel.state.value.favorites)
            advanceUntilIdle()

            assertEquals(setOf("adguard", "nginx"), viewModel.state.value.favorites)
            assertEquals(
                """{"schemaVersion":1,"values":["adguard","nginx"]}""",
                prefs.values.getValue(ScriptFavoritesStore.Key),
            )
            assertNull(viewModel.state.value.favoritesError)

            viewModel.toggleFavorite("adguard")
            advanceUntilIdle()
            assertEquals(setOf("nginx"), viewModel.state.value.favorites)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aFailedSaveKeepsThePreviousFavoriteAndReportsIt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CatalogPreferences("""{"schemaVersion":1,"values":["adguard"]}""")
                .apply { failWrites = true }
            val viewModel = ScriptsCatalogViewModel(repository(), ScriptFavoritesStore(prefs))
            advanceUntilIdle()

            viewModel.toggleFavorite("nginx")
            advanceUntilIdle()

            assertEquals(setOf("adguard"), viewModel.state.value.favorites)
            assertEquals("The favorite could not be saved. Try again.", viewModel.state.value.favoritesError)
            assertTrue(!viewModel.state.value.favoritesSaving)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun anUnreadableRecordIsPreservedAndDisablesWrites() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val raw = """{"schemaVersion":2,"values":["adguard"]}"""
            val prefs = CatalogPreferences(raw)
            val viewModel = ScriptsCatalogViewModel(repository(), ScriptFavoritesStore(prefs))
            advanceUntilIdle()

            assertTrue(viewModel.state.value.favoritesReady)
            assertTrue(viewModel.state.value.favorites.isEmpty())
            assertEquals(
                "Saved script favorites could not be read. They were preserved.",
                viewModel.state.value.favoritesError,
            )
            viewModel.toggleFavorite("nginx")
            advanceUntilIdle()
            assertEquals(raw, prefs.values.getValue(ScriptFavoritesStore.Key))
            assertTrue(viewModel.state.value.favorites.isEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun theTwoHundredFavoriteLimitIsEnforcedBeforeSaving() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val slugs = (0 until ScriptFavoritesStore.MaxSlugs).map { "\"s$it\"" }
            val raw = """{"schemaVersion":1,"values":[${slugs.joinToString(",")}]}"""
            val prefs = CatalogPreferences(raw)
            val viewModel = ScriptsCatalogViewModel(repository(), ScriptFavoritesStore(prefs))
            advanceUntilIdle()

            assertEquals(ScriptFavoritesStore.MaxSlugs, viewModel.state.value.favorites.size)
            viewModel.toggleFavorite("nginx")
            advanceUntilIdle()

            assertEquals(
                "You can save up to ${ScriptFavoritesStore.MaxSlugs} script favorites.",
                viewModel.state.value.favoritesError,
            )
            assertEquals(raw, prefs.values.getValue(ScriptFavoritesStore.Key))
            assertNotNull(viewModel.state.value.catalog)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
