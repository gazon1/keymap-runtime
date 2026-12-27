package io.github.gazon1.keymap.compose

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.CancelReason
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.KeyId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.PendingSequence
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.ValidationResult
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeymapEventBridgeTest {
    @Test
    fun `should dispatch a resolved action and claim the event`() {
        val bridge = KeymapEventBridge(RecordingRuntime())
        val dispatched = mutableListOf<ActionId>()
        bridge.bind(onAction = { dispatched += it }, nowMillis = { 0L })

        val claimed = bridge.dispatch(
            result = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE),
            scope = UnconfinedScope,
        )

        claimed shouldBe true
        dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
    }

    @Test
    fun `should dispatch a fallback action without claiming the event`() {
        val bridge = KeymapEventBridge(RecordingRuntime())
        val dispatched = mutableListOf<ActionId>()
        bridge.bind(onAction = { dispatched += it }, nowMillis = { 0L })

        val claimed = bridge.dispatch(
            result =
                KeymapResult.Cancelled(
                    reason = CancelReason.INVALID_CONTINUATION,
                    fallbackActionId = ActionId.of("help.open"),
                ),
            scope = UnconfinedScope,
        )

        claimed shouldBe false
        dispatched shouldContainExactly listOf(ActionId.of("help.open"))
    }

    @Test
    fun `should not dispatch anything for an unmatched event`() {
        val bridge = KeymapEventBridge(RecordingRuntime())
        val dispatched = mutableListOf<ActionId>()
        bridge.bind(onAction = { dispatched += it }, nowMillis = { 0L })

        val claimed = bridge.dispatch(
            result = KeymapResult.Unmatched,
            scope = UnconfinedScope,
        )

        claimed shouldBe false
        dispatched shouldBe emptyList()
    }

    @Test
    fun `should resolve a pending sequence when the host clock passes the deadline`() =
        runTest {
            val runtime = RecordingRuntime()
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            var now = 1_000L
            bridge.bind(onAction = { dispatched += it }, nowMillis = { now })
            runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 1_500L)

            val claimed = bridge.handleKey(
                type = KeyEventType.KeyDown,
                key = Key.A,
                stroke = SPACE_STROKE,
                scopePath = PATH,
                context = CONTEXT,
                scope = this,
            )

            claimed shouldBe true
            dispatched shouldBe emptyList()

            now = 1_500L
            runtime.advanceTimeResult =
                KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
            advanceUntilIdle()

            dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
            runtime.advancedAt shouldBe 1_500L
        }

    @Test
    fun `should forward the first key down to the runtime`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        bridge.bind(onAction = { dispatched += it }, nowMillis = { 0L })

        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.A,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = CONTEXT,
            scope = this,
        )

        claimed shouldBe true
        runtime.processed.map { it.stroke } shouldContainExactly listOf(SPACE_STROKE)
        dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
    }

    @Test
    fun `should ignore an auto repeat of a held key`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        val claimed = bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        claimed shouldBe false
        runtime.processed.size shouldBe 1
    }

    @Test
    fun `should never submit a key up to the runtime`() = runTest {
        val runtime = RecordingRuntime()
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })

        val claimed = bridge.handleKey(KeyEventType.KeyUp, Key.A, null, PATH, CONTEXT, this)

        claimed shouldBe false
        runtime.processed shouldBe emptyList()
    }

    @Test
    fun `should forward a key that is pressed again after the key up`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.handleKey(KeyEventType.KeyUp, Key.A, null, PATH, CONTEXT, this)
        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        runtime.processed.size shouldBe 2
    }

    @Test
    fun `should keep the pending timeout when a key is repeated`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        now = 500L
        advanceUntilIdle()

        dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
    }

    @Test
    fun `should dispatch the fallback of an expired sequence before the new event`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        now = 500L
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.B,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = CONTEXT,
            scope = this,
        )

        claimed shouldBe true
        dispatched shouldContainExactly
            listOf(ActionId.of("leader.idle"), ActionId.of("tasks.create"))
    }

    @Test
    fun `should keep the new event unclaimed when the expired sequence has no fallback`() =
        runTest {
            val runtime = RecordingRuntime()
            runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            var now = 0L
            bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

            now = 500L
            runtime.processResult = KeymapResult.Unmatched
            runtime.advanceTimeResult =
                KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)
            val claimed = bridge.handleKey(
                type = KeyEventType.KeyDown,
                key = Key.B,
                stroke = SPACE_STROKE,
                scopePath = PATH,
                context = CONTEXT,
                scope = this,
            )

            claimed shouldBe false
            dispatched shouldBe emptyList()
        }

    @Test
    fun `should resolve the expired sequence before an event with a new context`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        now = 500L
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        runtime.processResult =
            KeymapResult.ContextChanged(
                cancellation = KeymapResult.Cancelled(CancelReason.CONTEXT_CHANGED),
                current = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE),
            )
        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.B,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = ContextId("other"),
            scope = this,
        )

        claimed shouldBe true
        dispatched shouldContainExactly
            listOf(ActionId.of("leader.idle"), ActionId.of("tasks.create"))
    }

    @Test
    fun `should call the current callback when a pending sequence times out`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val stale = mutableListOf<ActionId>()
        val current = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { stale += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.bind(onAction = { current += it }, nowMillis = { now })

        now = 500L
        advanceUntilIdle()

        stale shouldBe emptyList()
        current shouldContainExactly listOf(ActionId.of("leader.idle"))
    }

    @Test
    fun `should use the current clock when a pending sequence times out`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        var now = 0L
        bridge.bind(onAction = {}, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        now = 500L
        bridge.bind(onAction = {}, nowMillis = { now })

        advanceUntilIdle()

        runtime.advancedAt shouldBe 500L
    }

    @Test
    fun `should cancel the pending timeout and the pending sequence on detach`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        bridge.bind(onAction = { dispatched += it }, nowMillis = { 0L })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.detach()
        bridge.detach()
        advanceUntilIdle()

        dispatched shouldBe emptyList()
        runtime.cancelCount shouldBe 1
    }

    @Test
    fun `should ignore the events that arrive after the detach`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        bridge.bind(onAction = { dispatched += it }, nowMillis = { 0L })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.detach()
        val claimed = bridge.handleKey(KeyEventType.KeyDown, Key.B, SPACE_STROKE, PATH, CONTEXT, this)
        advanceUntilIdle()

        claimed shouldBe false
        dispatched shouldBe emptyList()
        runtime.processed.size shouldBe 1
    }

    @Test
    fun `should forget the pressed keys when the context changes`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.A,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = ContextId("other"),
            scope = this,
        )

        claimed shouldBe true
        runtime.processed.size shouldBe 2
    }

    @Test
    fun `should keep the pending sequence when the event arrives before the deadline`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        now = 200L
        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.B,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = CONTEXT,
            scope = this,
        )

        claimed shouldBe true
        dispatched shouldBe emptyList()
        runtime.advancedAt shouldBe 200L
        runtime.pending shouldBe PendingSequence(
            sequence = SPACE_SEQUENCE,
            scopePath = PATH,
            scopeId = ScopeId("global"),
            deadlineMillis = 500L,
        )
    }

    @Test
    fun `should resolve the expired sequence when the event arrives after the deadline`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        now = 600L
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.B,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = CONTEXT,
            scope = this,
        )

        claimed shouldBe true
        dispatched shouldContainExactly listOf(ActionId.of("leader.idle"), ActionId.of("tasks.create"))
        runtime.advancedAt shouldBe 600L
    }

    private companion object {
        val SPACE_SEQUENCE: KeySequence = KeySequence(listOf(KeyStroke(KeyId.named("SPACE"))))
        val SPACE_STROKE: KeyStroke = SPACE_SEQUENCE.strokes.first()
        val PATH: ScopePath = ScopePath(listOf(ScopeId("global")))
        val CONTEXT: ContextId = ContextId("global")
    }
}

