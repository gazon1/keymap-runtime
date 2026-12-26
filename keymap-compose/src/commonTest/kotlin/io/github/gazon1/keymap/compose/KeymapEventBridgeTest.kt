package io.github.gazon1.keymap.compose

import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.CancelReason
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.InputEventId
import io.github.gazon1.keymap.core.KeyId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.PendingSequence
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.ValidationResult
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test

class KeymapEventBridgeTest {
    @Test
    fun `should dispatch a resolved action and claim the event`() {
        val bridge = KeymapEventBridge(FakeRuntime())
        val dispatched = mutableListOf<ActionId>()

        val claimed = bridge.dispatch(
            result = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE),
            onAction = { dispatched += it },
            nowMillis = 0L,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        claimed shouldBe true
        dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
    }

    @Test
    fun `should dispatch a fallback action without claiming the event`() {
        val bridge = KeymapEventBridge(FakeRuntime())
        val dispatched = mutableListOf<ActionId>()

        val claimed = bridge.dispatch(
            result =
                KeymapResult.Cancelled(
                    reason = CancelReason.INVALID_CONTINUATION,
                    fallbackActionId = ActionId.of("help.open"),
                ),
            onAction = { dispatched += it },
            nowMillis = 0L,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        claimed shouldBe false
        dispatched shouldContainExactly listOf(ActionId.of("help.open"))
    }

    @Test
    fun `should not dispatch anything for an unmatched event`() {
        val bridge = KeymapEventBridge(FakeRuntime())
        val dispatched = mutableListOf<ActionId>()

        val claimed = bridge.dispatch(
            result = KeymapResult.Unmatched,
            onAction = { dispatched += it },
            nowMillis = 0L,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        claimed shouldBe false
        dispatched shouldBe emptyList()
    }

    private companion object {
        val SPACE_SEQUENCE: KeySequence = KeySequence(listOf(KeyStroke(KeyId.named("SPACE"))))
    }
}

private class FakeRuntime : KeymapRuntime {
    override val configVersion: Long = 1L
    override val activeConfig: KeymapConfig = KeymapConfig(emptyList(), 500L)
    override val pending: PendingSequence? = null

    override fun process(
        input: KeyInput,
        scopePath: ScopePath,
        context: ContextId,
        nowMillis: Long,
    ): KeymapResult = KeymapResult.Unmatched

    override fun advanceTime(nowMillis: Long): KeymapResult = KeymapResult.Unmatched

    override fun cancel(): KeymapResult = KeymapResult.Unmatched

    override fun replaceConfig(config: KeymapConfig): ValidationResult = ValidationResult(emptyList())

    override fun continuationCandidates(): List<KeySequence> = emptyList()
}
