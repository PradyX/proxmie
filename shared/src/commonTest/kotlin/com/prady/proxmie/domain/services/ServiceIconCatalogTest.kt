package com.prady.proxmie.domain.services

import com.prady.proxmie.presentation.components.serviceIconInitial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val REF = "0123456789abcdef0123456789abcdef01234567"

private fun catalogJson(vararg icons: String): String =
    """{"schemaVersion":1,"ref":"$REF","icons":[${icons.joinToString(",")}]}"""

class ServiceIconCatalogTest {
    @Test
    fun parsesTheRealEntriesAndDropsValuesThatCannotBeFetched() {
        val catalog = ServiceIconCatalog.fromJsonString(
            catalogJson(
                """{"s":"jellyfin"}""",
                """{"s":"Plex Media Server"}""",
                """{"s":"plex","a":["Plex Media Server"],"l":"plex-light"}""",
                """{"s":"proxmox","d":"../escape","l":"proxmox-light"}""",
                """{"s":""}""",
                "\"nope\"",
            ),
        )
        assertNotNull(catalog)
        assertEquals(3, catalog.length)
        assertEquals(listOf("Plex Media Server"), catalog["plex"]!!.aliases)
        assertEquals("plex-light", catalog["plex"]!!.light)
        assertNull(catalog["proxmox"]!!.dark)
        assertEquals("proxmox", catalog["proxmox"]!!.fileSlug(ServiceIconVariant.dark))
        assertNull(catalog["unknown"])
    }

    @Test
    fun rejectsPayloadsThatAreNotThisSchema() {
        for (raw in listOf(
            "not json",
            """{"schemaVersion":2,"ref":"$REF","icons":[{"s":"plex"}]}""",
            """{"schemaVersion":1,"ref":"main","icons":[{"s":"plex"}]}""",
            """{"schemaVersion":1,"ref":"$REF","icons":[]}""",
            """{"schemaVersion":1,"ref":"$REF","icons":{}}""",
        )) {
            assertNull(ServiceIconCatalog.fromJsonString(raw), raw)
        }
    }

    @Test
    fun ranksExactNamesFirstAndShortensTiesByTheCanonicalSlug() {
        val catalog = ServiceIconCatalog.fromJsonString(
            catalogJson(
                """{"s":"plex-requests"}""",
                """{"s":"plex","l":"plex-light"}""",
                """{"s":"home-assistant","a":["Home Assistant OS"]}""",
                """{"s":"jellyfin"}""",
                """{"s":"jellyseerr"}""",
            ),
        )!!
        assertEquals("plex", catalog.search("Plex").first().slug)
        assertEquals("plex-requests", catalog.search("plex requests").first().slug)
        assertEquals("home-assistant", catalog.search("Home Assistant").first().slug)
        assertEquals("jellyfin", catalog.search("jellyfin").first().slug)
        assertEquals(listOf("jellyseerr"), catalog.search("seerr").map { it.slug })
        assertTrue(catalog.search("").isEmpty())
        assertTrue(catalog.search("nothing-like-this").isEmpty())
        assertEquals(1, catalog.search("plex", limit = 1).size)
    }

    @Test
    fun exactMatchOnlyFiresOnTheWholeName() {
        val catalog = ServiceIconCatalog.fromJsonString(
            catalogJson("""{"s":"jellyfin"}""", """{"s":"jellyseerr"}"""),
        )!!
        assertEquals("jellyfin", catalog.exactMatch("  Jellyfin ")!!.slug)
        assertNull(catalog.exactMatch("jelly"))
        assertNull(catalog.exactMatch("jellyfi"))
        assertNull(catalog.exactMatch(""))
    }

    @Test
    fun picksTheArtworkDrawnForTheSurface() {
        val both = ServiceIconEntry("plex", dark = "plex-dark", light = "plex-light")
        val lightOnly = ServiceIconEntry("medium", light = "medium-light")
        val plain = ServiceIconEntry("jellyfin")

        assertEquals(ServiceIconVariant.dark, both.preferredVariant(darkSurface = true))
        assertEquals(ServiceIconVariant.light, both.preferredVariant(darkSurface = false))
        assertEquals("plex", both.fileSlug(ServiceIconVariant.base))
        assertEquals("plex-dark", both.fileSlug(ServiceIconVariant.dark))
        assertEquals(ServiceIconVariant.light, lightOnly.preferredVariant(darkSurface = true))
        assertEquals(ServiceIconVariant.base, plain.preferredVariant(darkSurface = true))
        assertEquals("jellyfin", plain.fileSlug(ServiceIconVariant.light))
    }

    @Test
    fun titlesReadLikeServiceNames() {
        assertEquals("Home Assistant", serviceIconTitle("home-assistant"))
        assertEquals("1panel", serviceIconTitle("1panel"))
        assertEquals("1337x", serviceIconTitle("1337x"))
        assertEquals("Actual Budget", serviceIconTitle("actual_budget"))
    }

    @Test
    fun anUnknownServiceFallsBackToItsFirstLetter() {
        assertEquals("J", serviceIconInitial("jellyfin"))
        assertEquals("P", serviceIconInitial("  Plex"))
        assertEquals("?", serviceIconInitial(""))
        assertNull(ServiceIconCatalog.fromJsonString(catalogJson("{\"s\":\"plex\"}"))!!["unknown"])
    }

    @Test
    fun onlySafeSlugsAreEverClaimed() {
        assertTrue(validServiceIconSlug("plex"))
        assertTrue(validServiceIconSlug("home-assistant"))
        assertTrue(validServiceIconSlug("a".repeat(60)))
        assertTrue(!validServiceIconSlug("a".repeat(61)))
        assertTrue(!validServiceIconSlug("../escape"))
        assertTrue(!validServiceIconSlug("Plex"))
        assertTrue(!validServiceIconSlug(null))
    }
}
