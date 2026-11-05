package com.prady.proxmie.data.appearance

import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppearanceRepositoryTest {

    @Test
    fun writesAreNormalisedBeforeTheyReachTheTheme() = runTest {
        val repository = AppearanceRepository()
        repository.setAccent(Accent.omarchyGruvbox)
        repository.setMode(ThemeMode.dark)
        repository.setSurface(SurfaceStyle.frosted)
        repository.setContrast(99f)
        repository.setGlassOpacity(-1f)
        repository.setTextScale(3f)
        val state = repository.state.value
        assertEquals(Accent.omarchyGruvbox, state.accent)
        assertEquals(ThemeMode.dark, state.mode)
        assertEquals(SurfaceStyle.frosted, state.surface)
        assertEquals(AppearancePreferences.MaxContrast, state.contrast)
        assertEquals(AppearancePreferences.MinGlassOpacity, state.glassOpacity)
        assertEquals(AppearancePreferences.MaxTextScale, state.textScale)
    }

    @Test
    fun theRecordSurvivesARestart() = runTest {
        val backing = mutableMapOf<String, String>()
        val memory = object : com.prady.proxmie.data.preferences.PreferenceStore {
            override suspend fun read(key: String): String? = backing[key]
            override suspend fun write(key: String, value: String) { backing[key] = value }
            override suspend fun remove(key: String) { backing.remove(key) }
        }
        val first = AppearanceRepository(memory)
        first.setMode(ThemeMode.dark)
        first.setAccent(Accent.omarchyGruvbox)
        first.setHomeStyle(HomeStyle.rack)
        first.setContrast(1.5f)
        first.persist()
        val second = AppearanceRepository(memory)
        second.load()
        assertEquals(ThemeMode.dark, second.state.value.mode)
        assertEquals(Accent.omarchyGruvbox, second.state.value.accent)
        assertEquals(HomeStyle.rack, second.state.value.homeStyle)
        assertEquals(1.5f, second.state.value.contrast)
    }

    @Test
    fun aCorruptRecordFallsBackToTheDefault() = runTest {
        val memory = object : com.prady.proxmie.data.preferences.PreferenceStore {
            override suspend fun read(key: String): String? = "{not json"
            override suspend fun write(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val repository = AppearanceRepository(memory)
        repository.setAccent(Accent.amber)
        repository.load()
        assertEquals(AppearancePreferences.Default, repository.state.value)
    }

    @Test
    fun anUnknownAccentFallsBackToTheBrand() = runTest {
        val memory = object : com.prady.proxmie.data.preferences.PreferenceStore {
            override suspend fun read(key: String): String? =
                "{\"mode\":\"nope\",\"accent\":\"omarchy.gone\",\"surface\":\"solid\"," +
                    "\"contrast\":1.0,\"glassOpacity\":0.78,\"textScale\":1.0}"
            override suspend fun write(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val repository = AppearanceRepository(memory)
        repository.load()
        assertEquals(ThemeMode.system, repository.state.value.mode)
        assertEquals(Accent.proxmie, repository.state.value.accent)
        assertEquals(HomeStyle.bento, repository.state.value.homeStyle)
    }

    @Test
    fun anUnknownHomeStyleFallsBackToBento() = runTest {
        val memory = object : com.prady.proxmie.data.preferences.PreferenceStore {
            override suspend fun read(key: String): String? =
                "{\"mode\":\"system\",\"accent\":\"proxmie\",\"surface\":\"solid\"," +
                    "\"homeStyle\":\"bento-99\",\"contrast\":1.0,\"glassOpacity\":0.78,\"textScale\":1.0}"
            override suspend fun write(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val repository = AppearanceRepository(memory)
        repository.load()
        assertEquals(HomeStyle.bento, repository.state.value.homeStyle)
    }

    @Test
    fun aWholeRecordReplacesTheCurrentOne() = runTest {
        val repository = AppearanceRepository()
        repository.replaceAll(AppearancePreferences(mode = ThemeMode.light, accent = Accent.amber))
        assertEquals(ThemeMode.light, repository.state.value.mode)
        assertEquals(Accent.amber, repository.state.value.accent)
    }
}
