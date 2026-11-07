package com.prady.proxmie.data.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.ScriptCategory
import com.prady.proxmie.domain.scripts.ScriptTarget
import com.prady.proxmie.domain.scripts.UpstreamScriptStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/**
 * Reads the public Community Scripts page, 1:1 in approach with Flutter's
 * `CatalogParser`: the page embeds its data as React Flight string literals, so
 * the literals are decoded (never evaluated), joined, and the `initData` object
 * is read out of the result.
 *
 * The same schema is used for the saved copy. A corrupt or newer record throws
 * [changed]; the store keeps the raw value and the owner refuses writes.
 */
object CommunityScriptsParser {
    const val MaxBytes = 3 * 1024 * 1024
    const val MaxEntries = 2500
    const val SourceUrl = "https://community-scripts.org/categories?category=host-management"
    const val Uncategorized = "proxmie-uncategorized"

    private const val FLIGHT_PREFIX = "self.__next_f.push([1,"
    private const val FLIGHT_SUFFIX = "])"
    private val INIT_DATA = Regex("""\"initData\"\s*:\s*\{""")
    private val SLUG = Regex("^[a-z0-9][a-z0-9_-]{0,99}$")
    private val ID = Regex("^[a-zA-Z0-9_-]{1,100}$")
    private val SOURCE = Regex(
        "^https://raw\\.githubusercontent\\.com/community-scripts/" +
            "(ProxmoxVE|DevScripts|Incus)/(main|[a-f0-9]{40})/" +
            "(ct|vm|install|tools(?:/[a-z]+)?|misc|turnkey)/" +
            "[a-zA-Z0-9_.-]+\\.sh$",
    )
    private val ICON = Regex(
        "^https://cdn\\.jsdelivr\\.net/gh/selfhst/icons" +
            "(?:@(?:main|[a-f0-9]{40}))?/(?:webp|png)/" +
            "[a-zA-Z0-9_.-]+\\.(?:webp|png)$",
    )
    private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
    private val BIDI = Regex("[\\u202a-\\u202e\\u2066-\\u2069]")
    private val SCRIPT_STYLE = Regex("(?is)<(script|style)\\b[^>]*>[\\s\\S]*?</\\1>")
    private val TAGS = Regex("<[^>]*>")
    private val WHITESPACE = Regex("\\s+")

    /** The exact slug shape the catalog accepts, shared with favorites storage. */
    fun validSlug(slug: String): Boolean = SLUG.matches(slug)

    val changed = ConnectionFailure(
        ConnectionProblem.response,
        "The upstream catalog format changed or was incomplete. Your last usable catalog was kept.",
    )

    fun parse(
        page: String,
        fetchedAt: Instant,
        etag: String? = null,
        lastModified: String? = null,
    ): CommunityScriptCatalog {
        if (page.encodeToByteArray().size > MaxBytes) throw changed
        val data = initData(page)
        return readCatalog(
            data = data,
            fetchedAt = fetchedAt,
            cache = false,
            etag = safeValidator(etag),
            lastModified = safeValidator(lastModified),
        )
    }

