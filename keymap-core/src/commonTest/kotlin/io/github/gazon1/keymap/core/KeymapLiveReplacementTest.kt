package io.github.gazon1.keymap.core

import io.github.gazon1.keymap.core.dsl.BindingSpec
import io.github.gazon1.keymap.core.dsl.KeymapSpec
import io.github.gazon1.keymap.core.dsl.ScopeSpec
import io.github.gazon1.keymap.core.dsl.keymap
import io.github.gazon1.keymap.core.dsl.keymapFrom
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeymapLiveReplacementTest {
    private val global = ScopeDefinition(
        id = ScopeId("global"),
        parentId = null,
        bindings =
            listOf(
                Binding(parseKeySequence("Ctrl+K"), ActionId.of("tasks.create")),
                Binding(parseKeySequence("Space"), ActionId.of("help.open")),
                Binding(parseKeySequence("Space t c"), ActionId.of("tasks.complete")),
            ),
    )
    private val config = KeymapConfig(listOf(global), prefixTimeoutMillis = 500)

    private val globalPath = ScopePath(listOf(ScopeId("global")))
    private val context = ContextId("global")

    private fun runtime() = DefaultKeymapRuntime(config)

    private fun KeymapRuntime.press(
        notation: String,
        nowMillis: Long,
        eventId: Long,
    ): KeymapResult =
        process(
            input = KeyInput(InputEventId(eventId), parseKeySequence(notation).strokes.first()),
            scopePath = globalPath,
            context = context,
            nowMillis = nowMillis,
        )

    private val invalidConfig =
        config.copy(scopes = listOf(global.copy(bindings = global.bindings + global.bindings.first())))

    @Test
    fun `should apply a published candidate to the next event`() {
        val runtime = runtime()
        val candidate =
            config.copy(
                scopes =
                    listOf(
                        global.copy(
                            bindings =
                                global.bindings.map { binding ->
                                    if (binding.actionId.value == "tasks.create") {
                                        binding.copy(actionId = ActionId.of("tasks.createAlternative"))
                                    } else {
                                        binding
                                    }
                                },
                        ),
                    ),
            )

        runtime.replaceConfig(candidate).isValid shouldBe true
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Resolved(
                ActionId.of("tasks.createAlternative"),
                parseKeySequence("Ctrl+K"),
            )
    }

    @Test
    fun `should keep the active snapshot when a candidate is rejected`() {
        val runtime = runtime()

        runtime.replaceConfig(invalidConfig).isValid shouldBe false
        runtime.activeConfig shouldBe config
        runtime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.create"), parseKeySequence("Ctrl+K"))
    }

    @Test
    fun `should keep the pending sequence when a candidate is rejected`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.replaceConfig(invalidConfig).isValid shouldBe false
        runtime.pending?.sequence shouldBe parseKeySequence("Space")
        runtime.press("t", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.press("c", nowMillis = 300, eventId = 3) shouldBe
            KeymapResult.Resolved(ActionId.of("tasks.complete"), parseKeySequence("Space t c"))
    }

    @Test
    fun `should increase the revision only for a published configuration`() {
        val runtime = runtime()
        runtime.configVersion shouldBe 1L

        runtime.replaceConfig(invalidConfig)
        runtime.configVersion shouldBe 1L

        runtime.replaceConfig(config)
        runtime.configVersion shouldBe 2L
    }

    @Test
    fun `should cancel a pending sequence when a configuration is published`() {
        val runtime = runtime()
        runtime.press("Space", nowMillis = 100, eventId = 1)

        runtime.replaceConfig(config).isValid shouldBe true
        runtime.pending shouldBe null
    }

    @Test
    fun `should publish a declarative candidate and a runtime data candidate identically`() {
        val declarative =
            keymap(prefixTimeoutMillis = 500) {
                scope("global") {
                    bind("Ctrl+K", action = "tasks.create")
                    bind("Space", action = "help.open")
                    bind("Space t c", action = "tasks.complete")
                }
            }
        val fromData =
            keymapFrom(
                KeymapSpec(
                    prefixTimeoutMillis = 500,
                    scopes =
                        listOf(
                            ScopeSpec(
                                id = "global",
                                bindings =
                                    listOf(
                                        BindingSpec.ByNotation("Ctrl+K", "tasks.create"),
                                        BindingSpec.ByNotation("Space", "help.open"),
                                        BindingSpec.ByNotation("Space t c", "tasks.complete"),
                                    ),
                            ),
                        ),
                ),
            )
        fromData.isValid shouldBe true
        fromData.config shouldBe declarative

        val declarativeRuntime = DefaultKeymapRuntime(config)
        val dataRuntime = DefaultKeymapRuntime(config)
        declarativeRuntime.replaceConfig(declarative).isValid shouldBe true
        dataRuntime.replaceConfig(fromData.config).isValid shouldBe true

        declarativeRuntime.press("Ctrl+K", nowMillis = 100, eventId = 1) shouldBe
            dataRuntime.press("Ctrl+K", nowMillis = 100, eventId = 1)
    }

    @Test
    fun `should report stable diagnostics for a rejected candidate`() {
        val runtime = runtime()

        val first = runtime.replaceConfig(invalidConfig)
        val second = runtime.replaceConfig(invalidConfig)

        first.diagnostics shouldBe second.diagnostics
        first.errors.map { it.kind } shouldContainExactly listOf(ConflictKind.DUPLICATE_SEQUENCE)
        first.errors.single().message shouldBe
            "Sequence 'Ctrl+K' is bound 2 times in scope 'global' to actions tasks.create"
    }

    @Test
    fun `should serialize the calls of a host on a single thread`() {
        val runtime = runtime()

        runtime.press("Space", nowMillis = 100, eventId = 1) shouldBe
            KeymapResult.Pending(parseKeySequence("Space"), 600)
        runtime.advanceTime(599) shouldBe KeymapResult.Unmatched
        runtime.press("t", nowMillis = 200, eventId = 2) shouldBe
            KeymapResult.Pending(parseKeySequence("Space t"), 700)
        runtime.cancel() shouldBe KeymapResult.Cancelled(CancelReason.HOST_REQUEST)
        runtime.pending shouldBe null
        runtime.replaceConfig(config).isValid shouldBe true
        runtime.configVersion shouldBe 2L
    }
}
