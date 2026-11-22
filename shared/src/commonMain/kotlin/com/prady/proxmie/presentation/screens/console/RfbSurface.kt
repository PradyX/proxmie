package com.prady.proxmie.presentation.screens.console

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.console.RfbKeys
import com.prady.proxmie.domain.console.SpiceCursorImage
import com.prady.proxmie.domain.console.SpiceCursorState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The VM's own framebuffer, drawn at the largest integer-friendly scale that
 * fits, with touch, wheel and hardware-keyboard input mapped onto RFB events.
 * It asks for no extra permission, never moves the remote pointer by itself and
 * never keeps a transcript.
 */
@Composable
fun RfbSurface(
    display: RfbDisplay?,
    connected: Boolean,
    cursor: SpiceCursorState? = null,
    onPointer: (x: Int, y: Int, buttons: Int) -> Unit,
    onScroll: (up: Boolean) -> Unit,
    onKey: (keysym: Int, down: Boolean) -> Unit,
    onRightClick: () -> Unit,
    onTypeRequest: () -> Unit,
    keyBarAtTop: Boolean = true,
    onToggleFullscreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var cursorBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var builtCursor by remember { mutableStateOf<SpiceCursorImage?>(null) }
    var builtRevision by remember { mutableStateOf(-1L) }
    var zoom by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val keyboardFocus = remember { FocusRequester() }
    var typed by remember { mutableStateOf(ANCHOR) }
    val liveFrame by rememberUpdatedState(display)
    val liveConnected by rememberUpdatedState(connected)
    val currentPointer by rememberUpdatedState(onPointer)
    val currentScroll by rememberUpdatedState(onScroll)
    val currentKey by rememberUpdatedState(onKey)

    // SPICE sends the pointer shape on its own channel, so the surface draws it
    // over the picture at the guest's reported position.
    LaunchedEffect(cursor?.image) {
        val image = cursor?.image
        if (image === builtCursor) return@LaunchedEffect
        cursorBitmap = image?.let { framebufferImage(it.pixels, it.width, it.height) }
        builtCursor = image
    }

    LaunchedEffect(display?.revision, display?.width, display?.height) {
        val current = display ?: return@LaunchedEffect
        if (current.revision == builtRevision) return@LaunchedEffect
        // The client writes pixels in place, so copy on this thread and decode
        // off it; a newer revision simply replaces the older picture.
        val pixels = current.framebuffer.pixels.copyOf()
        bitmap = withContext(Dispatchers.Default) {
            framebufferImage(pixels, current.width, current.height)
        }
        builtRevision = current.revision
    }

    val keyBar: @Composable () -> Unit = {
        RfbKeyBar(
            enabled = connected,
            onKey = { keysym ->
                onKey(keysym, true)
                onKey(keysym, false)
            },
            onScroll = onScroll,
            onRightClick = onRightClick,
            onTypeRequest = onTypeRequest,
            onKeyboard = { runCatching { keyboardFocus.requestFocus() } },
        )
    }

    Column(modifier) {
        // On the page the keys sit above the guest's screen, directly under the
        // page's own actions; full screen moves them to the bottom so the
        // display gets the whole remaining height and the thumb can still
        // reach the row.
        if (keyBarAtTop) keyBar()
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(Color(0xFF0B0A0C)),
        ) {
            val box = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val frameWidth = display?.width ?: 0
            val frameHeight = display?.height ?: 0
            val fit = if (frameWidth > 0 && frameHeight > 0) {
                min(box.width / frameWidth, box.height / frameHeight)
            } else {
                0f
            }
            val scale = fit * zoom
            val origin = originFor(box, frameWidth, frameHeight, scale, pan)

            Canvas(Modifier.fillMaxSize()) {
                val image = bitmap
                if (image != null && scale > 0f) {
                    drawImage(
                        image = image,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(image.width, image.height),
                        dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                        dstSize = IntSize(
                            (image.width * scale).roundToInt(),
                            (image.height * scale).roundToInt(),
                        ),
                        filterQuality = FilterQuality.Low,
                    )
                }
                val pointer = cursor?.image
                val shape = cursorBitmap
                if (pointer != null && shape != null && cursor.visible && scale > 0f) {
                    drawImage(
                        image = shape,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(shape.width, shape.height),
                        dstOffset = IntOffset(
                            (origin.x + (cursor.x - pointer.hotX) * scale).roundToInt(),
                            (origin.y + (cursor.y - pointer.hotY) * scale).roundToInt(),
                        ),
                        dstSize = IntSize(
                            (shape.width * scale).roundToInt(),
                            (shape.height * scale).roundToInt(),
                        ),
                        filterQuality = FilterQuality.Low,
                    )
                }
            }

            if (display == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (connected) "Waiting for the VM display…" else "The VM display is not connected.",
                        color = Color(0xFFE6E1E5),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            // One finger moves the guest's pointer; two fingers pinch and pan
            // the local view. A view gesture releases the button first so a
            // pinch never drags or selects inside the guest.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(connected, frameWidth, frameHeight) {
                        awaitEachGesture {
                            val first = awaitFirstDown(requireUnconsumed = false)
                            val size = Size(this.size.width.toFloat(), this.size.height.toFloat())
                            val frame = liveFrame
                            val base = if (frame != null && frame.width > 0 && frame.height > 0) {
                                min(size.width / frame.width, size.height / frame.height)
                            } else {
                                0f
                            }
                            var gestureScale = base * zoom
                            var gestureOrigin = originFor(size, frame?.width ?: 0, frame?.height ?: 0, gestureScale, pan)
                            var lastPosition = first.position
                            var viewGesture = false
                            var lastDistance = 0f
                            var lastCentroid = first.position
                            if (connected) {
                                remote(lastPosition, gestureOrigin, gestureScale, frame)?.let { (x, y) ->
                                    currentPointer(x, y, 1)
                                }
                            }
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    if (!viewGesture) {
                                        viewGesture = true
                                        remote(lastPosition, gestureOrigin, gestureScale, frame)?.let { (x, y) ->
                                            currentPointer(x, y, 0)
                                        }
                                    }
                                    val a = pressed[0].position
                                    val b = pressed[1].position
                                    val distance = (a - b).getDistance()
                                    val centroid = (a + b) / 2f
                                    if (lastDistance > 0f && distance > 0f && base > 0f) {
                                        val next = (zoom * (distance / lastDistance)).coerceIn(1f, 6f)
                                        val content = (centroid - gestureOrigin) / (base * zoom)
                                        val centered = originFor(size, frame!!.width, frame.height, base * next, Offset.Zero)
                                        pan = centroid + (centroid - lastCentroid) -
                                            content * (base * next) - centered
                                        zoom = next
                                        gestureScale = base * next
                                        gestureOrigin = originFor(size, frame.width, frame.height, gestureScale, pan)
                                    }
                                    lastDistance = distance
                                    lastCentroid = centroid
                                    pressed.forEach { it.consume() }
                                } else if (!viewGesture) {
                                    val change = pressed.first()
                                    change.consume()
                                    lastPosition = change.position
                                    if (connected) {
                                        remote(lastPosition, gestureOrigin, gestureScale, frame)?.let { (x, y) ->
                                            currentPointer(x, y, 1)
                                        }
                                    }
                                }
                                if (event.changes.none { it.pressed }) break
                            }
                            if (!viewGesture) {
                                remote(lastPosition, gestureOrigin, gestureScale, frame)?.let { (x, y) ->
                                    currentPointer(x, y, 0)
                                }
                            }
                        }
                    }
                    .pointerInput(connected) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type != PointerEventType.Scroll) continue
                                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (delta == 0f) continue
                                if (liveConnected) currentScroll(delta < 0f)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            )

            // Full screen belongs on the picture, not at the end of a key row a
            // phone has to scroll sideways to reach.
            if (onToggleFullscreen != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xCC1B181C),
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                ) {
                    Box(
                        Modifier.size(40.dp).clickable(onClick = onToggleFullscreen),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "⛶",
                            color = Color(0xFFE6E1E5),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (zoom > 1f) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xCC1B181C),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                ) {
                    TextButton(
                        onClick = {
                            zoom = 1f
                            pan = Offset.Zero
                        },
                    ) {
                        Text("${(zoom * 10).roundToInt() / 10f}× · Fit", color = Color.White)
                    }
                }
            }

            BasicTextField(
                value = typed,
                onValueChange = { next ->
                    if (next == ANCHOR) return@BasicTextField
                    val characters = next.replace(ANCHOR, "")
                    if (characters.isEmpty()) {
                        // The anchor is gone, so this was the keyboard's own backspace.
                        currentKey(RfbKeys.backspace, true)
                        currentKey(RfbKeys.backspace, false)
                    } else {
                        for (character in characters) {
                            val keysym = RfbKeys.keysymForCharacter(character.code) ?: continue
                            currentKey(keysym, true)
                            currentKey(keysym, false)
                        }
                    }
                    typed = ANCHOR
                },
                textStyle = TextStyle(fontSize = 1.sp, color = Color.Transparent),
                cursorBrush = SolidColor(Color.Transparent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.None,
                ),
                modifier = Modifier
                    .size(1.dp)
                    .focusRequester(keyboardFocus)
                    .onPreviewKeyEvent { event -> handleHardwareKey(event, connected, currentKey) },
            )
        }

        if (!keyBarAtTop) keyBar()
    }
}

