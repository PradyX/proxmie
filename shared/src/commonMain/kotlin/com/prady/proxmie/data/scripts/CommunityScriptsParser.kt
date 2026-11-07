package com.prady.proxmie.data.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.ScriptCategory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Instant

/**
 * Reads the public Community Scripts page, 1:1 in approach with Flutter's
 * `CatalogParser`: the page embeds its data as React Flight string literals, so
 * the literals are decoded (never evaluated), joined, and the `initData` object
 * is read out of the result.
 *
 * Nothing here talks to a user's server, and no credentials are involved.
 */
object CommunityScriptsParser {
    const val MaxBytes = 3 * 1024 * 1024
    const val MaxEntries = 2500

    private const val FLIGHT_PREFIX = "self.__next_f.push([1,"
    private const val FLIGHT_SUFFIX = "])"
    private val INIT_DATA = Regex(""""initData"\s*:\s*\{""")
    private val SLUG = Regex("^[a-z0-9][a-z0-9_-]{0,99}$")
    private val ID = Regex("^[a-zA-Z0-9_-]{1,100}$")

    /** The exact slug shape the catalog accepts, shared with favorites storage. */
    fun validSlug(slug: String): Boolean = SLUG.matches(slug)
    private val CONTROL = Regex("""[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]""")

    val changed = ConnectionFailure(
        ConnectionProblem.response,
        "The upstream catalog format changed or was incomplete. Your last usable catalog was kept.",
    )

    fun parse(page: String, fetchedAt: Instant): CommunityScriptCatalog {
        if (page.length > MaxBytes) throw changed
        val data = initData(page)
        val rawCategories = data["categories"] as? JsonArray ?: throw changed
        val rawScripts = data["scripts"] as? JsonArray ?: throw changed
        if (rawCategories.isEmpty() || rawCategories.size > 100) throw changed
        if (rawScripts.isEmpty() || rawScripts.size > MaxEntries) throw changed

        val categories = rawCategories.map { element ->
            val row = element as? JsonObject ?: throw changed
            val id = row.text("id") ?: throw changed
            val name = row.text("name") ?: throw changed
            if (!ID.matches(id) || name.isEmpty() || name.length > 200) throw changed
            ScriptCategory(id = id, name = name, order = row.int("sort_order") ?: 0)
        }
        val known = categories.map { it.id }.toSet()

        val scripts = rawScripts.map { element ->
            val row = element as? JsonObject ?: throw changed
            val id = row.text("id") ?: throw changed
            val slug = row.text("slug") ?: throw changed
            val name = row.text("name") ?: throw changed
            if (!ID.matches(id) || !SLUG.matches(slug)) throw changed
            if (name.isEmpty() || name.length > 200) throw changed
            val description = row.text("description").orEmpty()
            if (description.length > 4096 || CONTROL.containsMatchIn(description)) throw changed
            val cats = row.stringList("categories")
            if (cats.any { it !in known }) throw changed
            val installCommand = row.text("install_command")
            CommunityScript(
                id = id,
                slug = slug,
                name = name,
                description = description,
                categories = cats,
                sourceUrl = installCommand?.let { sourceUrl(it) },
                preferDebian = installCommand
                    ?.trimStart()
                    ?.startsWith("var_os='debian'") == true,
            )
        }
        val unique = scripts.map { it.slug }
        if (unique.size != unique.toSet().size) throw changed
        return CommunityScriptCatalog(
            scripts = scripts.sortedBy { it.name.lowercase() },
            categories = categories.sortedWith(compareBy({ it.order }, { it.name })),
            fetchedAt = fetchedAt,
        )
    }

    /**
     * Extracts the `initData` object from the page's Flight payload. The brace
     * scan is string-aware so a `}` inside a description cannot end it early.
     *
     * The chunks are read with a linear scan, not a regex: the catalog page is
     * over a megabyte, and a repeated-alternation regex over that input
     * exhausts the JVM/Android regex stack (or returns no chunks at all).
     */
    internal fun initData(page: String): JsonObject {
        val flight = StringBuilder()
        var cursor = 0
        while (cursor < page.length) {
            val marker = page.indexOf(FLIGHT_PREFIX, cursor)
            if (marker < 0) break
            val literalStart = marker + FLIGHT_PREFIX.length
            val literalEnd = stringEnd(page, literalStart)
            if (literalEnd == null || !page.startsWith(FLIGHT_SUFFIX, literalEnd)) {
                cursor = literalStart
                continue
            }
            val literal = try {
                Json.parseToJsonElement(page.substring(literalStart, literalEnd))
            } catch (_: Exception) {
                throw changed
            }
            flight.append(
                (literal as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw changed,
            )
            cursor = literalEnd
        }
        val text = flight.toString()
        if (text.isEmpty()) throw changed
        val marker = INIT_DATA.find(text) ?: throw changed
        val start = marker.range.last
        val end = objectEnd(text, start) ?: throw changed
        val decoded = try {
            Json.parseToJsonElement(text.substring(start, end))
        } catch (_: Exception) {
            throw changed
        }
        return decoded as? JsonObject ?: throw changed
    }

    /** Index just past the quoted string that starts at [start], or null. */
    private fun stringEnd(text: String, start: Int): Int? {
        if (start >= text.length || text[start] != '"') return null
        var escaped = false
        for (index in start + 1 until text.length) {
            val char = text[index]
            if (escaped) {
                escaped = false
                continue
            }
            when (char) {
                '\\' -> escaped = true
                '"' -> return index + 1
            }
        }
        return null
    }

    /** Index just past the object that starts at [start], or null when unbalanced. */
    private fun objectEnd(text: String, start: Int): Int? {
        var depth = 0
        var quoted = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (quoted) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> quoted = false
                }
                continue
            }
            when (char) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index + 1
                }
            }
        }
        return null
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.stringList(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.map { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw changed
        }
    }

    /**
     * Keeps only the raw source URL a script actually runs from, and only over
     * HTTPS on the upstream host. Anything else is dropped, not guessed.
     */
    internal fun sourceUrl(installCommand: String): String? {
        val candidate = Regex("""https://[^\s"']+""").find(installCommand)?.value ?: return null
        val trimmed = candidate.trimEnd('.', ',', ')', ';')
        return trimmed.takeIf {
            it.startsWith("https://raw.githubusercontent.com/community-scripts/ProxmoxVE/")
        }
    }
}
