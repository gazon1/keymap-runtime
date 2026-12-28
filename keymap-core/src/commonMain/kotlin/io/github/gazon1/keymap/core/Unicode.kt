package io.github.gazon1.keymap.core

/**
 * Unicode rules shared by the key model and the textual notation.
 *
 * The core is plain Kotlin: the Unicode rules are implemented here without
 * platform APIs, so the same code runs on every supported target.
 */

internal const val MAX_UNICODE_CODE_POINT = 0x10FFFF
internal const val HIGH_SURROGATE_START = 0xD800
internal const val HIGH_SURROGATE_END = 0xDBFF
internal const val LOW_SURROGATE_START = 0xDC00
internal const val LOW_SURROGATE_END = 0xDFFF
internal const val SUPPLEMENTARY_CODE_POINT_OFFSET = 0x10000

internal val HIGH_SURROGATE_RANGE = HIGH_SURROGATE_START..HIGH_SURROGATE_END
internal val LOW_SURROGATE_RANGE = LOW_SURROGATE_START..LOW_SURROGATE_END
internal val SURROGATE_RANGE = HIGH_SURROGATE_START..LOW_SURROGATE_END

/**
 * Whether the code point is a Unicode scalar value.
 *
 * A Unicode scalar value is any code point of the Unicode range except the
 * surrogate code points, which are reserved for the UTF-16 encoding.
 *
 * @param codePoint code point to check.
 * @return whether the code point is a Unicode scalar value.
 */
internal fun isUnicodeScalarValue(codePoint: Int): Boolean =
    codePoint in 0..MAX_UNICODE_CODE_POINT && codePoint !in SURROGATE_RANGE

/**
 * Text of a Unicode scalar value.
 *
 * A supplementary character is encoded as a surrogate pair, so its text has
 * two UTF-16 code units.
 *
 * @param codePoint Unicode scalar value.
 * @return text of the code point.
 * @throws IllegalArgumentException when the code point is not a Unicode scalar value.
 */
internal fun codePointToString(codePoint: Int): String {
    require(isUnicodeScalarValue(codePoint)) { "Invalid Unicode code point $codePoint" }
    if (codePoint < SUPPLEMENTARY_CODE_POINT_OFFSET) {
        return charArrayOf(codePoint.toChar()).concatToString()
    }
    val offset = codePoint - SUPPLEMENTARY_CODE_POINT_OFFSET
    val high = HIGH_SURROGATE_START + (offset shr 10)
    val low = LOW_SURROGATE_START + (offset and 0x3FF)
    return charArrayOf(high.toChar(), low.toChar()).concatToString()
}

/**
 * Code point of this text when it is exactly one Unicode scalar value.
 *
 * A supplementary character is encoded as a surrogate pair, so its length in
 * UTF-16 code units is two.
 *
 * @return code point of the text, or null when the text is not exactly one
 *   Unicode scalar value.
 */
internal fun String.singleCodePoint(): Int? {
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
