package io.github.gazon1.keymap.core.dsl

import io.github.gazon1.keymap.core.ActionId
import io.github.gazon1.keymap.core.Binding
import io.github.gazon1.keymap.core.ConflictKind
import io.github.gazon1.keymap.core.DiagnosticSeverity
import io.github.gazon1.keymap.core.KeySequence
import io.github.gazon1.keymap.core.KeymapConfig
import io.github.gazon1.keymap.core.KeymapDiagnostic
import io.github.gazon1.keymap.core.KeymapValidator
import io.github.gazon1.keymap.core.ScopeDefinition
import io.github.gazon1.keymap.core.ScopeId
import io.github.gazon1.keymap.core.parseKeySequence

/**
 * Result of building a configuration from declarations that may be invalid.
 *
 * A draft carries the configuration built from all valid declarations plus the
 * diagnostics of the invalid ones and of the configuration itself. A host that
 * applies user settings checks [isValid] before publishing the
 * configuration.
 *
 * @property config configuration built from the valid declarations.
 * @property diagnostics findings of the invalid declarations and of the
 *   configuration.
 */
public data class KeymapDraft(
    public val config: KeymapConfig,
    public val diagnostics: List<KeymapDiagnostic>,
) {
    /** Whether the declarations and the configuration are free of errors. */
    public val isValid: Boolean
        get() = diagnostics.none { it.severity == DiagnosticSeverity.ERROR }
}

/**
 * Declarative builder of a [KeymapConfig].
 *
 * The builder is the single construction path of the runtime: it produces the
 * very same immutable configuration that the runtime consumes, and it never
 * introduces a parallel configuration model.
 *
 * Example:
 *
 *     val defaults = keymap {
 *         scope("global") {
 *             bind("Ctrl+K", action = "tasks.create")
 *             sequence("Space") {
 *                 bind("t c", action = "tasks.complete")
 *             }
 *         }
 *     }
 */
public fun keymap(
    prefixTimeoutMillis: Long = KeymapConfig.DEFAULT_PREFIX_TIMEOUT_MILLIS,
    block: KeymapBuilderScope.() -> Unit,
): KeymapConfig = buildConfig(prefixTimeoutMillis, block, strict = true).config

/**
 * Declarative builder that reports invalid declarations instead of failing.
 *
 * Use this variant for configurations that come from user settings: malformed
 * declarations are reported as diagnostics and skipped, so that the host can
 * reject the whole draft and keep the previously active configuration.
 *
 * @param prefixTimeoutMillis time budget for a pending sequence.
 * @param block declarations of the configuration.
 * @return draft with the configuration and the diagnostics of the build.
 */
public fun keymapDraft(
    prefixTimeoutMillis: Long = KeymapConfig.DEFAULT_PREFIX_TIMEOUT_MILLIS,
    block: KeymapBuilderScope.() -> Unit,
): KeymapDraft = buildConfig(prefixTimeoutMillis, block, strict = false)

/**
 * Scope of a declarative keymap declaration.
 */
public class KeymapBuilderScope internal constructor() {
    internal val state: BuilderState = BuilderState()

    /**
     * Declares a scope.
     *
     * @param id identifier of the scope.
     * @param parent identifier of the parent scope, or null for the root scope.
     * @param block bindings of the scope.
     */
    public fun scope(id: String, parent: String? = null, block: ScopeBuilderScope.() -> Unit) {
        state.declareScope(id, parent, block)
    }
}

/**
 * Scope of the declarations of a single keymap scope.
 */
public class ScopeBuilderScope internal constructor(
    private val state: BuilderState,
    private val scopeId: String,
) {
    /**
     * Binds a key sequence to an action.
     *
     * @param keys sequence in the compact textual notation, for example "Ctrl+K" or "Space t c".
     * @param action opaque action identifier.
     */
    public fun bind(keys: String, action: String) {
        state.declareBinding(scopeId, keys, action)
    }

    /**
     * Binds a key sequence to an action.
     *
     * @param sequence strokes that trigger the binding.
     * @param action opaque action identifier.
     */
    public fun bind(sequence: KeySequence, action: String) {
        state.declareBinding(scopeId, sequence, action)
    }

    /**
     * Binds a key sequence to an action.
     *
     * @param sequence strokes that trigger the binding.
     * @param action opaque action identifier.
     */
    public fun bind(sequence: KeySequence, action: ActionId) {
        state.declareBinding(scopeId, sequence, action)
    }

    /**
     * Declares a sequence of strokes that is bound inside this scope.
     *
     * Bindings declared in the block are appended to the prefix, so
     * sequence("Space") { bind("t c", action = "tasks.complete") } declares the
     * binding "Space t c".
     *
     * @param prefix leading strokes of the sequence.
     * @param block bindings of the sequence.
     */
    public fun sequence(prefix: String, block: SequenceBuilderScope.() -> Unit) {
        state.declareSequence(scopeId, prefix, block)
    }
}

/**
 * Scope of the declarations of a single key sequence.
 */
