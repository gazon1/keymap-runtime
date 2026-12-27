package io.github.gazon1.keymap.examples

import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.DefaultKeymapRuntime
import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.KeymapDiagnostic
import io.github.gazon1.keymap.core.KeymapResult
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.ScopePath
import io.github.gazon1.keymap.core.dsl.BindingSpec
import io.github.gazon1.keymap.core.dsl.KeymapDraft
import io.github.gazon1.keymap.core.dsl.KeymapSpec
import io.github.gazon1.keymap.core.dsl.ScopeSpec
import io.github.gazon1.keymap.core.dsl.keymapFrom
import io.github.gazon1.keymap.core.toNotation

/**
 * Executable examples of the public API of the keymap runtime.
 *
 * Every function is a self contained scenario: it builds a configuration,
 * drives a runtime, and returns the actions that the host dispatched. The
 * examples are compile tested by the test suite of this module.
 */
object KeymapExamples {
    /**
     * A compact global keymap with a chord and a sequence.
     *
     * @return dispatched action identifiers.
     */
    fun compactGlobalKeymap(): List<String> {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("tasks.create") { dispatched += "tasks.create" }
                on("tasks.complete") { dispatched += "tasks.complete" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
            )

        host.press("Ctrl+K", nowMillis = 100)
        host.press("Space", nowMillis = 200)
        host.press("t", nowMillis = 300)
        host.press("c", nowMillis = 400)

        return dispatched
    }

    /**
     * Nested scopes with a local leader sequence.
     *
     * @return dispatched action identifiers.
     */
    fun nestedScopesAndLocalLeader(): List<String> {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("tasks.edit") { dispatched += "tasks.edit" }
                on("tasks.new") { dispatched += "tasks.new" }
                on("help.open") { dispatched += "help.open" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
            )

        host.press("Enter", nowMillis = 100)
        host.press("g", nowMillis = 200)
        host.press("n", nowMillis = 300)

        return dispatched
    }

    /**
     * A binding that is at the same time complete and the prefix of a longer
     * sequence: the runtime waits, and the timeout resolves the shorter
     * binding.
     *
     * @return dispatched action identifiers.
     */
    fun prefixBinding(): List<String> {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("help.open") { dispatched += "help.open" }
                on("tasks.complete") { dispatched += "tasks.complete" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
            )

        host.press("Space", nowMillis = 100)
        host.advanceTime(nowMillis = 700)

        return dispatched
    }

    /**
     * The same configuration, built from runtime data instead of source code.
     *
     * @return draft built from the settings of the user.
     */
    fun configurationFromUserSettings(): KeymapDraft {
        val settings = userSettings()
        return keymapFrom(
            KeymapSpec(
                prefixTimeoutMillis = settings.timeoutMillis,
                scopes =
                    settings.scopes.map { scope ->
                        ScopeSpec(
                            id = scope.id,
                            parent = scope.parent,
                            bindings =
                                scope.bindings.map { binding ->
                                    BindingSpec.ByNotation(
                                        keys = binding.keys,
                                        action = binding.action,
                                    )
                                },
                        )
                    },
            ),
        )
    }

    /**
     * The host owns the mapping from opaque action identifiers to behaviour.
     *
     * @return dispatched action identifiers.
     */
    fun hostOwnedDispatcher(): List<String> {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("tasks.create") { dispatched += "created" }
                on("tasks.edit") { dispatched += "edited" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
            )

        host.press("Ctrl+K", nowMillis = 100)
        host.press("Enter", nowMillis = 200)

        return dispatched
    }

    /**
     * Replaces a binding at runtime: the new binding takes effect immediately.
     *
     * @return dispatched action identifiers.
     */
    fun liveUpdate(): List<String> {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("tasks.create") { dispatched += "tasks.create" }
                on("tasks.createAlternative") { dispatched += "tasks.createAlternative" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
            )

        host.press("Ctrl+K", nowMillis = 100)

        val updated =
            KeymapConfig(
                scopes =
                    defaultKeymap.scopes.map { scope ->
                        scope.copy(
                            bindings =
                                scope.bindings.map { binding ->
                                    if (binding.actionId.value == "tasks.create") {
                                        binding.copy(
                                            actionId = ActionId.of("tasks.createAlternative"),
                                        )
                                    } else {
                                        binding
                                    }
                                },
                        )
                    },
                prefixTimeoutMillis = defaultKeymap.prefixTimeoutMillis,
            )
        host.runtime.replaceConfig(updated)

        host.press("Ctrl+K", nowMillis = 200)

        return dispatched
    }

