package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * Scroll positions that survive process death and configuration changes, so a
 * rotation or a return from a detail screen never loses the reader's place.
 */
@Composable
fun rememberSaveableLazyListState(): LazyListState =
    rememberSaveable(saver = LazyListState.Saver) { LazyListState() }

@Composable
fun rememberSaveableLazyGridState(): LazyGridState =
    rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
