package com.prady.proxmie.domain.services

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Which artwork file a service link stores. `base` is drawn on the theme's
 * neutral surface; `dark` artwork is for dark surfaces and `light` artwork for
 * light surfaces. The variant is fixed by the artwork, not only the theme.
 */
enum class ServiceIconVariant(val storageName: String) {
    base(""),
    dark("dark"),
    light("light");

    companion object {
        fun fromStorage(value: String?): ServiceIconVariant = when (value) {
            "dark" -> dark
            "light" -> light
            else -> base
        }
    }
}

private val ValidServiceIconSlug = Regex("^[a-z0-9][a-z0-9._-]{0,59}$")

/** A catalog/file slug becomes part of a CDN path, so validate it first. */
fun validServiceIconSlug(value: String?): Boolean =
    value != null && ValidServiceIconSlug.matches(value)

/**
 * One dashboardicons.com entry: its canonical file slug, search aliases, and
 * the optional dark/light files when the project publishes more than one.
 */
data class ServiceIconEntry(
    val slug: String,
    val aliases: List<String> = emptyList(),
    val dark: String? = null,
    val light: String? = null,
) {
    /** A readable picker label derived from the canonical slug. */
    val title: String get() = serviceIconTitle(slug)

    /** The file carrying [variant]; an undeclared variant uses the base file. */
    fun fileSlug(variant: ServiceIconVariant): String = when (variant) {
        ServiceIconVariant.base -> slug
        ServiceIconVariant.dark -> dark ?: slug
        ServiceIconVariant.light -> light ?: slug
    }

    /**
     * Prefer artwork drawn for the surface. If only the opposite variant is
     * published, use it so the artwork always sits on a background it was made
     * for; otherwise use the neutral base file.
     */
    fun preferredVariant(darkSurface: Boolean): ServiceIconVariant {
        if (darkSurface) {
            if (dark != null) return ServiceIconVariant.dark
            if (light != null) return ServiceIconVariant.light
            return ServiceIconVariant.base
        }
        if (light != null) return ServiceIconVariant.light
        if (dark != null) return ServiceIconVariant.dark
        return ServiceIconVariant.base
    }

    companion object {
        /** Rebuilds one catalog entry, dropping values the app cannot fetch. */
        fun fromMap(value: JsonElement?): ServiceIconEntry? {
            val row = value as? JsonObject ?: return null
            val slug = row["s"].stringOrNull()
            if (!validServiceIconSlug(slug)) return null
            val aliases = mutableListOf<String>()
            val rawAliases = row["a"] as? JsonArray
            if (rawAliases != null) {
                for (alias in rawAliases) {
                    if (aliases.size == 3) break
                    val clean = alias.stringOrNull()?.trim() ?: continue
                    if (clean.isEmpty() || clean.length > 40) continue
                    aliases += clean
                }
            }
            val dark = row["d"].stringOrNull()?.takeIf(::validServiceIconSlug)
            val light = row["l"].stringOrNull()?.takeIf(::validServiceIconSlug)
            return ServiceIconEntry(slug!!, aliases, dark, light)
        }
    }
}

/** `home-assistant` → `Home Assistant`; numbers keep their shape. */
fun serviceIconTitle(slug: String): String {
    val words = slug.split('-', '_')
        .filter { it.isNotEmpty() }
        .map { part -> part[0].uppercaseChar() + part.substring(1) }
    return words.joinToString(" ").ifEmpty { slug }
}

/**
 * The bundled catalog. Search runs locally and indexes normalized slugs,
 * titles and aliases once, so a typed service name never leaves the device.
 */
class ServiceIconCatalog private constructor(
    val ref: String,
    val icons: List<ServiceIconEntry>,
) {
    private val bySlug = icons.associateBy { it.slug }
    private val index = icons.map { IndexedIcon(it) }

    operator fun get(slug: String): ServiceIconEntry? = bySlug[slug]

    val length: Int get() = icons.size

    /**
     * Ranked search: exact name 0, whole-field prefix 1, word prefix 2,
     * substring 3. Ties prefer the shorter canonical slug, then alphabetical.
     */
    fun search(query: String, limit: Int = 12): List<ServiceIconEntry> {
        val needle = normalize(query)
        if (needle.isEmpty() || limit <= 0) return emptyList()
        return index.mapNotNull { indexed ->
            val score = score(indexed.fields, needle) ?: return@mapNotNull null
            Scored(score, indexed.icon)
        }.sortedWith(
            compareBy<Scored> { it.score }
                .thenBy { it.icon.slug.length }
                .thenBy { it.icon.slug },
        ).take(limit).map { it.icon }
    }

    /** The icon whose name is exactly what was typed, including aliases. */
    fun exactMatch(query: String): ServiceIconEntry? {
        val needle = normalize(query)
        if (needle.length < 3) return null
        return index.firstOrNull { score(it.fields, needle) == 0 }?.icon
    }

    private data class IndexedIcon(val icon: ServiceIconEntry) {
        val fields: List<String> = buildList {
            add(normalize(icon.slug))
            add(normalize(icon.title))
            icon.aliases.forEach { add(normalize(it)) }
        }
    }

    private data class Scored(val score: Int, val icon: ServiceIconEntry)

    companion object {
        /** Parses schema version 1 or returns null; malformed rows are skipped. */
        fun fromJsonString(raw: String): ServiceIconCatalog? {
            val root = try {
                Json.parseToJsonElement(raw) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return null
            val schema = (root["schemaVersion"] as? JsonPrimitive)
                ?.takeIf { !it.isString }
                ?.intOrNull
            if (schema != 1) return null
            val ref = root["ref"].stringOrNull()
            if (ref == null || !Regex("^[a-f0-9]{40}$").matches(ref)) return null
            val rawIcons = root["icons"] as? JsonArray ?: return null
            val parsed = rawIcons.mapNotNull(ServiceIconEntry::fromMap)
            if (parsed.isEmpty()) return null
            return ServiceIconCatalog(ref = ref, icons = parsed)
        }

        internal fun normalize(value: String): String =
            value.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        private fun score(fields: List<String>, needle: String): Int? {
            var best = 4
            for (field in fields) {
                if (field.isEmpty()) continue
                if (field == needle) return 0
                if (field.startsWith(needle)) {
                    if (best > 1) best = 1
                } else if (needle.length >= 3 &&
                    field.split(' ').any { it.startsWith(needle) }
                ) {
                    if (best > 2) best = 2
                } else if (needle.length >= 3 && field.contains(needle)) {
                    if (best > 3) best = 3
                }
            }
            return best.takeIf { it != 4 }
        }
    }
}

private fun JsonElement?.stringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content
