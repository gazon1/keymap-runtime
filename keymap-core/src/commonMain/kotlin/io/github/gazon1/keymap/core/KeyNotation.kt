package io.github.gazon1.keymap.core

/**
 * Parses the compact textual notation used by the declarative DSL.
 *
 * A stroke is written as one or more modifiers followed by the key, for
 * example "Ctrl+Shift+K". A sequence is a whitespace separated list of
 * strokes, for example "Space t c". Single character tokens are character
 * keys, longer tokens are named keys ("Enter", "F5", "ArrowLeft").
 *
 * @param text textual notation.
 * @return parsed sequence.
 * @throws IllegalArgumentException when the notation is malformed.
 */
public fun parseKeySequence(text: String): KeySequence {
    val tokens = text.split(' ', Char(9), Char(10), Char(13)).filter { it.isNotEmpty() }
    require(tokens.isNotEmpty()) { "A key sequence must not be empty" }
    return KeySequence(tokens.map(::parseKeyStroke))
}

/**
 * Renders this sequence in the compact textual notation.
 *
 * @return textual notation, for example "Ctrl+K" or "Space t c".
 */
public fun KeySequence.toNotation(): String = strokes.joinToString(" ") { stroke ->
    val modifiers = stroke.modifiers.sortedBy { it.ordinal }.joinToString("+") { modifier ->
        when (modifier) {
            Modifier.CTRL -> "Ctrl"
            Modifier.ALT -> "Alt"
            Modifier.SHIFT -> "Shift"
            Modifier.META -> "Meta"
        }
    }
    val key = stroke.key.value.let { token -> DISPLAY_NAMES[token] ?: token }
    if (modifiers.isEmpty()) key else "$modifiers+$key"
}

private fun parseKeyStroke(token: String): KeyStroke {
    val parts = token.split('+').map { it.trim() }
    require(parts.isNotEmpty()) { "A key stroke must not be empty" }
    require(parts.none { it.isEmpty() }) {
        "Invalid key stroke '$token': it must not contain an empty component"
    }
    val keyPart = parts.last()
    val modifiers = parts.dropLast(1).map { part ->
        MODIFIER_ALIASES[part.lowercase()]
            ?: throw IllegalArgumentException("Unknown modifier '$part' in key stroke '$token'")
    }.toSet()
    return KeyStroke(parseKey(keyPart, token), modifiers)
}

private fun parseKey(part: String, token: String): KeyId {
    val codePoint = part.singleCodePoint()
    return if (codePoint != null) {
        KeyId.character(codePoint)
    } else {
        try {
            KeyId.named(part)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("Unknown key '$part' in key stroke '$token'", error)
        }
    }
}

/**
 * Code point of this text when it is exactly one Unicode scalar value.
 *
 * A supplementary character is encoded as a surrogate pair, so its length in
 * UTF-16 code units is two.
 */
private fun String.singleCodePoint(): Int? {
    if (length == 1) {
        val code = this[0].code
        return if (code in LOW_SURROGATE_RANGE) null else code
    }
    if (length == 2) {
        val first = this[0].code
        val second = this[1].code
        if (first in HIGH_SURROGATE_RANGE && second in LOW_SURROGATE_RANGE) {
            return SUPPLEMENTARY_CODE_POINT_OFFSET +
                ((first - HIGH_SURROGATE_START) shl 10) +
                (second - LOW_SURROGATE_START)
        }
    }
    return null
}

private const val HIGH_SURROGATE_START = 0xD800
private const val LOW_SURROGATE_START = 0xDC00
private const val SUPPLEMENTARY_CODE_POINT_OFFSET = 0x10000
private val HIGH_SURROGATE_RANGE = HIGH_SURROGATE_START..0xDBFF
private val LOW_SURROGATE_RANGE = LOW_SURROGATE_START..0xDFFF

private val MODIFIER_ALIASES: Map<String, Modifier> = mapOf(
    "ctrl" to Modifier.CTRL,
    "control" to Modifier.CTRL,
    "alt" to Modifier.ALT,
    "opt" to Modifier.ALT,
    "option" to Modifier.ALT,
    "shift" to Modifier.SHIFT,
    "meta" to Modifier.META,
    "cmd" to Modifier.META,
    "command" to Modifier.META,
    "super" to Modifier.META,
    "win" to Modifier.META,
)

private val DISPLAY_NAMES: Map<String, String> = mapOf(
    "ENTER" to "Enter",
    "ESCAPE" to "Escape",
    "SPACE" to "Space",
    "TAB" to "Tab",
    "BACKSPACE" to "Backspace",
    "DELETE" to "Delete",
    "INSERT" to "Insert",
    "HOME" to "Home",
    "END" to "End",
    "PAGE_UP" to "PageUp",
    "PAGE_DOWN" to "PageDown",
    "ARROW_UP" to "ArrowUp",
    "ARROW_DOWN" to "ArrowDown",
    "ARROW_LEFT" to "ArrowLeft",
    "ARROW_RIGHT" to "ArrowRight",
)
