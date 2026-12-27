package io.github.gazon1.keymap.compose

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.InputEventId
import io.github.gazon1.keymap.core.KeyId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.Modifier
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.dsl.keymap
import io.github.gazon1.keymap.core.parseKeySequence
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * Tests of the conversion of a Compose key event into a core stroke.
 *
 * The events are built with the key event factory of the desktop platform,
 * so the tests describe the events of a real platform: the code point of the
 * event is the character that the platform reports for the key.
 */
@OptIn(InternalComposeUiApi::class)
class KeyEventConversionTest {
    @Test
    fun `should resolve the binding of a plain character`() {
        resolve(
            bindings = listOf(parseKeySequence("k") to "tasks.create"),
            event = keyDown(Key.K, codePoint = 'k'.code),
        ) shouldBe KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("k"))
    }

    @Test
    fun `should resolve the binding of a chord with the control key`() {
        // The platforms report the chord as the control character 0x0B, and
        // some of them report the plain letter instead. Both events describe
        // the same chord and resolve the same binding.
        listOf(0x0B, 'k'.code).forEach { codePoint ->
            resolve(
                bindings = listOf(parseKeySequence("Ctrl+K") to "tasks.create"),
                event = keyDown(Key.K, codePoint = codePoint, isCtrlPressed = true),
            ) shouldBe KeymapResult.Resolved(
                ActionId.of("tasks.create"),
                parseKeySequence("Ctrl+K"),
            )
        }
    }

    @Test
    fun `should resolve the binding of a chord with the control and the shift key`() {
        resolve(
            bindings = listOf(parseKeySequence("Ctrl+Shift+K") to "tasks.createAll"),
            event = keyDown(Key.K, codePoint = 0x0B, isCtrlPressed = true, isShiftPressed = true),
        ) shouldBe KeymapResult.Resolved(
            ActionId.of("tasks.createAll"),
            parseKeySequence("Ctrl+Shift+K"),
        )
    }

    @Test
    fun `should resolve the binding of a shifted character`() {
        resolve(
            bindings = listOf(parseKeySequence("Shift+K") to "tasks.createAll"),
            event = keyDown(Key.K, codePoint = 'K'.code, isShiftPressed = true),
        ) shouldBe KeymapResult.Resolved(
            ActionId.of("tasks.createAll"),
            parseKeySequence("Shift+K"),
        )
    }

    @Test
    fun `should keep the character of a chord with the alt or the meta key`() {
        // The alt and the meta key do not change the character that the
        // layout produces, so the identity of the key stays the same.
        val altStroke = KeyStroke(KeyId.character('k'.code), setOf(Modifier.ALT))
        val metaStroke = KeyStroke(KeyId.character('k'.code), setOf(Modifier.META))

        resolve(
            bindings = listOf(KeySequence(listOf(altStroke)) to "tasks.create"),
            event = keyDown(Key.K, codePoint = 'k'.code, isAltPressed = true),
        ) shouldBe KeymapResult.Resolved(
            ActionId.of("tasks.create"),
            KeySequence(listOf(altStroke)),
        )

        resolve(
            bindings = listOf(KeySequence(listOf(metaStroke)) to "tasks.create"),
            event = keyDown(Key.K, codePoint = 'k'.code, isMetaPressed = true),
        ) shouldBe KeymapResult.Resolved(
            ActionId.of("tasks.create"),
            KeySequence(listOf(metaStroke)),
        )
    }

    @Test
    fun `should resolve the binding of a named key`() {
        // The platforms report the named keys as a control character or as a
        // space character, so the identity of the key must not be taken from
        // the reported character.
        resolve(
            bindings = listOf(parseKeySequence("Enter") to "tasks.edit"),
            event = keyDown(Key.Enter, codePoint = '\n'.code),
        ) shouldBe KeymapResult.Resolved(ActionId.of("tasks.edit"), parseKeySequence("Enter"))

        resolve(
            bindings = listOf(parseKeySequence("Space") to "help.open"),
            event = keyDown(Key.Spacebar, codePoint = ' '.code),
        ) shouldBe KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))

        resolve(
            bindings = listOf(parseKeySequence("Escape") to "dialog.close"),
            event = keyDown(Key.Escape, codePoint = 0x1B),
        ) shouldBe KeymapResult.Resolved(ActionId.of("dialog.close"), parseKeySequence("Escape"))

        resolve(
            bindings = listOf(parseKeySequence("ArrowUp") to "list.up"),
            event = keyDown(Key.DirectionUp, codePoint = 0),
        ) shouldBe KeymapResult.Resolved(ActionId.of("list.up"), parseKeySequence("ArrowUp"))
    }

    @Test
    fun `should resolve the binding of a supplementary character`() {
        val stroke = KeyStroke(KeyId.character(0x1F600))
        resolve(
            bindings = listOf(KeySequence(listOf(stroke)) to "emoji.pick"),
            event = keyDown(Key.A, codePoint = 0x1F600),
        ) shouldBe KeymapResult.Resolved(ActionId.of("emoji.pick"), KeySequence(listOf(stroke)))
    }

    @Test
    fun `should not submit an event without a character`() {
        keyDown(Key.A, codePoint = 0).toKeyStroke() shouldBe null
    }

    private fun keyDown(
        key: Key,
        codePoint: Int,
        isCtrlPressed: Boolean = false,
        isAltPressed: Boolean = false,
        isShiftPressed: Boolean = false,
        isMetaPressed: Boolean = false,
    ): KeyEvent = KeyEvent(
        key = key,
        type = KeyEventType.KeyDown,
        codePoint = codePoint,
        isCtrlPressed = isCtrlPressed,
        isAltPressed = isAltPressed,
        isShiftPressed = isShiftPressed,
        isMetaPressed = isMetaPressed,
    )

    private fun resolve(
        bindings: List<Pair<KeySequence, String>>,
        event: KeyEvent,
    ): KeymapResult {
        val config = keymap {
            scope("global") {
                bindings.forEach { (sequence, action) -> bind(sequence, action) }
            }
        }
        val runtime = DefaultKeymapRuntime(config)
        val stroke = event.toKeyStroke() ?: return KeymapResult.Unmatched
        return runtime.process(
            input = KeyInput(eventId = InputEventId(1L), stroke = stroke),
            scopePath = ScopePath(listOf(ScopeId("global"))),
            context = ContextId("test"),
            nowMillis = 0L,
        )
    }
}