private const val ANCHOR = "\u200b"

private fun originFor(
    size: Size,
    frameWidth: Int,
    frameHeight: Int,
    scale: Float,
    pan: Offset,
): Offset = Offset(
    (size.width - frameWidth * scale) / 2f,
    (size.height - frameHeight * scale) / 2f,
) + pan

private fun remote(
    position: Offset,
    origin: Offset,
    scale: Float,
    frame: RfbDisplay?,
): Pair<Int, Int>? {
    if (frame == null || scale <= 0f) return null
    val x = ((position.x - origin.x) / scale).toInt()
    val y = ((position.y - origin.y) / scale).toInt()
    if (x < 0 || y < 0 || x >= frame.width || y >= frame.height) return null
    return x to y
}

private fun handleHardwareKey(
    event: KeyEvent,
    connected: Boolean,
    onKey: (Int, Boolean) -> Unit,
): Boolean {
    if (!connected) return false
    if (event.type != KeyEventType.KeyDown && event.type != KeyEventType.KeyUp) return false
    val keysym = keysymFor(event) ?: return false
    onKey(keysym, event.type == KeyEventType.KeyDown)
    return true
}

private fun keysymFor(event: KeyEvent): Int? {
    val character = event.utf16CodePoint
    if (character != 0) {
        RfbKeys.keysymForCharacter(character)?.let { return it }
    }
    return when (event.key) {
        Key.Escape -> RfbKeys.escape
        Key.Tab -> RfbKeys.tab
        Key.Enter, Key.NumPadEnter -> RfbKeys.enter
        Key.Backspace -> RfbKeys.backspace
        Key.Delete -> RfbKeys.delete
        Key.Insert -> RfbKeys.insert
        Key.MoveHome -> RfbKeys.home
        Key.MoveEnd -> RfbKeys.end
        Key.PageUp -> RfbKeys.pageUp
        Key.PageDown -> RfbKeys.pageDown
        Key.DirectionUp -> RfbKeys.up
        Key.DirectionDown -> RfbKeys.down
        Key.DirectionLeft -> RfbKeys.left
        Key.DirectionRight -> RfbKeys.right
        Key.ShiftLeft -> RfbKeys.shiftLeft
        Key.CtrlLeft -> RfbKeys.controlLeft
        Key.AltLeft -> RfbKeys.altLeft
        Key.MetaLeft -> RfbKeys.metaLeft
        Key.F1 -> RfbKeys.f1
        else -> null
    }
}

