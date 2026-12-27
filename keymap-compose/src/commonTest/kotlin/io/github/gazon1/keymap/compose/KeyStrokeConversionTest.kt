package io.github.gazon1.keymap.compose

import androidx.compose.ui.input.key.Key
import io.github.gazon1.keymap.core.KeyId
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeyStrokeConversionTest {
    @Test
    fun `should identify a character key by the character that the layout produces`() {
        logicalKeyId(Key.A, 'k'.code, ctrlPressed = false) shouldBe KeyId.character('k'.code)
        logicalKeyId(Key.A, 'K'.code, ctrlPressed = false) shouldBe KeyId.character('K'.code)
        logicalKeyId(Key.A, 0x1F600, ctrlPressed = false) shouldBe KeyId.character(0x1F600)
    }

    @Test
    fun `should restore the letter that the control modifier encoded`() {
        // The platforms report the chord Ctrl+K as the control character 0x0B.
        logicalKeyId(Key.K, 0x0B, ctrlPressed = true) shouldBe KeyId.character('K'.code)
        logicalKeyId(Key.A, 0x01, ctrlPressed = true) shouldBe KeyId.character('A'.code)
        logicalKeyId(Key.Z, 0x1A, ctrlPressed = true) shouldBe KeyId.character('Z'.code)
    }

    @Test
    fun `should normalize the letter of a chord that the platform reports unchanged`() {
        logicalKeyId(Key.K, 'k'.code, ctrlPressed = true) shouldBe KeyId.character('K'.code)
    }

    @Test
    fun `should keep the identity of a named key`() {
        logicalKeyId(Key.Enter, '\n'.code, ctrlPressed = false) shouldBe KeyId.named("ENTER")
        logicalKeyId(Key.Spacebar, ' '.code, ctrlPressed = false) shouldBe KeyId.named("SPACE")
        logicalKeyId(Key.Escape, 0x1B, ctrlPressed = false) shouldBe KeyId.named("ESCAPE")
        logicalKeyId(Key.DirectionUp, 0, ctrlPressed = false) shouldBe KeyId.named("ARROW_UP")
    }

    @Test
    fun `should not turn a key without a character into an arbitrary symbol`() {
        logicalKeyId(Key.A, 0, ctrlPressed = false) shouldBe null
        logicalKeyId(Key.A, 0x01, ctrlPressed = false) shouldBe null
        logicalKeyId(Key.A, 0x1B, ctrlPressed = false) shouldBe null
        logicalKeyId(Key.A, 0x7F, ctrlPressed = false) shouldBe null
        logicalKeyId(Key.A, 0xD800, ctrlPressed = false) shouldBe null
        logicalKeyId(Key.A, 0x110000, ctrlPressed = false) shouldBe null
    }
}
