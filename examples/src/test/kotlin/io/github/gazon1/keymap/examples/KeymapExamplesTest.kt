package io.github.gazon1.keymap.examples

import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class KeymapExamplesTest {
    @Test
    fun `should resolve chords and sequences of a compact global keymap`() {
        KeymapExamples.compactGlobalKeymap() shouldContainExactly
            listOf("tasks.create", "tasks.complete")
    }

    @Test
    fun `should resolve nested scopes and a local leader`() {
        KeymapExamples.nestedScopesAndLocalLeader() shouldContainExactly
            listOf("tasks.edit", "tasks.new")
    }

    @Test
    fun `should resolve the shorter binding when the prefix times out`() {
        KeymapExamples.prefixBinding() shouldContainExactly listOf("help.open")
    }

    @Test
    fun `should build the same configuration from runtime data`() {
        val draft = KeymapExamples.configurationFromUserSettings()

        draft.isValid shouldBe true
        draft.config shouldBe defaultKeymap
    }

    @Test
    fun `should dispatch actions through the host owned dispatcher`() {
        KeymapExamples.hostOwnedDispatcher() shouldContainExactly listOf("created", "edited")
    }

    @Test
    fun `should apply an updated binding immediately`() {
        KeymapExamples.liveUpdate() shouldContainExactly
            listOf("tasks.create", "tasks.createAlternative")
    }

    @Test
    fun `should reject an invalid configuration and keep the active one`() {
        val outcome = KeymapExamples.invalidUserConfiguration()

        outcome.rejected shouldBe true
        outcome.diagnostics.isNotEmpty() shouldBe true
        outcome.dispatched shouldContainExactly listOf("tasks.create")
    }

    @Test
    fun `should resolve an action identifier without application concepts`() {
        val dispatcher = ActionDispatcher().apply { on("tasks.create") { } }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
            )

        val result = host.press("Ctrl+K", nowMillis = 100)

        (result as KeymapResult.Resolved).actionId shouldBe ActionId.of("tasks.create")
    }

    @Test
    fun `should dispatch the expired sequence and the new event at the deadline`() {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("help.open") { dispatched += "help.open" }
                on("tasks.edit") { dispatched += "tasks.edit" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
            )

        host.press("Space", nowMillis = 100)
        val result = host.press("Enter", nowMillis = 600)

        dispatched shouldContainExactly listOf("help.open", "tasks.edit")
        (result as KeymapResult.Resolved).actionId shouldBe ActionId.of("tasks.edit")
    }
}
