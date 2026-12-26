package io.github.gazon1.keymap.core.dsl

import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeymapConfig

/**
 * Declarative description of a binding.
 *
 * A binding is either written in the compact textual notation or built from
 * typed strokes; both produce the same binding in the resulting configuration.
 */
public sealed interface BindingSpec {
    /** Opaque action identifier of the binding. */
    public val action: String

    /** Binding declared with the compact textual notation, for example "Ctrl+K". */
    public data class ByNotation(
        public val keys: String,
        override val action: String,
    ) : BindingSpec

    /** Binding declared with typed strokes. */
    public data class BySequence(
        public val sequence: KeySequence,
        override val action: String,
    ) : BindingSpec
}

/**
 * Declarative description of a scope.
 *
 * @property id identifier of the scope.
 * @property parent identifier of the parent scope, or null for the root scope.
 * @property bindings bindings declared in the scope.
 */
public data class ScopeSpec(
    public val id: String,
    public val parent: String? = null,
    public val bindings: List<BindingSpec> = emptyList(),
)

/**
 * Declarative description of a complete configuration.
 *
 * A specification is the data oriented counterpart of the DSL: it can be
 * loaded from settings, a database, or a network response without generating
 * Kotlin source code.
 *
 * @property prefixTimeoutMillis time budget for a pending sequence.
 * @property scopes scopes of the configuration.
 */
public data class KeymapSpec(
    public val prefixTimeoutMillis: Long = KeymapConfig.DEFAULT_PREFIX_TIMEOUT_MILLIS,
    public val scopes: List<ScopeSpec> = emptyList(),
)

/**
 * Builds a configuration from a specification.
 *
 * Invalid declarations are reported as diagnostics and skipped, so that a host
 * can reject the whole draft and keep the previously active configuration.
 *
 * @param spec specification of the configuration.
 * @return draft with the configuration and the diagnostics of the declarations.
 */
public fun keymapFrom(spec: KeymapSpec): KeymapDraft {
    val state = BuilderState()
    spec.scopes.forEach { scope ->
        state.declareScope(scope.id, scope.parent) {
            scope.bindings.forEach { binding ->
                when (binding) {
                    is BindingSpec.ByNotation -> bind(binding.keys, binding.action)
                    is BindingSpec.BySequence -> bind(
                        binding.sequence,
                        binding.action,
                    )
                }
            }
        }
    }
    return KeymapDraft(
        config = state.build(spec.prefixTimeoutMillis),
        diagnostics = state.diagnostics(),
    )
}
