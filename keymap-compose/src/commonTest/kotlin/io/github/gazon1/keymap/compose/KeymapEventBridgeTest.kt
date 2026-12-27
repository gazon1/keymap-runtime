package io.github.gazon1.keymap.compose

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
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
import io.github.gazon1.keymap.core.Modifier as KeyModifier
import io.github.gazon1.keymap.core.PendingSequence
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.ValidationResult
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class KeymapEventBridgeTest {
    private val scopePath = ScopePath(listOf(io.github.gazon1.keymap.core.ScopeId("global")))
    private val context = ContextId("global")

    @Test
    fun `should dispatch a resolved action and claim the event`() {
        val bridge = KeymapEventBridge(FakeRuntime())
        val dispatched = mutableListOf<ActionId>()

        val claimed =
            bridge.dispatch(
                result = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE),
                onAction = { dispatched += it },
                nowMillis = { 0L },
                scope = CoroutineScope(Dispatchers.Unconfined),
            )

        claimed shouldBe true
        dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
    }

    @Test
    fun `should dispatch a fallback action without claiming the event`() {
        val bridge = KeymapEventBridge(FakeRuntime())
        val dispatched = mutableListOf<ActionId>()

        val claimed =
            bridge.dispatch(
                result =
                    KeymapResult.Cancelled(
                        reason = CancelReason.INVALID_CONTINUATION,
                        fallbackActionId = ActionId.of("help.open"),
                    ),
                onAction = { dispatched += it },
                nowMillis = { 0L },
                scope = CoroutineScope(Dispatchers.Unconfined),
            )

        claimed shouldBe false
        dispatched shouldContainExactly listOf(ActionId.of("help.open"))
    }

    @Test
    fun `should not dispatch anything for an unmatched event`() {
        val bridge = KeymapEventBridge(FakeRuntime())
        val dispatched = mutableListOf<ActionId>()

        val claimed =
            bridge.dispatch(
                result = KeymapResult.Unmatched,
                onAction = { dispatched += it },
                nowMillis = { 0L },
                scope = CoroutineScope(Dispatchers.Unconfined),
            )

        claimed shouldBe false
        dispatched shouldBe emptyList()
    }

    @Test
    fun `should resolve a pending sequence when the host clock passes the deadline`() =
        runTest {
            val runtime =
                FakeRuntime(
                    advanceTimeResult =
                        KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE),
                )
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            var now = 1_000L

            val claimed =
                bridge.dispatch(
                    result = KeymapResult.Pending(sequence = SPACE_SEQUENCE, deadlineMillis = 1_500L),
                    onAction = { dispatched += it },
                    nowMillis = { now },
                    scope = this,
                )

            claimed shouldBe true
            dispatched shouldBe emptyList()

            now = 1_500L
            delay(1_000L)

            dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
            runtime.advancedAt shouldBe 1_500L
        }

    @Test
    fun `should submit an initial key down to the runtime`() {
        val runtime = FakeRuntime()
        val bridge = KeymapEventBridge(runtime)

        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 100L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        runtime.submitted.single().isRepeat shouldBe false
        runtime.submitted.single().stroke shouldBe KeyStroke(KeyId.character('a'.code), emptySet())
    }

    @Test
    fun `should submit an auto repeat as a repeat`() {
        val runtime = FakeRuntime()
        val bridge = KeymapEventBridge(runtime)

        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 100L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 200L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        runtime.submitted.map { it.isRepeat } shouldContainExactly listOf(false, true)
    }

    @Test
    fun `should not submit a key up to the runtime`() {
        val runtime = FakeRuntime()
        val bridge = KeymapEventBridge(runtime)

        bridge.handle(
            event =
                KeymapInputEvent(
                    key = Key.A,
                    codePoint = 'a'.code,
                    modifiers = emptySet(),
                    type = KeyEventType.KeyUp,
                ),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 100L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        runtime.submitted shouldBe emptyList()
    }

    @Test
    fun `should treat a key down after a key up as an initial press`() {
        val runtime = FakeRuntime()
        val bridge = KeymapEventBridge(runtime)

        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 100L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        bridge.handle(
            event =
                KeymapInputEvent(
                    key = Key.A,
                    codePoint = 'a'.code,
                    modifiers = emptySet(),
                    type = KeyEventType.KeyUp,
                ),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 150L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 200L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        runtime.submitted.map { it.isRepeat } shouldContainExactly listOf(false, false)
    }

    @Test
    fun `should reset the pressed keys when the context changes`() {
        val runtime = FakeRuntime()
        val bridge = KeymapEventBridge(runtime)

        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = {},
            nowMillis = { 100L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = ContextId("other"),
            onAction = {},
            nowMillis = { 200L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        runtime.submitted.map { it.isRepeat } shouldContainExactly listOf(false, false)
    }

    @Test
    fun `should cancel the pending sequence when the bridge is detached`() {
        val runtime = FakeRuntime()
        val bridge = KeymapEventBridge(runtime)

        bridge.detach()

        runtime.cancelled shouldBe true
    }

    @Test
    fun `should cancel the pending sequence when the bridge is detached again after a reuse`() =
        runTest {
            val runtime =
                FakeRuntime(
                    advanceTimeResult =
                        KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE),
                    processResult = KeymapResult.Pending(SPACE_SEQUENCE, deadlineMillis = 1_500L),
                )
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()

            // The cleanup of an attachment that is replaced by a new one.
            bridge.detach()

            runtime.cancelCount shouldBe 1

            // The same bridge handles the events of the new attachment and
            // starts a pending sequence again.
            bridge.handle(
                event = keyDown(Key.A, 'a'.code),
                scopePath = scopePath,
                context = context,
                onAction = { dispatched += it },
                nowMillis = { 100L },
                scope = this,
            )

            runtime.submitted.size shouldBe 1
            runtime.pending shouldNotBe null

            // The final cleanup of the modifier, which leaves the composition.
            bridge.detach()

            runtime.cancelCount shouldBe 2
            runtime.pending shouldBe null

            // The timeout of the pending sequence must not survive the
            // cleanup: the virtual time passes the deadline of the sequence.
            testScheduler.advanceUntilIdle()

            runtime.advanceTimeCount shouldBe 1
            dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
        }

    @Test
    fun `should resolve an expired sequence before the next event`() {
        val runtime =
            FakeRuntime(
                advanceTimeResult =
                    KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE),
            )
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()

        bridge.handle(
            event = keyDown(Key.A, 'a'.code),
            scopePath = scopePath,
            context = context,
            onAction = { dispatched += it },
            nowMillis = { 100L },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        runtime.advancedAt shouldBe 100L
        dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
    }

    @Test
    fun `should translate a character key with its modifiers`() {
        translateKeyEvent(
            keyDown(Key.K, 'k'.code, setOf(KeyModifier.CTRL, KeyModifier.SHIFT)),
        ) shouldBe KeyStroke(KeyId.character('k'.code), setOf(KeyModifier.CTRL, KeyModifier.SHIFT))
    }

    @Test
    fun `should normalize the platform command modifier to meta`() {
        translateKeyEvent(
            keyDown(Key.K, 'k'.code, setOf(KeyModifier.META)),
        ) shouldBe KeyStroke(KeyId.character('k'.code), setOf(KeyModifier.META))
    }

    @Test
    fun `should translate a named key`() {
        translateKeyEvent(keyDown(Key.Enter, 0)) shouldBe KeyStroke(KeyId.named("ENTER"), emptySet())
    }

    @Test
    fun `should not translate a modifier only gesture`() {
        translateKeyEvent(keyDown(Key.CtrlLeft, 0)) shouldBe null
    }

    private fun keyDown(
        key: Key,
        codePoint: Int,
        modifiers: Set<KeyModifier> = emptySet(),
    ): KeymapInputEvent =
        KeymapInputEvent(
            key = key,
            codePoint = codePoint,
            modifiers = modifiers,
            type = KeyEventType.KeyDown,
        )

    private companion object {
        val SPACE_SEQUENCE: KeySequence = KeySequence(listOf(KeyStroke(KeyId.named("SPACE"))))
    }
}

private class FakeRuntime(
    private val advanceTimeResult: KeymapResult = KeymapResult.Unmatched,
    private val processResult: KeymapResult = KeymapResult.Unmatched,
) : KeymapRuntime {
    var advancedAt: Long? = null
    var advanceTimeCount: Int = 0
    var cancelled: Boolean = false
    var cancelCount: Int = 0
    val submitted = mutableListOf<KeyInput>()

    override val configVersion: Long = 1L
    override val activeConfig: KeymapConfig = KeymapConfig(emptyList(), 500L)
    private var pendingSequence: PendingSequence? = null

    override val pending: PendingSequence? get() = pendingSequence

    override fun process(
        input: KeyInput,
        scopePath: ScopePath,
        context: ContextId,
        nowMillis: Long,
    ): KeymapResult {
        submitted += input
        if (processResult is KeymapResult.Pending) {
            pendingSequence =
                PendingSequence(
                    sequence = processResult.sequence,
                    scopePath = scopePath,
                    scopeId = scopePath.leaf,
                    deadlineMillis = processResult.deadlineMillis,
                )
        }
        return processResult
    }

    override fun advanceTime(nowMillis: Long): KeymapResult {
        advancedAt = nowMillis
        advanceTimeCount += 1
        return advanceTimeResult
    }

    override fun cancel(): KeymapResult {
        cancelled = true
        cancelCount += 1
        if (pendingSequence == null) {
            return KeymapResult.Unmatched
        }
        pendingSequence = null
        return KeymapResult.Cancelled(CancelReason.HOST_REQUEST)
    }

    override fun replaceConfig(config: KeymapConfig): ValidationResult = ValidationResult(emptyList())

    override fun continuationCandidates(): List<KeySequence> = emptyList()
}
