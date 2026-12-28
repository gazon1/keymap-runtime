package io.github.gazon1.keymap.examples

import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.CancelReason
import io.github.gazon1.keymap.core.ConflictKind
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.DiagnosticSeverity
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
    fun `should resolve a minimal keymap with a nested scope`() {
        KeymapSequenceExamples.minimalCoreKeymap() shouldContainExactly
            listOf("app.save", "tasks.edit")
    }

    @Test
    fun `should dispatch the fallback of the prefix and leave the invalid stroke unclaimed`() {
        val outcome = KeymapSequenceExamples.invalidContinuation()

        outcome.claimed shouldBe false
        outcome.dispatched shouldContainExactly listOf("help.open", "tasks.create")
    }

    @Test
    fun `should cancel a pending sequence when the host context changes`() {
        val outcome = KeymapSequenceExamples.contextChange()

        outcome.cancellationReason shouldBe CancelReason.CONTEXT_CHANGED
        outcome.dispatched shouldBe emptyList()
    }

    @Test
    fun `should report the diagnostics of a duplicated binding`() {
        val diagnostics = KeymapSequenceExamples.duplicateBindingDiagnostics()

        val globalScope = defaultKeymap.scopes.first { it.id == ScopeId("global") }
        val duplicated = globalScope.bindings.first()
        val diagnostic =
            diagnostics.single {
                it.scopeId == globalScope.id && it.sequence == duplicated.sequence
            }

        diagnostic.severity shouldBe DiagnosticSeverity.ERROR
        diagnostic.kind shouldBe ConflictKind.DUPLICATE_SEQUENCE
        diagnostic.scopeId shouldBe ScopeId("global")
        diagnostic.sequence shouldBe duplicated.sequence
    }

    @Test
    fun `should report every duplicated binding as an error`() {
        val diagnostics = KeymapSequenceExamples.duplicateBindingDiagnostics()

        val duplicates = diagnostics.filter { it.kind == ConflictKind.DUPLICATE_SEQUENCE }

        duplicates.isNotEmpty() shouldBe true
        duplicates.forEach { it.severity shouldBe DiagnosticSeverity.ERROR }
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
