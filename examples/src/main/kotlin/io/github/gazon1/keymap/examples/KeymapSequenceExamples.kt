package io.github.gazon1.keymap.examples

import io.github.gazon1.keymap.core.CancelReason
import io.github.gazon1.keymap.core.ContextId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.KeymapDiagnostic
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.KeymapValidator
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath

/**
 * Executable examples of the runtime behaviour around pending sequences.
 *
 * Every function is a self contained scenario: it builds a configuration,
 * drives a runtime, and returns what the host observed. The examples are
 * compile tested by the test suite of this module.
 */
object KeymapSequenceExamples {
    /**
     * A minimal pure core example: a few bindings and a nested scope.
     *
     * The example shows that the deepest active scope wins and that a scope
     * without a matching binding falls back to its ancestor.
     *
     * @return dispatched action identifiers.
     */
    fun minimalCoreKeymap(): List<String> {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("app.save") { dispatched += "app.save" }
                on("tasks.edit") { dispatched += "tasks.edit" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(minimalKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"), ScopeId("task-list"))),
                context = ContextId("task-list"),
            )

        host.press("Ctrl+S", nowMillis = 100)
        host.press("Enter", nowMillis = 200)

        return dispatched
    }

    /**
     * An invalid continuation of a pending sequence.
     *
     * The fallback action belongs to the earlier prefix, so the host dispatches
     * it. The current stroke stays unclaimed and the runtime never replays it.
     *
     * @return outcome of the invalid continuation.
     */
    fun invalidContinuation(): InvalidContinuationOutcome {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("help.open") { dispatched += "help.open" }
                on("tasks.create") { dispatched += "tasks.create" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
                context = ContextId("global"),
            )

        host.press("Space", nowMillis = 100)
        val invalid = host.press("x", nowMillis = 200)
        host.press("Ctrl+K", nowMillis = 300)

        return InvalidContinuationOutcome(
            claimed = invalid.claimed,
            dispatched = dispatched,
        )
    }

    /**
     * A change of the host context cancels the pending sequence.
     *
     * The host changes the context identity when the effective focus owner
     * changes. The runtime cancels the pending sequence before it evaluates the
     * current event in the new context.
     *
     * @return outcome of the context change.
     */
    fun contextChange(): ContextChangeOutcome {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("help.open") { dispatched += "help.open" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
                context = ContextId("task-list"),
            )

        host.press("Space", nowMillis = 100)
        host.context = ContextId("task-editor")
        val result = host.press("t", nowMillis = 200)

        return ContextChangeOutcome(
            cancellationReason =
                (result as? KeymapResult.ContextChanged)?.cancellation?.reason,
            current = result,
            dispatched = dispatched,
        )
    }

    /**
     * The diagnostics of a duplicated binding.
     *
     * The host shows the diagnostics in its settings screen and keeps the
     * previously active configuration. The diagnostics are returned as they are:
     * the host classifies them by their severity, their kind, and the scope and
     * the sequence they belong to.
     *
     * @return the validation diagnostics of the duplicated configuration.
     */
    fun duplicateBindingDiagnostics(): List<KeymapDiagnostic> {
        val duplicated =
            KeymapConfig(
                scopes =
                    defaultKeymap.scopes.map { scope ->
                        scope.copy(bindings = scope.bindings + scope.bindings.first())
                    },
                prefixTimeoutMillis = defaultKeymap.prefixTimeoutMillis,
            )

        return KeymapValidator.validate(duplicated).diagnostics
    }

    /**
     * Outcome of the invalid continuation scenario.
     *
     * @property claimed whether the runtime claimed the invalid stroke.
     * @property dispatched action identifiers dispatched by the host.
     */
    data class InvalidContinuationOutcome(
        val claimed: Boolean,
        val dispatched: List<String>,
    )

    /**
     * Outcome of the context change scenario.
     *
     * @property cancellationReason reason why the pending sequence was cancelled.
     * @property current result of the event in the new context.
     * @property dispatched action identifiers dispatched by the host.
     */
    data class ContextChangeOutcome(
        val cancellationReason: CancelReason?,
        val current: KeymapResult,
        val dispatched: List<String>,
    )
}
