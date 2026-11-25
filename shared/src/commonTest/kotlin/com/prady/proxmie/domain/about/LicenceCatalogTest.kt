package com.prady.proxmie.domain.about

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LicenceCatalogTest {

    @Test
    fun theApplicationComesFirstAndPackagesAreCaseInsensitivelyAlphabetical() {
        val entries = LicenceCatalog.entries
        assertEquals("proxmie", entries.first().id)
        assertTrue(entries.first().isApplication)

        val rest = entries.drop(1)
        assertFalse(rest.any { it.isApplication })
        assertEquals(
            rest.map { it.title.lowercase() }.sorted(),
            rest.map { it.title.lowercase() },
        )
    }

    @Test
    fun everyNoticeHasAUniqueIdAndReadableContent() {
        val entries = LicenceCatalog.entries
        assertEquals(10, entries.size)
        assertEquals(entries.size, entries.map { it.id }.toSet().size)
        entries.forEach { entry ->
            assertTrue(entry.title.isNotBlank(), "${entry.id} has no title")
            assertTrue(entry.terms.isNotBlank(), "${entry.id} has no terms")
            assertTrue(entry.body.isNotBlank(), "${entry.id} has no licence text")
        }
    }

    @Test
    fun bundledNoticesKeepTheirRequiredText() {
        fun body(id: String): String = LicenceCatalog.byId(id)?.body.orEmpty()

        assertTrue(body("apache").contains("Apache License"))
        assertTrue(body("apache").contains("Compose Multiplatform"))
        assertTrue(body("lucide").contains("ISC License"))
        assertTrue(body("lucide").contains("Feather"))
        assertTrue(body("ofl-archivo").contains("SIL OPEN FONT LICENSE Version 1.1"))
        assertTrue(body("ofl-archivo").contains("Omnibus-Type/Archivo"))
        assertTrue(body("ofl-bricolage").contains("Bricolage Grotesque"))
        assertTrue(body("ofl-hanken").contains("Hanken Grotesk"))
        assertTrue(body("ofl-plex").contains("IBM Corp"))
        assertTrue(body("community-scripts").contains("Copyright (c) 2021-2026 tteck"))
        assertTrue(body("omarchy").contains("Omarchy stock color data"))
        assertTrue(body("sqlite").contains("public domain"))
    }

    @Test
    fun theApplicationNoticeIsTheRepositoryLicence() {
        val application = LicenceCatalog.byId("proxmie")
        assertTrue(application != null)
        assertEquals("GNU General Public License v3.0", application.terms)
        assertTrue(application.body.contains("GNU GENERAL PUBLIC LICENSE"))
        assertTrue(application.body.contains("Version 3, 29 June 2007"))
        assertTrue(application.body.contains("TERMS AND CONDITIONS"))
    }

    @Test
    fun everyThirdPartyNoticeNamesItsSource() {
        LicenceCatalog.entries.filterNot { it.isApplication }.forEach { entry ->
            assertTrue(!entry.source.isNullOrBlank(), "${entry.id} has no source")
        }
    }

    @Test
    fun anUnknownIdDoesNotResolve() {
        assertNull(LicenceCatalog.byId("not-a-licence"))
    }

    @Test
    fun theBuildFormatsTheVersionTodaysBuildAndDesktopPackageFromOneSource() {
        val build = AppBuild(versionName = "1.2.3", buildNumber = 7)
        assertEquals("Version 1.2.3 · build 7", build.versionLine)
        assertEquals("Desktop package 1.2.3", build.packageVersionLine)
    }

    @Test
    fun theGeneratedBuildIdentityIsPresent() {
        val build = currentAppBuild
        assertTrue(build.versionName.isNotBlank())
        assertTrue(build.buildNumber > 0)
        assertEquals(AppVersion.name, build.versionName)
        assertEquals(AppVersion.code, build.buildNumber)
    }
}
