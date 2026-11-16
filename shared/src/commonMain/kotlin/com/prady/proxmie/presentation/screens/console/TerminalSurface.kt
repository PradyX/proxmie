package com.prady.proxmie.presentation.screens.console

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.console.applyConsoleModifiers

/**
 * The terminal surface: the ink, the key bar, the typing field that the soft
 * keyboard cannot replace, and the hardware-key mapping. The guest console and
 * the script installer are the same terminal, so they share this instead of
 * each drawing their own.
 *
 * [lines] is the screen as the caller keeps it; [revision] only has to change
 * when that screen did, so the view can follow the bottom.
 */
@Composable
internal fun TerminalSurface(
    lines: List<String>,
    revision: Any,
    connected: Boolean,
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSize: ((columns: Int, rows: Int) -> Unit)? = null,
) {
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    LaunchedEffect(connected) {
        if (connected) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(revision) {
        if (lines.isNotEmpty()) runCatching { listState.scrollToItem(lines.lastIndex) }
    }
    Column(
        modifier
            .background(TerminalInkColour, RoundedCornerShape(12.dp))
            .padding(8.dp),
    ) {
        TerminalKeyBar(
            enabled = connected,
            ctrl = ctrl,
            alt = alt,
            onCtrl = { ctrl = !ctrl; if (ctrl) alt = false },
            onAlt = { alt = !alt; if (alt) ctrl = false },
            onKey = { text ->
                onSend(text)
                ctrl = false
                alt = false
            },
            onChord = { text ->
                onSend(applyConsoleModifiers(text, ctrl, alt))
                ctrl = false
                alt = false
            },
            onToggleKeyboard = { runCatching { focus.requestFocus() } },
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (onSize != null) {
                val columns = (maxWidth.value / 7.2f).toInt().coerceIn(20, 300)
                val rows = (maxHeight.value / 16f).toInt().coerceIn(6, 200)
                LaunchedEffect(columns, rows, connected) {
                    if (connected) onSize(columns, rows)
                }
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(lines) { line ->
                    Text(
                        text = line.ifEmpty { " " },
                        style = TerminalLine,
                    )
                }
            }
            BasicTextField(
                value = typed,
                onValueChange = { next ->
                    when {
                        next.length > typed.length -> onSend(next.substring(typed.length))
                        next.length < typed.length ->
                            repeat(typed.length - next.length) { onSend("\u007f") }
                    }
                    typed = if (next.length > 64) "" else next
                },
                enabled = connected,
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                cursorBrush = SolidColor(Color.Transparent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(
                    onSend = {
                        onSend("\r")
                        typed = ""
                    },
                ),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(1.dp)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || !connected) {
                            return@onPreviewKeyEvent false
                        }
                        val text = hardwareSequence(event.key) ?: return@onPreviewKeyEvent false
                        onSend(text)
                        true
                    },
            )
        }
    }
}

private val TerminalInkColour = Color(0xFF120E10)

private val TerminalLine = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    color = Color(0xFFE6E1E5),
    lineHeight = 16.sp,
)

/** The keys a soft keyboard cannot send, mirroring Flutter's key bar. */
@Composable
private fun TerminalKeyBar(
    enabled: Boolean,
    ctrl: Boolean,
    alt: Boolean,
    onCtrl: () -> Unit,
    onAlt: () -> Unit,
    onKey: (String) -> Unit,
    onChord: (String) -> Unit,
    onToggleKeyboard: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun key(label: String, action: () -> Unit, armed: Boolean = false) {
            TextButton(
                onClick = action,
                enabled = enabled,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 8.dp,
                    vertical = 4.dp,
                ),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (armed) FontWeight.Bold else FontWeight.Normal,
                    color = if (armed) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        key("⌨", onToggleKeyboard)
        key("Esc", { onKey("\u001b") })
        key("Ctrl", onCtrl, armed = ctrl)
        key("Alt", onAlt, armed = alt)
        key("Tab", { onKey("\t") })
        key("←", { onKey("\u001b[D") })
        key("↑", { onKey("\u001b[A") })
        key("↓", { onKey("\u001b[B") })
        key("→", { onKey("\u001b[C") })
        key("⏎", { onKey("\r") })
        key("Space", { onKey(" ") })
        key("Home", { onKey("\u001b[H") })
        key("End", { onKey("\u001b[F") })
        key("PgUp", { onKey("\u001b[5~") })
        key("PgDn", { onKey("\u001b[6~") })
        key("⌫", { onKey("\u007f") })
        key("Ctrl+C", { onKey("\u0003") })
        key("Ctrl+D", { onKey("\u0004") })
        key("Ctrl+Z", { onKey("\u001a") })
        key("|", { onChord("|") })
        key("-", { onChord("-") })
        key("/", { onChord("/") })
    }
}

private fun hardwareSequence(key: Key): String? = when (key) {
    Key.Enter, Key.NumPadEnter -> "\r"
    Key.Backspace -> "\u007f"
    Key.Tab -> "\t"
    Key.Escape -> "\u001b"
    Key.DirectionUp -> "\u001b[A"
    Key.DirectionDown -> "\u001b[B"
    Key.DirectionRight -> "\u001b[C"
    Key.DirectionLeft -> "\u001b[D"
    Key.Delete -> "\u001b[3~"
    Key.MoveHome -> "\u001b[H"
    Key.MoveEnd -> "\u001b[F"
    Key.PageUp -> "\u001b[5~"
    Key.PageDown -> "\u001b[6~"
    else -> null
}