private val UnconfinedScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)

/**
 * Runtime that records the submitted events and models a pending sequence.
 */
private class RecordingRuntime : KeymapRuntime {
    var processResult: KeymapResult = KeymapResult.Unmatched
    var advanceTimeResult: KeymapResult = KeymapResult.Unmatched
    val processed: MutableList<KeyInput> = mutableListOf()
    var advancedAt: Long? = null
    var cancelCount: Int = 0

    private var pendingSequence: PendingSequence? = null

    override val configVersion: Long = 1L
    override val activeConfig: KeymapConfig = KeymapConfig(emptyList(), 500L)
    override val pending: PendingSequence? get() = pendingSequence

    override fun process(
        input: KeyInput,
        scopePath: ScopePath,
        context: ContextId,
        nowMillis: Long,
    ): KeymapResult {
        processed += input
        val result = processResult
        pendingSequence =
            if (result is KeymapResult.Pending) {
                PendingSequence(
                    sequence = result.sequence,
                    scopePath = scopePath,
                    scopeId = ScopeId("global"),
                    deadlineMillis = result.deadlineMillis,
                )
            } else {
                null
            }
        return result
    }

    override fun advanceTime(nowMillis: Long): KeymapResult {
        advancedAt = nowMillis
        val pending = pendingSequence ?: return KeymapResult.Unmatched
        if (nowMillis < pending.deadlineMillis) {
            return KeymapResult.Unmatched
        }
        pendingSequence = null
        return advanceTimeResult
    }

    override fun cancel(): KeymapResult {
        cancelCount += 1
        pendingSequence = null
        return KeymapResult.Unmatched
    }

    override fun replaceConfig(config: KeymapConfig): ValidationResult = ValidationResult(emptyList())

    override fun continuationCandidates(): List<KeySequence> = emptyList()
}