    /** Parses the exact `ScriptCatalog.toJson()` document Flutter writes. */
    fun parseCache(raw: String): CommunityScriptCatalog {
        if (raw.encodeToByteArray().size > MaxBytes) throw changed
        val root = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            throw changed
        }
        val version = (root["schemaVersion"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.intOrNull
            ?: throw changed
        if (version != 1) throw changed
        if (root.text("source") != SourceUrl) throw changed
        val fetchedAt = parseInstant(root.text("fetchedAt")) ?: throw changed
        return readCatalog(
            data = root,
            fetchedAt = fetchedAt,
            cache = true,
            etag = safeValidator(root.text("etag")),
            lastModified = safeValidator(root.text("lastModified")),
        )
    }

    /** The reference's cache document, including its field names and nulls. */
    fun encodeCache(catalog: CommunityScriptCatalog): String {
        val document = buildJsonObject {
            put("schemaVersion", 1)
            put("source", SourceUrl)
            put("fetchedAt", catalog.fetchedAt.toString())
            putTextOrNull("etag", catalog.etag)
            putTextOrNull("lastModified", catalog.lastModified)
            put(
                "categories",
                buildJsonArray {
                    catalog.categories.forEach { category ->
                        add(
                            buildJsonObject {
                                put("id", category.id)
                                put("name", category.name)
                                put("sort_order", category.order)
                            },
                        )
                    }
                },
            )
            put(
                "scripts",
                buildJsonArray {
                    catalog.scripts.forEach { script ->
                        add(
                            buildJsonObject {
                                put("id", script.id)
                                put("slug", script.slug)
                                put("name", script.name)
                                put("description", script.description)
                                put("target", script.target.name)
                                put("status", script.status.name)
                                put("categories", buildJsonArray {
                                    script.categories.forEach { add(it) }
                                })
                                put("platforms", buildJsonArray {
                                    script.platforms.forEach { add(it) }
                                })
                                put("execute_in", buildJsonArray {
                                    script.executesOn.forEach { add(it) }
                                })
                                put("architectures", buildJsonArray {
                                    script.architectures.forEach { add(it) }
                                })
                                putTextOrNull("source", script.sourceUrl)
                                putTextOrNull("icon", script.iconUrl)
                                putTextOrNull("updated", script.updated?.toString())
                                putBooleanOrNull("privileged", script.privileged)
                                putBooleanOrNull("updateable", script.updateable)
                                if (script.preferDebian) put("preferDebian", true)
                            },
                        )
                    }
                },
            )
        }
        val raw = document.toString()
        if (raw.encodeToByteArray().size > MaxBytes) throw changed
        return raw
    }

    private fun readCatalog(
        data: JsonObject,
        fetchedAt: Instant,
        cache: Boolean,
        etag: String?,
        lastModified: String?,
    ): CommunityScriptCatalog {
        val rawCategories = data["categories"] as? JsonArray ?: throw changed
        val rawScripts = data["scripts"] as? JsonArray ?: throw changed
        if (rawCategories.isEmpty() || rawCategories.size > 100) throw changed
        if (rawScripts.isEmpty() || rawScripts.size > MaxEntries) throw changed

        val categories = linkedMapOf<String, ScriptCategory>()
        for (element in rawCategories) {
            val row = element as? JsonObject ?: throw changed
            val id = row.text("id") ?: throw changed
            val name = row.text("name")?.let { cleanText(it, 200) } ?: throw changed
            if (!ID.matches(id) || name.isEmpty()) throw changed
            categories[id] = ScriptCategory(
                id = id,
                name = name,
                order = row.int("sort_order") ?: 0,
            )
        }

        val ids = mutableSetOf<String>()
        val slugs = mutableSetOf<String>()
        val scripts = ArrayList<CommunityScript>(rawScripts.size)
        for (element in rawScripts) {
            val row = element as? JsonObject ?: throw changed
            val id = row.text("id") ?: throw changed
            val slug = row.text("slug") ?: throw changed
            val name = row.text("name")?.let { cleanText(it, 200) } ?: throw changed
            if (!ID.matches(id) || !SLUG.matches(slug) || name.isEmpty()) throw changed
            if (!ids.add(id) || !slugs.add(slug)) throw changed

            val rawCategoryIds = row["categories"]
            if (rawCategoryIds != null && rawCategoryIds !is JsonArray) throw changed
            var categoryIds = row.stringList("categories")
            if (categoryIds.any { it !in categories }) throw changed
            if (categoryIds.isEmpty()) {
                if (Uncategorized !in categories) {
                    categories[Uncategorized] = ScriptCategory(Uncategorized, "Uncategorized", 1000)
                }
                categoryIds = listOf(Uncategorized)
            }

            val target = if (cache) {
                targetName(row.text("target"))
            } else {
                targetFromPage(row)
            }
            val status = if (cache) {
                statusName(row.text("status"))
            } else {
                statusFromPage(row)
            }
            val source = if (cache) {
                sourceUrl(row.text("source"))
            } else {
                sourceUrl(row.text("install_command"))
            }
            val icon = if (cache) {
                iconUrl(row.text("icon"))
            } else {
                iconUrl(row.text("logo"))
            }
            val updated = if (cache) {
                parseInstant(row.text("updated"))
            } else {
                parseInstant(row.text("script_updated"))
            }
            val description = cleanText(row.text("description").orEmpty(), 12000)
            scripts += CommunityScript(
                id = id,
                slug = slug,
                name = name,
                description = description,
                categories = categoryIds,
                sourceUrl = source,
                preferDebian = if (cache) {
                    row["preferDebian"] == JsonPrimitive(true)
                } else {
                    row.text("install_command")
                        ?.trimStart()
                        ?.startsWith("var_os='debian'") == true
                },
                target = target,
                status = status,
                platforms = row.stringList("platforms"),
                executesOn = row.stringList("execute_in"),
                architectures = row.stringList("architectures"),
                iconUrl = icon,
                updated = updated,
                privileged = row.boolean("privileged"),
                updateable = row.boolean("updateable"),
            )
        }

        return CommunityScriptCatalog(
            scripts = scripts.sortedBy { it.name.lowercase() },
            categories = categories.values.sortedWith(
                compareBy({ it.order }, { it.name }),
            ),
            fetchedAt = fetchedAt,
            etag = etag,
            lastModified = lastModified,
        )
    }

    private fun targetFromPage(row: JsonObject): ScriptTarget {
        val expand = row["expand"] as? JsonObject
        val type = expand?.get("type") as? JsonObject
        return when ((type?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content) {
            "lxc" -> ScriptTarget.createLxc
            "vm" -> ScriptTarget.createVm
            "addon" -> ScriptTarget.guestAddon
            "pve" -> ScriptTarget.host
            else -> ScriptTarget.unknown
        }
    }

    private fun statusFromPage(row: JsonObject): UpstreamScriptStatus = when {
        row.boolean("is_deleted") == true -> UpstreamScriptStatus.deleted
        row.boolean("is_disabled") == true -> UpstreamScriptStatus.disabled
        row.boolean("is_dev") == true -> UpstreamScriptStatus.development
        row.boolean("is_deleted") == false &&
            row.boolean("is_disabled") == false &&
            row.boolean("is_dev") == false -> UpstreamScriptStatus.listed
        else -> UpstreamScriptStatus.unknown
    }

    private fun targetName(raw: String?): ScriptTarget =
        ScriptTarget.entries.firstOrNull { it.name == raw } ?: ScriptTarget.unknown

    private fun statusName(raw: String?): UpstreamScriptStatus =
        UpstreamScriptStatus.entries.firstOrNull { it.name == raw } ?: UpstreamScriptStatus.unknown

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
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun JsonObject.stringList(key: String): List<String> {
        val raw = this[key] ?: return emptyList()
        val array = raw as? JsonArray ?: throw changed
        return array.map { element ->
            val value = (element as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNull
                ?: throw changed
            if (!ID.matches(value)) throw changed
            value
        }.take(100).distinct()
    }

    /**
     * Keeps only the raw source URL a script actually runs from, and only over
     * HTTPS on the upstream host. Anything else is dropped, not guessed.
     */
    internal fun sourceUrl(value: String?): String? {
        if (value == null || value.length > 4096) return null
        val urls = Regex("""https://[^\s"']+""").findAll(value)
            .map { match ->
                match.value.trimEnd('.', ',', ')', ';')
            }
            .filter { SOURCE.matches(it) }
            .toSet()
        return urls.singleOrNull()
    }

    internal fun iconUrl(raw: String?): String? {
        if (raw == null || raw.length > 512 || CONTROL.containsMatchIn(raw)) return null
        return raw.takeIf { ICON.matches(it) }
    }

    private fun parseInstant(raw: String?): Instant? {
        if (raw.isNullOrEmpty()) return null
        return try {
            Instant.parse(raw)
        } catch (_: Exception) {
            null
        }
    }

    internal fun safeValidator(raw: String?): String? =
        raw?.takeIf {
            it.isNotEmpty() &&
                it.length <= 512 &&
                !CONTROL.containsMatchIn(it)
        }

    /**
     * Flutter's `_text`: strips HTML, decodes the small entity set it supports,
     * removes control/bidi characters, compresses whitespace and truncates with
     * an ellipsis. It never evaluates page markup.
     */
    private fun cleanText(raw: String, limit: Int): String {
        var value = raw
            .replace(SCRIPT_STYLE, "")
            .replace(TAGS, " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(CONTROL, " ")
            .replace(BIDI, " ")
            .replace(WHITESPACE, " ")
            .trim()
        if (value.length > limit) value = value.take(limit) + "…"
        return value
    }

    private fun JsonObjectBuilder.putTextOrNull(key: String, value: String?) {
        put(key, value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun JsonObjectBuilder.putBooleanOrNull(key: String, value: Boolean?) {
        put(key, value?.let(::JsonPrimitive) ?: JsonNull)
    }
}
