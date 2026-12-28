package io.github.gazon1.keymap.core

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test
import kotlin.test.assertFailsWith

class DefaultKeymapRuntimeTest {
    private val global = ScopeDefinition(
        id = ScopeId("global"),
        parentId = null,
        bindings = listOf(
            Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
            Binding(parseKeySequence("Space"), ActionId.of("help.open")),
            Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            Binding(parseKeySequence("Enter"), ActionId.of("tasks.edit")),
        ),
    )
    private val child = ScopeDefinition(
        id = ScopeId("task-list"),
        parentId = ScopeId("global"),
        bindings = listOf(Binding(parseKeySequence("Enter"), ActionId.of("tasks.editLocal"))),
    )
    private val config = KeymapConfig(listOf(global, child), prefixTimeoutMillis = 500)

    private val globalPath = ScopePath(listOf(ScopeId("global")))
    private val childPath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list")))
    private val context = ContextId("task-list")

    private fun runtime() = DefaultKeymapRuntime(config)

    private fun KeymapRuntime.press(
        notation: String,
        nowMillis: Long,
        scopePath: ScopePath = globalPath,
        contextId: ContextId = context,
        eventId: Long,
    ): KeymapResult = process(
        input = KeyInput(InputEventId(eventId), parseKeySequence(notation).strokes.first()),
        scopePath = scopePath,
        context = contextId,
        nowMillis = nowMillis,
    )

    @Test
    fun `should resolve a chord`() {
        val result = runtime().press("Ctrl+K", nowMillis = 100, eventId = 1)

        result shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
        result.claimed shouldBe true
    }

    @Test
    fun `should not claim an unmatched event`() {
        val result = runtime().press("F7", nowMillis = 100, eventId = 1)

        result shouldBe KeymapResult.Unmatched
        result.claimed shouldBe false
    }

    @Test
    fun `should wait for a longer sequence and resolve it`() {
        val runtime = runtime()

        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)
        runtime.press("t", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.press("c", nowMillis = 300, eventId = 3) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.complete"), parseKeySequence("Space t c"))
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
    fun `should cancel a pending sequence without a fallback on timeout`() {
        val withoutFallback = config.copy(
            scopes = listOf(
                global.copy(
                    bindings = global.bindings.filter { it.sequence.toNotation() != "Space" },
                ),
            ),
        )
        val runtime = DefaultKeymapRuntime(withoutFallback)
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(600) shouldBe
            KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)
    }

    @Test
    fun `should resolve the shorter binding on an invalid continuation`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("x", nowMillis = 200, eventId = 2)