    /**
     * Rejects an invalid user configuration and keeps the active one usable.
     *
     * @return dispatched action identifiers and the validation outcome.
     */
    fun invalidUserConfiguration(): InvalidConfigurationOutcome {
        val dispatched = mutableListOf<String>()
        val dispatcher =
            ActionDispatcher().apply {
                on("tasks.create") { dispatched += "tasks.create" }
                on("tasks.duplicate") { dispatched += "tasks.duplicate" }
            }
        val host =
            ExampleHost(
                runtime = DefaultKeymapRuntime(defaultKeymap),
                dispatcher = dispatcher,
                scopePath = ScopePath(listOf(ScopeId("global"))),
            )

        val invalid =
            KeymapConfig(
                scopes =
                    defaultKeymap.scopes.map { scope ->
                        scope.copy(
                            bindings = scope.bindings + scope.bindings.first(),
                        )
                    },
                prefixTimeoutMillis = defaultKeymap.prefixTimeoutMillis,
            )
        val validation = host.runtime.replaceConfig(invalid)

        host.press("Ctrl+K", nowMillis = 200)

        return InvalidConfigurationOutcome(
            rejected = !validation.isValid,
            diagnostics = validation.diagnostics.map { it.message },
            dispatched = dispatched,
        )
    }

    /**
     * Outcome of the invalid configuration scenario.
     *
     * @property rejected whether the invalid configuration was rejected.
     * @property diagnostics messages of the validation diagnostics.
     * @property dispatched action identifiers dispatched by the host.
     */
    data class InvalidConfigurationOutcome(
        val rejected: Boolean,
        val diagnostics: List<String>,
        val dispatched: List<String>,
    )

    private fun userSettings(): UserSettings =
        UserSettings(
            timeoutMillis = 500,
            scopes =
                listOf(
                    UserScopeSettings(
                        id = "global",
                        parent = null,
                        bindings =
                            listOf(
                                UserBindingSettings("Ctrl+K", "tasks.create"),
                                UserBindingSettings("Ctrl+Shift+K", "tasks.createAll"),
                                UserBindingSettings("Space", "help.open"),
                                UserBindingSettings("Space t c", "tasks.complete"),
                                UserBindingSettings("Space t d", "tasks.delete"),
                            ),
                    ),
                    UserScopeSettings(
                        id = "task-list",
                        parent = "global",
                        bindings =
                            listOf(
                                UserBindingSettings("Enter", "tasks.edit"),
                                UserBindingSettings("g n", "tasks.new"),
                                UserBindingSettings("g d", "tasks.duplicate"),
                            ),
                    ),
                ),
        )

    /**
     * Settings of the user, as they are stored by the host application.
     *
     * @property timeoutMillis prefix timeout of the user.
     * @property scopes scopes of the user.
     */
    data class UserSettings(
        val timeoutMillis: Long,
        val scopes: List<UserScopeSettings>,
    )

    /**
     * Scope of the settings of the user.
     *
     * @property id identifier of the scope.
     * @property parent identifier of the parent scope.
     * @property bindings bindings of the scope.
     */
    data class UserScopeSettings(
        val id: String,
        val parent: String?,
        val bindings: List<UserBindingSettings>,
    )

    /**
     * Binding of the settings of the user.
     *
     * @property keys key strokes in the compact textual notation.
     * @property action opaque action identifier.
     */
    data class UserBindingSettings(
        val keys: String,
        val action: String,
    )
}

/**
 * Renders a diagnostic for the output of the examples.
 *
 * @param diagnostic diagnostic of the validator.
 * @return readable description of the diagnostic.
 */
private fun describe(diagnostic: KeymapDiagnostic): String =
    diagnostic.severity.name +
        " " +
        diagnostic.kind +
        " in scope '" +
        (diagnostic.scopeId?.value ?: "-") +
        "' for sequence '" +
        (diagnostic.sequence?.toNotation() ?: "-") +
        "': " +
        diagnostic.message

/**
 * Runs all examples and prints the dispatched actions.
 */
public fun main() {
    println("compact global keymap: " + KeymapExamples.compactGlobalKeymap())
    println("nested scopes and local leader: " + KeymapExamples.nestedScopesAndLocalLeader())
    println("prefix binding: " + KeymapExamples.prefixBinding())
    val fromSettings = KeymapExamples.configurationFromUserSettings()
    println("configuration from user settings: " + fromSettings.config)
    println("host owned dispatcher: " + KeymapExamples.hostOwnedDispatcher())
    println("live update: " + KeymapExamples.liveUpdate())
    println(
        "invalid user configuration: " +
            KeymapExamples.invalidUserConfiguration().let {
                "rejected=" + it.rejected + ", dispatched=" + it.dispatched
            },
    )
    println("minimal core keymap: " + KeymapSequenceExamples.minimalCoreKeymap())
    val invalidContinuation = KeymapSequenceExamples.invalidContinuation()
    println(
        "invalid continuation: claimed=" + invalidContinuation.claimed +
            ", dispatched=" + invalidContinuation.dispatched,
    )
    val contextChange = KeymapSequenceExamples.contextChange()
    println(
        "context change: " + contextChange.cancellationReason +
            ", dispatched=" + contextChange.dispatched,
    )
    println(
        "duplicate binding diagnostics: " +
            KeymapSequenceExamples.duplicateBindingDiagnostics().map(::describe),
    )
}
