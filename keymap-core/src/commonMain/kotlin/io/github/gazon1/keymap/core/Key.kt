package io.github.gazon1.keymap.core

/**
 * Logical key identity.
 *
 * A key is either a *named* key (a stable, layout independent token such as
 * ENTER or F1) or a *character* key (a single Unicode scalar value).
 * Physical position identity is deliberately not modelled: a binding always
 * describes the key that is *produced* by the active keyboard layout.
 *
 * @property value canonical textual representation of the key.
 */
@JvmInline
public value class KeyId private constructor(public val value: String) {
    public companion object {
        /**
         * Creates a key from a documented stable token.
         *
         * Aliases such as "RETURN" or "ESC" are normalized to their canonical
         * token, so KeyId.named("RETURN") equals KeyId.named("ENTER").
         *
         * @param value stable key token, case-insensitive.
         * @throws IllegalArgumentException when the token is unknown or is a modifier key.
         */
        public fun named(value: String): KeyId {
            val canonical = NAMED_KEYS[value.uppercase()]
                ?: throw IllegalArgumentException(
                    "Unknown key token '$value'. Known tokens: " +
                        NAMED_KEYS.keys.sorted().joinToString(),
                )
            require(canonical !in MODIFIER_KEY_TOKENS) {
                "'$canonical' is a modifier key and cannot be used as a stroke key"
            }
            return KeyId(canonical)
        }

        /**
         * Creates a key from a single Unicode scalar value.
         *
         * @param codePoint Unicode code point of the character.
         * @throws IllegalArgumentException when the code point is not a valid Unicode scalar value.
         */
        public fun character(codePoint: Int): KeyId {
            require(codePoint in 0..MAX_CODE_POINT && Character.isValidCodePoint(codePoint)) {
                "Invalid Unicode code point $codePoint"
            }
            require(codePoint !in SURROGATE_RANGE) {
                "Surrogate code points are not valid Unicode scalar values: $codePoint"
            }
            return KeyId(String(Character.toChars(codePoint)))
        }

        private const val MAX_CODE_POINT = 0x10FFFF
        private val SURROGATE_RANGE = 0xD800..0xDFFF
    }
}

/**
 * Modifier keys tracked separately from the produced key.
 *
 * Modifier sets are mathematical sets: the insertion order is irrelevant and
 * two strokes with the same modifiers are equal.
 */
public enum class Modifier {
    CTRL,
    ALT,
    SHIFT,
    META,
}

/**
 * A single normalized key press: one produced key plus the modifiers held with it.
 *
 * Modifier-only strokes are not representable: a stroke always carries exactly
 * one non-modifier key.
 *
 * @property key produced logical key.
 * @property modifiers modifiers held while the key was produced.
 */
public data class KeyStroke(
    public val key: KeyId,
    public val modifiers: Set<Modifier> = emptySet(),
)

/**
 * An ordered, non-empty list of strokes.
 *
 * Stroke order is significant, modifier order inside a stroke is not.
 *
 * @property strokes strokes in press order.
 * @throws IllegalArgumentException when the sequence is empty.
 */
public data class KeySequence(public val strokes: List<KeyStroke>) {
    init {
        require(strokes.isNotEmpty()) { "A key sequence must contain at least one stroke" }
    }

    /** Number of strokes in this sequence. */
    public val size: Int get() = strokes.size

    /** Prefix of this sequence with the given number of strokes. */
    public fun prefix(length: Int): KeySequence = KeySequence(strokes.take(length))

    /** This sequence without its first stroke. */
    public fun tail(): KeySequence = KeySequence(strokes.drop(1))

    /** Whether this sequence starts with the given sequence. */
    public fun startsWith(prefix: KeySequence): Boolean =
        strokes.take(prefix.strokes.size) == prefix.strokes
}

internal val NAMED_KEYS: Map<String, String> = buildMap {
    val canonical = listOf(
        "ENTER",
        "ESCAPE",
        "SPACE",
        "TAB",
        "BACKSPACE",
        "DELETE",
        "INSERT",
        "HOME",
        "END",
        "PAGE_UP",
        "PAGE_DOWN",
        "ARROW_UP",
        "ARROW_DOWN",
        "ARROW_LEFT",
        "ARROW_RIGHT",
        "F1",
        "F2",
        "F3",
        "F4",
        "F5",
        "F6",
        "F7",
        "F8",
        "F9",
        "F10",
        "F11",
        "F12",
    )
    canonical.forEach { put(it, it) }
    put("RETURN", "ENTER")
    put("ESC", "ESCAPE")
    put("SPACEBAR", "SPACE")
    put("DEL", "DELETE")
    put("BS", "BACKSPACE")
    put("INS", "INSERT")
    put("UP", "ARROW_UP")
    put("DOWN", "ARROW_DOWN")
    put("LEFT", "ARROW_LEFT")
    put("RIGHT", "ARROW_RIGHT")
    put("PGUP", "PAGE_UP")
    put("PGDN", "PAGE_DOWN")
    put("ARROWLEFT", "ARROW_LEFT")
    put("ARROWRIGHT", "ARROW_RIGHT")
    put("ARROWUP", "ARROW_UP")
    put("ARROWDOWN", "ARROW_DOWN")
    put("PAGEUP", "PAGE_UP")
    put("PAGEDOWN", "PAGE_DOWN")
}

internal val MODIFIER_KEY_TOKENS: Set<String> = setOf("CONTROL", "SHIFT", "ALT", "META")
