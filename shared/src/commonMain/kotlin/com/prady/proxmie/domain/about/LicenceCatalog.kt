package com.prady.proxmie.domain.about

/** One open-source notice, or the application's own notice. */
data class LicenceEntry(
    val id: String,
    val title: String,
    val terms: String,
    val body: String,
    val source: String? = null,
    val isApplication: Boolean = false,
)

/**
 * The licence browser's content, ordered the way Flutter's LicensePage orders
 * its package list: the application first, then every package name
 * case-insensitively. The bodies are generated from the LICENSES text files.
 */
object LicenceCatalog {
    private val apacheBody: String = """
        The following libraries are used under the Apache License 2.0:
        AndroidX Activity, AndroidX Core, AndroidX DataStore, AndroidX Lifecycle,
        AndroidX Navigation, AndroidX Security Crypto, Coil, Compose Multiplatform,
        Koin, Kotlin, kotlinx.coroutines, kotlinx.serialization, Ktor, OkHttp,
        SQLDelight and the Xerial SQLite JDBC driver.

        The Apache License follows.

    """.trimIndent() + LicenceTexts.apache

    val entries: List<LicenceEntry> = listOf(
        LicenceEntry(
            id = "proxmie",
            title = "Proxmie",
            terms = "GNU General Public License v3.0",
            body = LicenceTexts.proxmie,
            source = "https://www.gnu.org/licenses/gpl-3.0.html",
            isApplication = true,
        ),
        LicenceEntry(
            id = "apache",
            title = "Apache-licensed libraries",
            terms = "Apache License 2.0",
            body = apacheBody,
            source = "https://www.apache.org/licenses/LICENSE-2.0",
        ),
        LicenceEntry(
            id = "ofl-archivo",
            title = "Archivo",
            terms = "SIL Open Font License 1.1",
            body = LicenceTexts.oflArchivo,
            source = "https://github.com/Omnibus-Type/Archivo",
        ),
        LicenceEntry(
            id = "ofl-bricolage",
            title = "Bricolage Grotesque",
            terms = "SIL Open Font License 1.1",
            body = LicenceTexts.oflBricolage,
            source = "https://github.com/ateliertriay/bricolage",
        ),
        LicenceEntry(
            id = "community-scripts",
            title = "Community Scripts catalog",
            terms = "MIT licence",
            body = LicenceTexts.communityScripts,
            source = "https://github.com/community-scripts/ProxmoxVE",
        ),
        LicenceEntry(
            id = "ofl-hanken",
            title = "Hanken Grotesk",
            terms = "SIL Open Font License 1.1",
            body = LicenceTexts.oflHanken,
            source = "https://github.com/marcologous/hanken-grotesk",
        ),
        LicenceEntry(
            id = "ofl-plex",
            title = "IBM Plex Mono",
            terms = "SIL Open Font License 1.1",
            body = LicenceTexts.oflIbmPlexMono,
            source = "https://github.com/IBM/plex",
        ),
        LicenceEntry(
            id = "lucide",
            title = "Lucide icons",
            terms = "ISC licence; MIT for Feather-derived glyphs",
            body = LicenceTexts.lucide,
            source = "https://github.com/lucide-icons/lucide",
        ),
        LicenceEntry(
            id = "omarchy",
            title = "Omarchy colour palettes",
            terms = "MIT licence and retained palette notices",
            body = LicenceTexts.omarchy,
            source = "https://github.com/omacom/omarchy/tree/c582e1d7f89887ec0be65f34081565a43e211d6a/themes",
        ),
        LicenceEntry(
            id = "sqlite",
            title = "SQLite",
            terms = "Public domain",
            body = "SQLite is in the public domain.\n\n" +
                "See https://www.sqlite.org/copyright.html for the project's statement.",
            source = "https://www.sqlite.org/copyright.html",
        ),
    ).sortedWith(
        compareByDescending<LicenceEntry> { it.isApplication }
            .thenBy { it.title.lowercase() },
    )

    fun byId(id: String): LicenceEntry? = entries.firstOrNull { it.id == id }
}
