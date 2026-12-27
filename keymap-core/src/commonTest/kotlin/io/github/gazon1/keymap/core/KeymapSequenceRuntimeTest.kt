package io.github.gazon1.keymap.core

import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeymapSequenceRuntimeTest {
    private val global = ScopeDefinition(
        id = ScopeId("global"),
        parentId = null,
        bindings =
            listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t"), ActionId.of("help.search")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
    )
    private val child = ScopeDefinition(
        id = ScopeId("task-list"),
        parentId = ScopeId("global"),
        bindings =
            listOf(
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.completeLocal")),
            ),
    )
    private val config = KeymapConfig(listOf(global, child), prefixTimeoutMillis = 500)

    private val globalPath = ScopePath(listOf(ScopeId("global")))
    private val childPath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list")))
    private val context = ContextId("task-list")

    private fun runtime() = DefaultKeymapRuntime(config)

    private fun KeymapRuntime.press(
        notation: String,
        nowMillis: Long,
        eventId: Long,
        scopePath: ScopePath = globalPath,
        contextId: ContextId = context,
    ): KeymapResult =
        process(
            input = KeyInput(InputEventId(eventId), parseKeySequence(notation).strokes.first()),
            scopePath = scopePath,
            context = contextId,
            nowMillis = nowMillis,
        )

    @Test
    fun `should complete a sequence of several strokes`() {
        val runtime = runtime()

        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)
        runtime.press("t", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.press("c", nowMillis = 300, eventId = 3) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.complete"), parseKeySequence("Space t c"))
        runtime.pending shouldBe null
    }

    @Test
    fun `should establish a new deadline after a valid continuation`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.press("t", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.pending?.deadlineMillis shouldBe 700
    }

    @Test
    fun `should keep a pending prefix that is also a complete binding`() {
        val runtime = runtime()

        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)
        runtime.pending?.sequence shouldBe parseKeySequence("Space")
    }

    @Test
    fun `should resolve the shorter binding when the pending sequence times out`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(600) shouldBe
            KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
        runtime.pending shouldBe null
    }

    @Test
    fun `should keep the pending sequence before the deadline`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(599) shouldBe KeymapResult.Unmatched
        runtime.pending?.sequence shouldBe parseKeySequence("Space")
    }

    @Test
    fun `should cancel a pending sequence without a fallback on timeout`() {
        val withoutHelp =
            config.copy(
                scopes =
                    listOf(
                        global.copy(
                            bindings =
                                global.bindings.filter { it.actionId.value != "help.open" },
                        ),
                    ),
            )
        val runtime = DefaultKeymapRuntime(withoutHelp)
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(600) shouldBe
            KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)
        runtime.pending shouldBe null
    }

    @Test
    fun `should cancel a pending sequence with the fallback of an invalid continuation`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("x", nowMillis = 200, eventId = 2)

        result shouldBe
            KeymapResult.Cancelled(CancelReason.INVALID_CONTINUATION, ActionId.of("help.open"))
        result.claimed shouldBe false
        runtime.pending shouldBe null
    }

    @Test
    fun `should cancel a pending sequence without a fallback on an invalid continuation`() {
        val withoutHelp =
            config.copy(
                scopes =
                    listOf(
                        global.copy(
                            bindings =
                                global.bindings.filter { it.actionId.value != "help.open" },
                        ),
                    ),
            )
        val runtime = DefaultKeymapRuntime(withoutHelp)
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.press("x", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Cancelled(CancelReason.INVALID_CONTINUATION)
    }

    @Test
    fun `should not replay the invalid continuation`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)
        runtime.press("x", nowMillis = 200, eventId = 2)

        runtime.press("Ctrl+K", nowMillis = 300, eventId = 3) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }

    @Test
    fun `should cancel the pending sequence on request`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.cancel() shouldBe KeymapResult.Cancelled(CancelReason.HOST_REQUEST)
        runtime.pending shouldBe null
    }

    @Test
    fun `should report no cancellation when nothing is pending`() {
        runtime().cancel() shouldBe KeymapResult.Unmatched
    }

    @Test
    fun `should cancel the pending sequence when the context changes`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("Ctrl+K", nowMillis = 200, eventId = 2, contextId = ContextId("other"))

        result shouldBe
            KeymapResult.ContextChanged(
                cancellation = KeymapResult.Cancelled(CancelReason.CONTEXT_CHANGED),
                current =
                    KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K")),
            )
        result.claimed shouldBe true
        runtime.pending shouldBe null
    }

    @Test
    fun `should not claim an event that does not match`() {
        val result = runtime().press("F7", nowMillis = 100, eventId = 1)

        result shouldBe KeymapResult.Unmatched
        result.claimed shouldBe false
    }

    @Test
    fun `should ignore an auto repeat without advancing the sequence`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val repeat =
            runtime.process(
                input =
                    KeyInput(
                        eventId = InputEventId(2),
                        stroke = parseKeySequence("Space").strokes.first(),
                        isRepeat = true,
                    ),
                scopePath = globalPath,
                context = context,
                nowMillis = 200,
            )

        repeat shouldBe KeymapResult.Unmatched
        runtime.pending?.sequence shouldBe parseKeySequence("Space")
    }

    @Test
    fun `should ignore a duplicated event id`() {
        val runtime = runtime()
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1)

        runtime.press("Ctrl+K", nowMillis = 200, eventId = 1) shouldBe
            KeymapResult.InvalidInput(InvalidInputReason.DUPLICATE_EVENT_ID)
    }

    @Test
    fun `should keep the continuation in the scope that started the sequence`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1, scopePath = childPath)

        runtime.press("t", nowMillis = 200, eventId = 2, scopePath = childPath) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.pending?.scopeId shouldBe ScopeId("task-list")
    }

    @Test
    fun `should not continue a sequence in an ancestor scope`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1, scopePath = childPath)
        runtime.press("t", nowMillis = 200, eventId = 2, scopePath = childPath)

        runtime.press("x", nowMillis = 300, eventId = 3, scopePath = childPath) shouldBe
            KeymapResult.Cancelled(CancelReason.INVALID_CONTINUATION)
    }

    @Test
    fun `should resolve the timeout before the next event is processed`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(700) shouldBe
            KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))

        runtime.press("Ctrl+K", nowMillis = 700, eventId = 2) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
        runtime.pending shouldBe null
    }

    @Test
    fun `should cancel the timeout without a fallback when the deadline passed`() {
        val withoutHelp =
            config.copy(
                scopes =
                    listOf(
                        global.copy(
                            bindings =
                                global.bindings.filter { it.actionId.value != "help.open" },
                        ),
                    ),
            )
        val runtime = DefaultKeymapRuntime(withoutHelp)
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(700) shouldBe
            KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)

        runtime.press("Ctrl+K", nowMillis = 700, eventId = 2) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }
}
