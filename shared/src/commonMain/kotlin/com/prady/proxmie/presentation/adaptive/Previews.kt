package com.prady.proxmie.presentation.adaptive

import org.jetbrains.compose.ui.tooling.preview.Preview

/**
 * Render every screen on all major form factors — phone, foldable, tablet.
 * Add to each screen's preview so regressions on large screens are visible
 * in the IDE without a device.
 */
@Preview(name = "Phone", widthDp = 360, heightDp = 800, showBackground = true)
@Preview(name = "Foldable", widthDp = 840, heightDp = 900, showBackground = true)
@Preview(name = "Tablet", widthDp = 1280, heightDp = 800, showBackground = true)
annotation class FormFactorPreviews
