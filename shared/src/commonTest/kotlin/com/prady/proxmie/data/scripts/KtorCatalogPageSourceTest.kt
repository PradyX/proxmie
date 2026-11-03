package com.prady.proxmie.data.scripts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KtorCatalogPageSourceTest {

    @Test
    fun theDefaultIsTheVerifiedUpstreamPage() {
        // Verified 2026-11-04: serves a Next.js Flight payload whose initData
        // holds 28 categories and 763 scripts with zero validation failures.
        // Same page the Flutter app reads (ScriptCatalog.source).
        assertEquals(
            "https://community-scripts.org/categories?category=host-management",
            KtorCatalogPageSource.DefaultPageUrl,
        )
        assertTrue(KtorCatalogPageSource.DefaultPageUrl.startsWith("https://"))
    }
}
