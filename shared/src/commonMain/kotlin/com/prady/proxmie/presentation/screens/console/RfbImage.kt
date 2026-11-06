package com.prady.proxmie.presentation.screens.console

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Turns the client's packed ARGB framebuffer into an image the surface can draw.
 * Each platform uses its own bitmap type; no pixel format conversion happens
 * anywhere else.
 */
expect fun framebufferImage(pixels: IntArray, width: Int, height: Int): ImageBitmap