public class SequenceBuilderScope internal constructor(
    private val state: BuilderState,
    private val scopeId: String,
    private val prefix: KeySequence,
) {
    /**
     * Binds the sequence to an action.
     *
     * @param keys continuation in the compact textual notation.
     * @param action opaque action identifier.
     */
    public fun bind(keys: String, action: String) {
        state.declareBinding(scopeId, keys, action, prefix)
    }

    /**
     * Binds the sequence to an action.
     *
     * @param sequence continuation strokes.
     * @param action opaque action identifier.
     */
    public fun bind(sequence: KeySequence, action: String) {
        state.declareBinding(scopeId, sequence, action, prefix)
    }

    /**
     * Binds the sequence to an action.
     *
     * @param sequence continuation strokes.
     * @param action opaque action identifier.
     */
    public fun bind(sequence: KeySequence, action: ActionId) {
        state.declareBinding(scopeId, sequence, action, prefix)
    }

    /**
     * Declares a nested sequence of strokes.
     *
     * @param prefix leading strokes of the nested sequence.
     * @param block bindings of the nested sequence.
     */
    public fun sequence(prefix: String, block: SequenceBuilderScope.() -> Unit) {
        state.declareSequence(scopeId, prefix, block, this.prefix)
    }
}

internal class BuilderState {
    private val scopes = LinkedHashMap<String, MutableScope>()
    private val diagnostics = mutableListOf<KeymapDiagnostic>()
    var strict: Boolean = false

    fun declareScope(id: String, parent: String?, block: ScopeBuilderScope.() -> Unit) {
        if (scopes.containsKey(id)) {
            report(
                KeymapDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    kind = ConflictKind.INVALID_SCOPE_TREE,
                    scopeId = ScopeId(id),
                    sequence = null,
                    message = "Scope id '$id' is declared more than once",
                ),
            )
            return
        }
        val scope = MutableScope(id, parent)
        scopes[id] = scope
        ScopeBuilderScope(this, id).block()
    }

    fun declareSequence(
        scopeId: String,
        prefix: String,
        block: SequenceBuilderScope.() -> Unit,
        outer: KeySequence? = null,
    ) {
        val prefixSequence = parseOrReport(scopeId, prefix) ?: return
        val combined =
            outer?.let { KeySequence(it.strokes + prefixSequence.strokes) } ?: prefixSequence
        SequenceBuilderScope(this, scopeId, combined).block()
    }

    fun declareBinding(scopeId: String, keys: String, action: String, prefix: KeySequence? = null) {
        val sequence = parseOrReport(scopeId, keys) ?: return
        val actionId = actionIdOrReport(scopeId, action) ?: return
        declareBinding(scopeId, sequence, actionId, prefix)
    }

    fun declareBinding(
        scopeId: String,
        sequence: KeySequence,
        action: String,
        prefix: KeySequence? = null,
    ) {
        val actionId = actionIdOrReport(scopeId, action) ?: return
        declareBinding(scopeId, sequence, actionId, prefix)
    }

    fun declareBinding(
        scopeId: String,
        sequence: KeySequence,
        action: ActionId,
        prefix: KeySequence? = null,
    ) {
        val scope = scopes.getOrPut(scopeId) { MutableScope(scopeId, null) }
        val full = prefix?.let { KeySequence(it.strokes + sequence.strokes) } ?: sequence
        scope.bindings += Binding(full, action)
    }

    fun report(diagnostic: KeymapDiagnostic) {
        if (strict) {
            throw IllegalArgumentException(diagnostic.message)
        }
        diagnostics += diagnostic
    }

    fun build(prefixTimeoutMillis: Long): KeymapConfig = KeymapConfig(
        scopes = scopes.values.map {
            ScopeDefinition(ScopeId(it.id), it.parentId?.let(::ScopeId), it.bindings)
        },
        prefixTimeoutMillis = prefixTimeoutMillis,
    )

    /**
     * Builds the configuration and validates it.
     *
     * The declarations are checked syntactically while they are collected,
     * and the resulting configuration is checked semantically as a whole. The
     * strict builder fails on the first error of the configuration, the
     * tolerant builder reports the errors of the declarations and of the
     * configuration.
     *
     * @param prefixTimeoutMillis time budget for a pending sequence.
     * @return draft with the configuration and the diagnostics of the build.
     */
    fun draft(prefixTimeoutMillis: Long): KeymapDraft {
        val config = build(prefixTimeoutMillis)
        val validation = KeymapValidator.validate(config)
        if (strict) {
            validation.errors.firstOrNull()?.let { error ->
                throw IllegalArgumentException(error.message)
            }
            return KeymapDraft(config, validation.diagnostics)
        }
        val merged = (diagnostics + validation.diagnostics).distinct()
        return KeymapDraft(config, merged)
    }

    private fun parseOrReport(scopeId: String, keys: String): KeySequence? =
        try {
            parseKeySequence(keys)
        } catch (error: IllegalArgumentException) {
            report(
                KeymapDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    kind = ConflictKind.INVALID_BINDING,
                    scopeId = ScopeId(scopeId),
                    sequence = null,
                    message = "Invalid key notation '$keys': ${error.message}",
                ),
            )
            null
        }

    private fun actionIdOrReport(scopeId: String, action: String): ActionId? =
        try {
            ActionId.of(action)
        } catch (error: IllegalArgumentException) {
            report(
                KeymapDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    kind = ConflictKind.EMPTY_ACTION_ID,
                    scopeId = ScopeId(scopeId),
                    sequence = null,
                    message = "Invalid action id '${action.take(32)}' in scope '$scopeId'",
                ),
            )
            null
        }

    private class MutableScope(val id: String, var parentId: String?) {
        val bindings: MutableList<Binding> = mutableListOf()
    }
}

private fun buildConfig(
    prefixTimeoutMillis: Long,
    block: KeymapBuilderScope.() -> Unit,
    strict: Boolean,
): KeymapDraft {
    val scope = KeymapBuilderScope()
    scope.state.strict = strict
    scope.block()
    return scope.state.draft(prefixTimeoutMillis)
}
