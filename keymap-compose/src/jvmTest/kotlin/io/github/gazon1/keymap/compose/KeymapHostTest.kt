package io.github.gazon1.keymap.compose

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.dsl.keymap
import io.github.gazon1.keymap.core.parseKeySequence
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test

/**
 * Tests of the host that answers the key events of a window.
 *
 * The host is the entry point for a window that reads every key: the events
 * of such a window do not come from the focus chain, and the host owns the
 * state that the modifier owns for a subtree.
 */
@OptIn(InternalComposeUiApi::class)
class KeymapHostTest {
    @Test
    fun `should dispatch the action of a resolved binding and claim the event`() {
        val host = host()
        val dispatched = mutableListOf<ActionId>()
        host.onAction { dispatched += it }

        val claimed = host.handle(
            event = keyDown(Key.K, codePoint = 'k'.code, isCtrlPressed = true),
            scopePath = GLOBAL_PATH,
            context = ContextId("test"),
        )

        claimed shouldBe true
        dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
    }

    @Test
    fun `should not claim an event that no binding matches`() {
        val host = host()
        val dispatched = mutableListOf<ActionId>()
        host.onAction { dispatched += it }

        val claimed = host.handle(
            event = keyDown(Key.J, codePoint = 'j'.code, isCtrlPressed = true),
            scopePath = GLOBAL_PATH,
            context = ContextId("test"),
        )

        claimed shouldBe false
        dispatched shouldBe emptyList()
    }

    @Test
    fun `should not claim the repeated press of a key that is held down`() {
        val host = host()
        val dispatched = mutableListOf<ActionId>()
        host.onAction { dispatched += it }

        host.handle(
            event = keyDown(Key.K, codePoint = 'k'.code, isCtrlPressed = true),
            scopePath = GLOBAL_PATH,
            context = ContextId("test"),
        )
        val repeated = host.handle(
            event = keyDown(Key.K, codePoint = 'k'.code, isCtrlPressed = true),
            scopePath = GLOBAL_PATH,
            context = ContextId("test"),
        )

        repeated shouldBe false
        dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
    }

    @Test
    fun `should not answer an event after the host detached`() {
        val host = host()
        val dispatched = mutableListOf<ActionId>()
        host.onAction { dispatched += it }
        host.detach()

        val claimed = host.handle(
            event = keyDown(Key.K, codePoint = 'k'.code, isCtrlPressed = true),
            scopePath = GLOBAL_PATH,
            context = ContextId("test"),
        )

        claimed shouldBe false
        dispatched shouldBe emptyList()
    }

    private fun host(): KeymapHost {
        val config = keymap {
            scope("global") {
                bind(parseKeySequence("Ctrl+K"), action = "tasks.create")
            }
        }
        return KeymapHost(
            runtime = DefaultKeymapRuntime(config),
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowMillis = { 0L },
        )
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

    private companion object {
        private val GLOBAL_PATH = ScopePath(listOf(ScopeId("global")))
    }
}
