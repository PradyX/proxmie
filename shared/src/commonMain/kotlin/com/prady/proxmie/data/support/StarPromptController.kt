package com.prady.proxmie.data.support

import com.prady.proxmie.data.preferences.PreferenceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * The occasional "star Proxmie" nudge on Home.
 *
 * Nothing here is a checklist: one roll per process, and only for a real saved
 * session, so a first-run setup screen never meets it. A dismissal — whether
 * the prompt was closed or the repository was opened — is written once and
 * never asked about again, which is what keeps the nudge from nagging.
 */
class StarPromptController(
    private val store: PreferenceStore? = null,
    private val chance: Double = DefaultChance,
    private val random: Random = Random.Default,
) {

    private val _prompt = MutableStateFlow(false)
    val prompt: StateFlow<Boolean> = _prompt.asStateFlow()

    private var considered = false

    /** Rolls at most once per process and only while the nudge is unanswered. */
    suspend fun consider() {
        if (considered) return
        considered = true
        if (answered()) return
        if (random.nextDouble() >= chance) return
        _prompt.value = true
    }

    /** Closes the prompt for good; it is never offered again. */
    suspend fun dismiss() {
        _prompt.value = false
        runCatching { store?.write(AnsweredKey, "true") }
    }

    private suspend fun answered(): Boolean =
        runCatching { store?.read(AnsweredKey) }.getOrNull() != null

    companion object {
        const val AnsweredKey = "support.starPrompt.answered.v1"

        /** One launch in four asks, so a daily user meets it about weekly. */
        const val DefaultChance = 0.25
    }
}
