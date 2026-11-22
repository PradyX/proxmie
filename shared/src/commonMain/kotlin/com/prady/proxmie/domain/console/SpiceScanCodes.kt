package com.prady.proxmie.domain.console

/**
 * Set-1 (XT) keyboard scancodes for SPICE's `SPICE_MSGC_INPUTS_KEY_SCANCODE`.
 *
 * Raw scancodes are used rather than `key_down`/`key_up` so extended keys keep
 * their `0xe0` prefix instead of relying on an encoding this build has no way
 * to verify. A break code is the make code with its last byte's high bit set.
 */
object SpiceScanCodes {

    /** One printable character: its make code, and whether Shift must be held. */
    class Stroke(val make: ByteArray, val shift: Boolean)

    private const val extended = 0xe0

    private val named = mapOf(
        RfbKeys.escape to byteArrayOf(0x01),
        RfbKeys.tab to byteArrayOf(0x0f),
        RfbKeys.enter to byteArrayOf(0x1c),
        RfbKeys.backspace to byteArrayOf(0x0e),
        RfbKeys.insert to byteArrayOf(extended.toByte(), 0x52),
        RfbKeys.delete to byteArrayOf(extended.toByte(), 0x53),
        RfbKeys.home to byteArrayOf(extended.toByte(), 0x47),
        RfbKeys.end to byteArrayOf(extended.toByte(), 0x4f),
        RfbKeys.pageUp to byteArrayOf(extended.toByte(), 0x49),
        RfbKeys.pageDown to byteArrayOf(extended.toByte(), 0x51),
        RfbKeys.left to byteArrayOf(extended.toByte(), 0x4b),
        RfbKeys.up to byteArrayOf(extended.toByte(), 0x48),
        RfbKeys.right to byteArrayOf(extended.toByte(), 0x4d),
        RfbKeys.down to byteArrayOf(extended.toByte(), 0x50),
        RfbKeys.shiftLeft to byteArrayOf(0x2a),
        RfbKeys.controlLeft to byteArrayOf(0x1d),
        RfbKeys.altLeft to byteArrayOf(0x38),
        RfbKeys.metaLeft to byteArrayOf(extended.toByte(), 0x5b),
        RfbKeys.f1 to byteArrayOf(0x3b),
    )

    /** Modifier make codes typed text needs held around a character. */
    val shiftMake: ByteArray = byteArrayOf(0x2a)

    private const val rowDigits = "1234567890-="
    private const val rowTop = "qwertyuiop[]"
    private const val rowHome = "asdfghjkl;'"
    private const val rowBottom = "zxcvbnm,./"

    private val unshifted = buildMap {
        rowDigits.forEachIndexed { index, character -> put(character, 0x02 + index) }
        rowTop.forEachIndexed { index, character -> put(character, 0x10 + index) }
        rowHome.forEachIndexed { index, character -> put(character, 0x1e + index) }
        rowBottom.forEachIndexed { index, character -> put(character, 0x2c + index) }
        put('`', 0x29)
        put('\\', 0x2b)
        put(' ', 0x39)
    }

    /**
     * The key each shifted character sits on: `!` over `1` through `)` over
     * `0`, `_` over `-`, `+` over `=`, and so on along the same rows.
     */
    private val shiftedBase: Map<Char, Char> = mapOf(
        '!' to '1', '@' to '2', '#' to '3', '$' to '4', '%' to '5',
        '^' to '6', '&' to '7', '*' to '8', '(' to '9', ')' to '0',
        '_' to '-', '+' to '=', '{' to '[', '}' to ']', '|' to '\\',
        ':' to ';', '"' to '\'', '<' to ',', '>' to '.', '?' to '/', '~' to '`',
    )

    /** The make code for a named key, or null when this build has no mapping. */
    fun forKeysym(keysym: Int): ByteArray? = named[keysym]

    /** A printable ASCII character as a scancode, plus whether Shift is implied. */
    fun forCharacter(code: Int): Stroke? {
        if (code !in 0x20..0x7e) return null
        val character = code.toChar()
        val lower = character.lowercaseChar()
        if (character in 'A'..'Z') {
            val base = unshifted[lower] ?: return null
            return Stroke(byteArrayOf(base.toByte()), shift = true)
        }
        val base = unshifted[character] ?: shiftedBase[character]?.let { unshifted[it] } ?: return null
        return Stroke(byteArrayOf(base.toByte()), shift = character in shiftedBase)
    }

    /** The break code for one make code: the last byte with its high bit set. */
    fun release(make: ByteArray): ByteArray {
        if (make.isEmpty()) return make
        val out = make.copyOf()
        out[out.size - 1] = (out[out.size - 1].toInt() or 0x80).toByte()
        return out
    }
}