        result shouldBe
            KeymapResult.Cancelled(CancelReason.INVALID_CONTINUATION, ActionId.of("help.open"))
        result.claimed shouldBe false
    }

    @Test
    fun `should cancel pending input when the context changes`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press(
            "Ctrl+K",
            nowMillis = 200,
            eventId = 2,
            contextId = ContextId("other"),
        )

        result shouldBe KeymapResult.ContextChanged(
            cancellation = KeymapResult.Cancelled(CancelReason.CONTEXT_CHANGED),
            current =
                KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K")),
        )
    }

    @Test
    fun `should prefer the deepest active scope`() {
        val runtime = runtime()

        runtime.press("Enter", nowMillis = 100, eventId = 1, scopePath = childPath) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.editLocal"), parseKeySequence("Enter"))
        runtime.press("Enter", nowMillis = 200, eventId = 2, scopePath = globalPath) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.edit"), parseKeySequence("Enter"))
    }

    @Test
    fun `should ignore duplicated event ids`() {
        val runtime = runtime()
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1)

        runtime.press("Ctrl+K", nowMillis = 200, eventId = 1) shouldBe
            KeymapResult.InvalidInput(InvalidInputReason.DUPLICATE_EVENT_ID)
    }

    @Test
    fun `should reject an invalid scope path`() {
        val runtime = runtime()

        runtime.press(
            "Ctrl+K",
            nowMillis = 100,
            eventId = 1,
            scopePath = ScopePath(listOf(ScopeId("task-list"))),
        ) shouldBe
            KeymapResult.InvalidInput(InvalidInputReason.INVALID_SCOPE_PATH)
    }

    @Test
    fun `should reject an empty scope path`() {
        val runtime = runtime()

        runtime.press(
            "Ctrl+K",
            nowMillis = 100,
            eventId = 1,
            scopePath = emptyScopePath(),
        ) shouldBe KeymapResult.InvalidInput(InvalidInputReason.INVALID_SCOPE_PATH)
    }

    @Test
    fun `should keep the active configuration and the pending state of an empty scope path`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)
        val version = runtime.configVersion

        runtime.press(
            "Ctrl+K",
            nowMillis = 200,
            eventId = 2,
            scopePath = emptyScopePath(),
        ) shouldBe KeymapResult.InvalidInput(InvalidInputReason.INVALID_SCOPE_PATH)

        runtime.configVersion shouldBe version
        runtime.activeConfig shouldBe config
        runtime.pending shouldBe PendingSequence(
            sequence = parseKeySequence("Space"),
            scopePath = globalPath,
            scopeId = ScopeId("global"),
            deadlineMillis = 600,
        )
    }

    private fun emptyScopePath(): ScopePath {
        val ids = mutableListOf(ScopeId("global"))
        val path = ScopePath(ids)
        ids.clear()
        return path
    }

    @Test
    fun `should ignore auto repeat`() {
        val runtime = runtime()

        val result = runtime.process(
            input =
                KeyInput(
                    InputEventId(1),
                    parseKeySequence("Ctrl+K").strokes.first(),
                    isRepeat = true,
                ),
            scopePath = globalPath,
            context = context,
            nowMillis = 100,
        )

        result shouldBe KeymapResult.Unmatched
    }

    @Test
    fun `should cancel pending input when the configuration is replaced`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val validation = runtime.replaceConfig(config)

        validation.isValid shouldBe true
        runtime.pending shouldBe null
        runtime.configVersion shouldBe 2
    }

    @Test
    fun `should keep the active configuration when a replacement is rejected`() {
        val runtime = runtime()
        val invalid = config.copy(
            scopes = listOf(global.copy(bindings = global.bindings + global.bindings.first())),
        )

        val validation = runtime.replaceConfig(invalid)

        validation.isValid shouldBe false
        runtime.activeConfig shouldBe config
        runtime.configVersion shouldBe 1
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }

    @Test
    fun `should apply a new binding immediately`() {
        val runtime = runtime()
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1)

        val updated = config.copy(
            scopes = listOf(
                global.copy(
                    bindings = global.bindings.map {
                        if (it.actionId.value == "tasks.create") {
                            it.copy(actionId = ActionId.of("tasks.createAlternative"))
                        } else {
                            it
                        }
                    },
                ),
                child,
            ),
        )
        runtime.replaceConfig(updated)

        runtime.press("Ctrl+K", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Resolved(
                ActionId.of("tasks.createAlternative"),
                parseKeySequence("Ctrl+K"),
            )
    }

    @Test
    fun `should expose the pending candidates for a which key interface`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.continuationCandidates().map { it.toNotation() } shouldBe listOf("Space t c")
    }

    @Test
    fun `should accept a configuration whose only finding is a prefix warning`() {
        val prefixed = KeymapConfig(
            scopes = listOf(
                ScopeDefinition(
                    id = ScopeId("global"),
                    parentId = null,
                    bindings = listOf(
                        Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                        Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
                    ),
                ),
            ),
            prefixTimeoutMillis = 500,
        )

        val validation = KeymapValidator.validate(prefixed)

        validation.isValid shouldBe true
        validation.warnings.map { it.kind } shouldContainExactly listOf(ConflictKind.PREFIX_BINDING)

        val runtime = DefaultKeymapRuntime(prefixed)
        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)
        runtime.press("t", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.press("c", nowMillis = 300, eventId = 3) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.complete"), parseKeySequence("Space t c"))
    }

    @Test
    fun `should publish a replacement whose only finding is a prefix warning`() {
        val runtime = runtime()
        val prefixed = config.copy(
            scopes = listOf(
                global.copy(
                    bindings = listOf(
                        Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                        Binding(parseKeySequence("Ctrl+K a"), ActionId.of("tasks.createAll")),
                    ),
                ),
                child,
            ),
        )

        val validation = runtime.replaceConfig(prefixed)

        validation.isValid shouldBe true
        validation.warnings.map { it.kind } shouldContainExactly listOf(ConflictKind.PREFIX_BINDING)
        runtime.configVersion shouldBe 2
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Ctrl+K"), 600)
    }

    @Test
    fun `should expire the pending sequence at the deadline`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(599) shouldBe KeymapResult.Unmatched
        runtime.advanceTime(600) shouldBe
            KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
    }

    @Test
    fun `should not report a context change when the deadline expired`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("Enter", nowMillis = 600, eventId = 2)

        // The context did not change, so the expired sequence is resolved as
        // a timeout and not as a context change. The timeout is resolved the
        // same way as advanceTime resolves it.
        result shouldBe KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
    }

    @Test
    fun `should expire the pending sequence in process when the host did not advance the time`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("Enter", nowMillis = 600, eventId = 2)

        result shouldBe KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
        runtime.pending shouldBe null
    }

    @Test
    fun `should expire the pending sequence in process after the deadline`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("Enter", nowMillis = 900, eventId = 2)

        result shouldBe KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
        runtime.pending shouldBe null
    }

    @Test
    fun `should cancel the pending sequence without a fallback when the host did not advance the time`() {
        val withoutFallback = config.copy(
            scopes = listOf(
                global.copy(
                    bindings = global.bindings.filter { it.sequence.toNotation() != "Space" },
                ),
            ),
        )
        val runtime = DefaultKeymapRuntime(withoutFallback)
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.press("Enter", nowMillis = 600, eventId = 2)

        result shouldBe KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)
        result.claimed shouldBe false
        runtime.pending shouldBe null
    }

    @Test
    fun `should not process the event that expired the pending sequence`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.press("Enter", nowMillis = 600, eventId = 2) shouldBe
            KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))

        runtime.press("Enter", nowMillis = 700, eventId = 3) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.edit"), parseKeySequence("Enter"))
    }

    @Test
    fun `should resolve the expired sequence before an event with a changed context`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.advanceTime(600) shouldBe
            KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
        runtime.press("Enter", nowMillis = 600, eventId = 2, contextId = ContextId("other")) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.edit"), parseKeySequence("Enter"))
    }

    @Test
    fun `should cancel the expired sequence of a previous context before the new event`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)

        val result = runtime.press(
            "Enter",
            nowMillis = 600,
            eventId = 2,
            contextId = ContextId("other"),
        )

        result shouldBe KeymapResult.ContextChanged(
            cancellation = KeymapResult.Cancelled(CancelReason.CONTEXT_CHANGED),
            current = KeymapResult.Resolved(ActionId.of("tasks.edit"), parseKeySequence("Enter")),
        )
        runtime.pending shouldBe null
    }

    @Test
    fun `should resolve the expired sequence in process like advanceTime does`() {
        val inProcess = runtime()
        inProcess.press("Space", nowMillis = 100, eventId = 1)

        val processResult = inProcess.press("Enter", nowMillis = 600, eventId = 2)

        val inAdvanceTime = runtime()
        inAdvanceTime.press("Space", nowMillis = 100, eventId = 1)

        processResult shouldBe inAdvanceTime.advanceTime(600)
        processResult shouldBe
            KeymapResult.Resolved(ActionId.of("help.open"), parseKeySequence("Space"))
    }

    @Test
    fun `should cancel the expired sequence without a fallback in process like advanceTime does`() {
        val withoutFallback = config.copy(
            scopes = listOf(
                global.copy(
                    bindings = global.bindings.filter { it.sequence.toNotation() != "Space" },
                ),
            ),
        )
        val inProcess = DefaultKeymapRuntime(withoutFallback)
        inProcess.press("Space", nowMillis = 100, eventId = 1)

        val processResult = inProcess.press("Enter", nowMillis = 600, eventId = 2)

        val inAdvanceTime = DefaultKeymapRuntime(withoutFallback)
        inAdvanceTime.press("Space", nowMillis = 100, eventId = 1)

        processResult shouldBe inAdvanceTime.advanceTime(600)
        processResult shouldBe KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)
    }

    @Test
    fun `should not observe mutations of the source configuration`() {
        val bindings = mutableListOf(
            Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
        )
        val scopes = mutableListOf(ScopeDefinition(ScopeId("global"), null, bindings))
        val runtime = DefaultKeymapRuntime(KeymapConfig(scopes))

        bindings.clear()
        scopes.clear()

        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }

    @Test
    fun `should not expose the collections of the active configuration`() {
        val runtime = runtime()
        val active = runtime.activeConfig

        @Suppress("UNCHECKED_CAST")
        (active.scopes as MutableList<ScopeDefinition>).clear()

        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }

    @Test
    fun `should own the configuration of a replacement`() {
        val bindings = mutableListOf(
            Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
        )
        val scopes = mutableListOf(ScopeDefinition(ScopeId("global"), null, bindings))
        val runtime = runtime()

        runtime.replaceConfig(KeymapConfig(scopes)).isValid shouldBe true
        bindings.clear()
        scopes.clear()

        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }

    @Test
    fun `should not observe mutations of the strokes of a pending sequence`() {
        val modifiers = mutableSetOf(Modifier.CTRL)
        val stroke = KeyStroke(KeyId.character('k'.code), modifiers)
        val runtime = DefaultKeymapRuntime(
            KeymapConfig(
                listOf(
                    ScopeDefinition(
                        ScopeId("global"),
                        null,
                        listOf(
                            Binding(KeySequence(listOf(stroke)), ActionId.of("tasks.create")),
                            Binding(
                                KeySequence(
                                    listOf(stroke, KeyStroke(KeyId.character('x'.code))),
                                ),
                                ActionId.of("tasks.createAll"),
                            ),
                        ),
                    ),
                ),
                prefixTimeoutMillis = 500,
            ),
        )
        runtime.process(
            input = KeyInput(InputEventId(1), stroke),
            scopePath = globalPath,
            context = context,
            nowMillis = 100,
        )

        modifiers.clear()

        runtime.pending?.sequence shouldBe
            KeySequence(listOf(KeyStroke(KeyId.character('k'.code), setOf(Modifier.CTRL))))
    }

    @Test
    fun `should keep the pending sequence when a replacement is rejected`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)
        val invalid = config.copy(
            scopes = listOf(global.copy(bindings = global.bindings + global.bindings.first())),
        )

        runtime.replaceConfig(invalid).isValid shouldBe false

        runtime.pending shouldBe PendingSequence(
            sequence = parseKeySequence("Space"),
            scopePath = globalPath,
            scopeId = ScopeId("global"),
            deadlineMillis = 600,
        )
    }

    @Test
    fun `should reject a replacement whose sequence was emptied after construction`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        val result = runtime.replaceConfig(configWithEmptiedSequence())

        result.isValid shouldBe false
        runtime.configVersion shouldBe 1L
        runtime.activeConfig shouldBe config
        runtime.pending shouldBe PendingSequence(
            sequence = parseKeySequence("Space"),
            scopePath = globalPath,
            scopeId = ScopeId("global"),
            deadlineMillis = 600,
        )
    }

    @Test
    fun `should reject an initial configuration whose sequence was emptied after construction`() {
        val error = assertFailsWith<IllegalArgumentException> {
            DefaultKeymapRuntime(configWithEmptiedSequence())
        }

        error.message shouldContain "Initial configuration is invalid"
    }

    private fun configWithEmptiedSequence(): KeymapConfig {
        val strokes = mutableListOf(KeyStroke(KeyId.character('k'.code)))
        val sequence = KeySequence(strokes)
        strokes.clear()
        return KeymapConfig(
            scopes = listOf(
                ScopeDefinition(
                    id = ScopeId("global"),
                    parentId = null,
                    bindings = listOf(Binding(sequence, ActionId.of("tasks.create"))),
                ),
            ),
        )
    }
}
