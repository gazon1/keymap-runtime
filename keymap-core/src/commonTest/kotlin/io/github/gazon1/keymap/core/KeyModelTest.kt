package io.github.gazon1.keymap.core

import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertFailsWith

class KeyModelTest {
    @Test
    fun `should normalize named keys and their aliases`() {
        KeyId.named("RETURN") shouldBe KeyId.named("enter")
        KeyId.named("arrowleft") shouldBe KeyId.named("ARROW_LEFT")
        assertFailsWith<IllegalArgumentException> { KeyId.named("Nonsense") }
    }

    @Test
    fun `should keep the case of character keys`() {
        KeyId.character('k'.code) shouldBe KeyId.character('k'.code)
        (KeyId.character('k'.code) == KeyId.character('K'.code)) shouldBe false
        assertFailsWith<IllegalArgumentException> { KeyId.character(0xD800) }
        assertFailsWith<IllegalArgumentException> { KeyId.character(0x110000) }
    }

    @Test
    fun `should ignore the order of modifiers`() {
        val stroke = KeyStroke(KeyId.character('k'.code), setOf(Modifier.CTRL, Modifier.SHIFT))
        stroke shouldBe KeyStroke(KeyId.character('k'.code), setOf(Modifier.SHIFT, Modifier.CTRL))
    }

    @Test
    fun `should reject empty sequences`() {
        assertFailsWith<IllegalArgumentException> { KeySequence(emptyList()) }
    }

    @Test
    fun `should parse and render the compact notation`() {
        parseKeySequence("Ctrl+Shift+K") shouldBe KeySequence(
            listOf(KeyStroke(KeyId.character('K'.code), setOf(Modifier.CTRL, Modifier.SHIFT))),
        )
        parseKeySequence("Space t c") shouldBe KeySequence(
            listOf(
                KeyStroke(KeyId.named("SPACE")),
                KeyStroke(KeyId.character('t'.code)),
                KeyStroke(KeyId.character('c'.code)),
            ),
        )
        parseKeySequence("Ctrl+K").toNotation() shouldBe "Ctrl+K"
        parseKeySequence("Space t c").toNotation() shouldBe "Space t c"
        parseKeySequence("enter").toNotation() shouldBe "Enter"
    }

    @Test
    fun `should reject malformed notation`() {
        assertFailsWith<IllegalArgumentException> { parseKeySequence("") }
        assertFailsWith<IllegalArgumentException> { parseKeySequence("Hyper+K") }
    }

    @Test
    fun `should parse a supplementary unicode character key`() {
        parseKeySequence("😀") shouldBe KeySequence(
            listOf(KeyStroke(KeyId.character(0x1F600))),
        )
    }

    @Test
    fun `should accept the boundaries of the unicode scalar value range`() {
        KeyId.character(0x0000).value shouldBe "\u0000"
        KeyId.character(0xFFFF).value shouldBe "\uFFFF"
        KeyId.character(0xD7FF).value shouldBe "\uD7FF"
        KeyId.character(0xE000).value shouldBe "\uE000"
        KeyId.character(0x10000).value shouldBe "\uD800\uDC00"
        KeyId.character(0x10FFFF).value shouldBe "\uDBFF\uDFFF"
    }

    @Test
    fun `should reject code points that are not unicode scalar values`() {
        listOf(-1, -0x10000, 0xD800, 0xDBFF, 0xDC00, 0xDFFF, 0x110000).forEach { codePoint ->
            assertFailsWith<IllegalArgumentException> { KeyId.character(codePoint) }
        }
    }

    @Test
    fun `should round trip a character key through its notation`() {
        listOf(0x0000, 0x0041, 0x00E9, 0xFFFF, 0x10000, 0x1F600, 0x10FFFF).forEach { codePoint ->
            val key = KeyId.character(codePoint)

            val notation = KeySequence(listOf(KeyStroke(key))).toNotation()
            val parsed = parseKeySequence(notation)

            parsed shouldBe KeySequence(listOf(KeyStroke(key)))
        }
    }

    @Test
    fun `should reject malformed modifier separators`() {
        assertFailsWith<IllegalArgumentException> { parseKeySequence("Ctrl++K") }
        assertFailsWith<IllegalArgumentException> { parseKeySequence("+K") }
        assertFailsWith<IllegalArgumentException> { parseKeySequence("Ctrl+") }
        assertFailsWith<IllegalArgumentException> { parseKeySequence("K+") }
    }

    @Test
    fun `should reject modifier keys as stroke keys`() {
        assertFailsWith<IllegalArgumentException> { KeyId.named("CONTROL") }
        assertFailsWith<IllegalArgumentException> { KeyId.named("Shift") }
    }

    @Test
    fun `should compare sequences structurally`() {
        parseKeySequence("Space t c") shouldBe
            KeySequence(
                listOf(
                    KeyStroke(KeyId.named("SPACE")),
                    KeyStroke(KeyId.character('t'.code)),
                    KeyStroke(KeyId.character('c'.code)),
                ),
            )
        (parseKeySequence("Space t c") == parseKeySequence("Space t d")) shouldBe false
    }
}
