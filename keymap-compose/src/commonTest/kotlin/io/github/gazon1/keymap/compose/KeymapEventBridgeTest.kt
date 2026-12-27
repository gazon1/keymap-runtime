package io.github.gazon1.keymap.compose

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.Binding
import io.github.gazon1.keymap.core.CancelReason
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.KeyId
import io.github.gazon1.keymap.core.KeyInput
import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeyStroke
import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapRuntime
import io.github.gazon1.keymap.core.PendingSequence
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopeDefinition
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.ValidationResult
import io.github.gazon1.keymap.core.parseKeySequence
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
    fun `should keep the timeout when the coroutine wakes up before the deadline`() =
        runTest {
            val runtime = RecordingRuntime()
            runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
            runtime.advanceTimeResult =
                KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            // The host clock runs at half the speed of the coroutine scheduler,
            // so the coroutine wakes up before the host clock reaches the
            // deadline.
            val hostClock = { testScheduler.currentTime / 2 }
            bridge.bind(onAction = { dispatched += it }, nowMillis = hostClock)

            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

            advanceTimeBy(500)
            runCurrent()

            dispatched shouldBe emptyList()
            runtime.pending shouldBe PendingSequence(
                sequence = SPACE_SEQUENCE,
                scopePath = PATH,
                scopeId = ScopeId("global"),
                deadlineMillis = 500L,
            )

            advanceUntilIdle()

            dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
            runtime.advancedAt shouldBe 500L
        }

    @Test
    fun `should keep the timeout when the host clock stands still on the first wake up`() =
        runTest {
            val runtime = RecordingRuntime()
            runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
            runtime.advanceTimeResult =
                KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            // The host clock does not move while the coroutine wakes up for
            // the first time, so the wake up happens without any progress of
            // the clock.
            val hostClock = { if (testScheduler.currentTime < 1_000L) 0L else 500L }
            bridge.bind(onAction = { dispatched += it }, nowMillis = hostClock)

            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

            advanceTimeBy(500)
            runCurrent()

            dispatched shouldBe emptyList()
            runtime.pending shouldBe PendingSequence(
                sequence = SPACE_SEQUENCE,
                scopePath = PATH,
                scopeId = ScopeId("global"),
                deadlineMillis = 500L,
            )

            advanceTimeBy(500)
            runCurrent()

            dispatched shouldContainExactly listOf(ActionId.of("leader.idle"))
            runtime.advancedAt shouldBe 500L
        }

    @Test
    fun `should not reschedule the timeout of a cancelled pending sequence`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult =
            KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        val hostClock = { testScheduler.currentTime / 2 }
        bridge.bind(onAction = { dispatched += it }, nowMillis = hostClock)

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        runtime.cancel()

        advanceUntilIdle()

        dispatched shouldBe emptyList()
        runtime.pending shouldBe null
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
    fun `should cancel the expired sequence of a previous context before the new event`() =
        runTest {
            val runtime = RecordingRuntime()
            runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            var now = 0L
            bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

            now = 500L
            runtime.advanceTimeResult =
                KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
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
            dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
            runtime.pending shouldBe null
            runtime.cancelCount shouldBe 1
        }

    @Test
    fun `should not dispatch the fallback of an abandoned sequence when the timeout wakes up`() =
        runTest {
            val runtime = RecordingRuntime()
            runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
            runtime.advanceTimeResult =
                KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            var now = 0L
            bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

            now = 500L
            runtime.processResult =
                KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
            bridge.handleKey(
                type = KeyEventType.KeyDown,
                key = Key.B,
                stroke = SPACE_STROKE,
                scopePath = PATH,
                context = ContextId("other"),
                scope = this,
            )

            advanceUntilIdle()

            dispatched shouldContainExactly listOf(ActionId.of("tasks.create"))
            // The runtime is asked for the time once per key event and never
            // by the timeout of the abandoned sequence: the job was cancelled
            // together with the sequence.
            runtime.advanceTimeCount shouldBe 2
        }

    @Test
    fun `should not dispatch the fallback of an expired sequence of a previous context`() =
        runTest {
            val runtime = DefaultKeymapRuntime(PENDING_CONFIG)
            val bridge = KeymapEventBridge(runtime)
            val dispatched = mutableListOf<ActionId>()
            var now = 0L
            bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

            bridge.handleKey(
                type = KeyEventType.KeyDown,
                key = Key.Spacebar,
                stroke = SPACE_STROKE,
                scopePath = PATH,
                context = CONTEXT,
                scope = this,
            )
            runtime.pending?.sequence shouldBe SPACE_SEQUENCE

            // The host switches to another context exactly at the deadline of
            // the pending sequence.
            now = 500L
            val claimed = bridge.handleKey(
                type = KeyEventType.KeyDown,
                key = Key.Enter,
                stroke = ENTER_STROKE,
                scopePath = PATH,
                context = ContextId("other"),
                scope = this,
            )

            claimed shouldBe true
            // The fallback of the abandoned sequence is never dispatched, and
            // the new event is processed in the new context.
            dispatched shouldContainExactly listOf(ActionId.of("tasks.edit"))
            runtime.pending shouldBe null

            advanceUntilIdle()

            // The cancelled timeout does not call the callback later.
            dispatched shouldContainExactly listOf(ActionId.of("tasks.edit"))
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

        // The timeout of a pending sequence stays alive while the sequence is
        // pending, so it is hosted by a scope that ends with the test.
        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, backgroundScope)

        now = 200L
        val claimed = bridge.handleKey(
            type = KeyEventType.KeyDown,
            key = Key.B,
            stroke = SPACE_STROKE,
            scopePath = PATH,
            context = CONTEXT,
            scope = backgroundScope,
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

    @Test
    fun `should cancel the pending sequence when the context changes`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.updateHostContext(ContextId("other"), PATH)

        now = 500L
        advanceUntilIdle()

        dispatched shouldBe emptyList()
        runtime.cancelCount shouldBe 1
        runtime.pending shouldBe null
    }

    @Test
    fun `should cancel the pending sequence when the scope path changes`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        bridge.bind(onAction = { dispatched += it }, nowMillis = { now })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.updateHostContext(CONTEXT, ScopePath(listOf(ScopeId("global"), ScopeId("child"))))

        now = 500L
        advanceUntilIdle()

        dispatched shouldBe emptyList()
        runtime.cancelCount shouldBe 1
        runtime.pending shouldBe null
    }

    @Test
    fun `should not cancel anything when the host state does not change`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })

        // The timeout of a pending sequence stays alive while the sequence is
        // pending, so it is hosted by a scope that ends with the test.
        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, backgroundScope)
        bridge.updateHostContext(CONTEXT, PATH)

        runtime.cancelCount shouldBe 0
        runtime.pending shouldBe PendingSequence(
            sequence = SPACE_SEQUENCE,
            scopePath = PATH,
            scopeId = ScopeId("global"),
            deadlineMillis = 500L,
        )
    }

    @Test
    fun `should not dispatch the outcome of a sequence whose host state changed`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Pending(SPACE_SEQUENCE, 500L)
        runtime.advanceTimeResult = KeymapResult.Resolved(ActionId.of("leader.idle"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        val dispatched = mutableListOf<ActionId>()
        var now = 0L
        var hostState = KeymapHostState(CONTEXT, PATH)
        bridge.bind(
            onAction = { dispatched += it },
            nowMillis = { now },
            currentHostState = { hostState },
        )

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        hostState = KeymapHostState(ContextId("other"), PATH)

        now = 500L
        advanceUntilIdle()

        dispatched shouldBe emptyList()
        runtime.cancelCount shouldBe 1
    }

    @Test
    fun `should accept a key again after the window lost the focus`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })
        bridge.updateWindowFocus(true)

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        val repeated = bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.updateWindowFocus(false)
        val afterFocusLoss =
            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        repeated shouldBe false
        afterFocusLoss shouldBe true
        runtime.processed.size shouldBe 2
    }

    @Test
    fun `should not reset the held keys when the window was never focused`() = runTest {
        val runtime = RecordingRuntime()
        runtime.processResult = KeymapResult.Resolved(ActionId.of("tasks.create"), SPACE_SEQUENCE)
        val bridge = KeymapEventBridge(runtime)
        bridge.bind(onAction = {}, nowMillis = { 0L })

        bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)
        bridge.updateWindowFocus(false)
        val repeated =
            bridge.handleKey(KeyEventType.KeyDown, Key.A, SPACE_STROKE, PATH, CONTEXT, this)

        repeated shouldBe false
        runtime.processed.size shouldBe 1
        runtime.cancelCount shouldBe 0
    }

    @Test
    fun `should not reuse the event identifiers after a detach`() = runTest {
        val runtime = DefaultKeymapRuntime(CONFIG)
        val first = KeymapEventBridge(runtime)
        first.bind(onAction = {}, nowMillis = { 0L })
        first.handleKey(KeyEventType.KeyDown, Key.A, A_STROKE, PATH, CONTEXT, this)
        first.detach()

        val second = KeymapEventBridge(runtime)
        second.bind(onAction = {}, nowMillis = { 0L })
        val claimed = second.handleKey(KeyEventType.KeyDown, Key.A, A_STROKE, PATH, CONTEXT, this)

        claimed shouldBe true
    }

    @Test
    fun `should not collide between two bridges of the same runtime`() = runTest {
        val runtime = DefaultKeymapRuntime(CONFIG)
        val first = KeymapEventBridge(runtime)
        first.bind(onAction = {}, nowMillis = { 0L })
        val second = KeymapEventBridge(runtime)
        second.bind(onAction = {}, nowMillis = { 0L })

        val firstClaimed = first.handleKey(KeyEventType.KeyDown, Key.A, A_STROKE, PATH, CONTEXT, this)
        val secondClaimed = second.handleKey(KeyEventType.KeyDown, Key.A, A_STROKE, PATH, CONTEXT, this)

        firstClaimed shouldBe true
        secondClaimed shouldBe true
    }

    private companion object {
        val SPACE_SEQUENCE: KeySequence = KeySequence(listOf(KeyStroke(KeyId.named("SPACE"))))
        val SPACE_STROKE: KeyStroke = SPACE_SEQUENCE.strokes.first()
        val ENTER_STROKE: KeyStroke = parseKeySequence("Enter").strokes.first()
        val A_STROKE: KeyStroke = parseKeySequence("A").strokes.first()
        val PATH: ScopePath = ScopePath(listOf(ScopeId("global")))
        val CONTEXT: ContextId = ContextId("global")
        val CONFIG: KeymapConfig = KeymapConfig(
            listOf(
                ScopeDefinition(
                    id = ScopeId("global"),
                    parentId = null,
                    bindings = listOf(Binding(parseKeySequence("A"), ActionId.of("tasks.create"))),
                ),
            ),
        )
        val PENDING_CONFIG: KeymapConfig = KeymapConfig(
            listOf(
                ScopeDefinition(
                    id = ScopeId("global"),
                    parentId = null,
                    bindings = listOf(
                        Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                        Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
                        Binding(parseKeySequence("Enter"), ActionId.of("tasks.edit")),
                    ),
                ),
            ),
            prefixTimeoutMillis = 500L,
        )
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
    var advanceTimeCount: Int = 0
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
        advanceTimeCount += 1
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
