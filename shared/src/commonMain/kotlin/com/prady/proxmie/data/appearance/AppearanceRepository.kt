package com.prady.proxmie.data.appearance

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull

/**
 * Holds the appearance record for this run and persists it across restarts.
 * Every write is normalised first, so the theme can never be handed a record
 * it cannot render; an unreadable stored record falls back to the default
 * rather than crashing the theme. A null store keeps the repository
 * in-memory only (tests and previews).
 */
class AppearanceRepository(
    private val store: PreferenceStore? = null,
    private val json: Json = Json,
    initial: AppearancePreferences = AppearancePreferences.Default,
) {
    private val _state = MutableStateFlow(initial.normalised())
    val state: StateFlow<AppearancePreferences> = _state.asStateFlow()

    fun setMode(mode: ThemeMode) = _state.update { it.copy(mode = mode).normalised() }

    fun setAccent(accent: Accent) = _state.update { it.copy(accent = accent).normalised() }

    fun setSurface(surface: SurfaceStyle) = _state.update { it.copy(surface = surface).normalised() }

    fun setHomeStyle(style: HomeStyle) = _state.update { it.copy(homeStyle = style).normalised() }

    fun setContrast(contrast: Float) = _state.update { it.copy(contrast = contrast).normalised() }

    fun setGlassOpacity(opacity: Float) =
        _state.update { it.copy(glassOpacity = opacity).normalised() }

    fun setTextScale(scale: Float) = _state.update { it.copy(textScale = scale).normalised() }

    fun replaceAll(preferences: AppearancePreferences) {
        _state.value = preferences.normalised()
    }

    /** Reads the last saved record. Unknown fields and accents fall back safely. */
    suspend fun load() {
        val raw = store?.read(Key) ?: return
        _state.value = try {
            val row = json.parseToJsonElement(raw) as? JsonObject
                ?: return
            AppearancePreferences(
                mode = row.string("mode")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                    ?: AppearancePreferences.Default.mode,
                accent = Accent.byStorageId(row.string("accent")),
                surface = row.string("surface")?.let { runCatching { SurfaceStyle.valueOf(it) }.getOrNull() }
                    ?: AppearancePreferences.Default.surface,
                homeStyle = row.string("homeStyle")?.let { name ->
                    HomeStyle.entries.firstOrNull { it.name == name }
                } ?: HomeStyle.bento,
                contrast = row.float("contrast") ?: AppearancePreferences.DefaultContrast,
                glassOpacity = row.float("glassOpacity") ?: AppearancePreferences.DefaultGlassOpacity,
                textScale = row.float("textScale") ?: 1f,
            ).normalised()
        } catch (_: Exception) {
            AppearancePreferences.Default
        }
    }

    /** Writes the current record. A missing store is a no-op. */
    suspend fun persist() {
        val store = store ?: return
        val current = _state.value
        store.write(
            Key,
            JsonObject(
                mapOf(
                    "mode" to JsonPrimitive(current.mode.name),
                    "accent" to JsonPrimitive(current.accent.storageId),
                    "surface" to JsonPrimitive(current.surface.name),
                    "homeStyle" to JsonPrimitive(current.homeStyle.name),
                    "contrast" to JsonPrimitive(current.contrast),
                    "glassOpacity" to JsonPrimitive(current.glassOpacity),
                    "textScale" to JsonPrimitive(current.textScale),
                ),
            ).toString(),
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.float(key: String): Float? =
        (this[key] as? JsonPrimitive)?.floatOrNull

    companion object {
        const val Key = "appearance.v1"
    }
}