/** The keys a VM's BIOS, installer or OS needs but a soft keyboard cannot send. */
@Composable
private fun RfbKeyBar(
    enabled: Boolean,
    onKey: (Int) -> Unit,
    onScroll: (Boolean) -> Unit,
    onRightClick: () -> Unit,
    onTypeRequest: () -> Unit,
    onKeyboard: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun key(label: String, action: () -> Unit) {
            TextButton(onClick = action, enabled = enabled) {
                Text(label, style = MaterialTheme.typography.labelMedium)
            }
        }
        key("Esc") { onKey(RfbKeys.escape) }
        key("Tab") { onKey(RfbKeys.tab) }
        key("Enter") { onKey(RfbKeys.enter) }
        key("⌫") { onKey(RfbKeys.backspace) }
        key("Del") { onKey(RfbKeys.delete) }
        key("↑") { onKey(RfbKeys.up) }
        key("↓") { onKey(RfbKeys.down) }
        key("←") { onKey(RfbKeys.left) }
        key("→") { onKey(RfbKeys.right) }
        key("Ctrl+Alt+Del") {
            onKey(RfbKeys.controlLeft)
            onKey(RfbKeys.altLeft)
            onKey(RfbKeys.delete)
        }
        key("Right click", onRightClick)
        key("Scroll ↑") { onScroll(true) }
        key("Scroll ↓") { onScroll(false) }
        key("Type…", onTypeRequest)
        key("⌨") { onKeyboard() }
    }
}
