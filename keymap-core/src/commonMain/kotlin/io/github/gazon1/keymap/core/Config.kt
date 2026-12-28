package io.github.gazon1.keymap.core

/**
 * Identity of a keymap scope.
 *
 * Scope identifiers are opaque to the runtime: they are only compared for
 * equality. Blank identifiers are rejected by validation, not by construction,
 * so that invalid user data can be represented and reported.
 *
 * @property value scope identifier.
 */
@JvmInline
public value class ScopeId(public val value: String)

/**
 * Opaque identifier of an application action.
 *
 * The runtime never interprets an action identifier: it only resolves and
 * reports it. Mapping action identifiers to commands stays with the host.
 *
 * @property value non-empty action identifier.
 */
@JvmInline
public value class ActionId private constructor(public val value: String) {
    public companion object {
        /**
         * Creates an action identifier.
         *
         * @param value non-blank action identifier.
         * @throws IllegalArgumentException when the value is blank.
         */
        public fun of(value: String): ActionId {
            require(value.isNotBlank()) { "Action id must not be blank" }
            return ActionId(value)
        }
    }
}

/**
 * Root-to-leaf path of active scopes.
 *
 * The host supplies the path explicitly for every event; the runtime never
 * infers it from UI structure or modifier order.
 *
 * @property ids scope identifiers from the root scope to the deepest active scope.
 */
public data class ScopePath(public val ids: List<ScopeId>) {
    init {
        require(ids.isNotEmpty()) { "A scope path must contain at least one scope" }
    }

    /** The deepest active scope. */
    public val leaf: ScopeId get() = ids.last()

    /** The path without its deepest scope. */
    public val parent: ScopePath? get() = if (ids.size == 1) null else ScopePath(ids.dropLast(1))
}

/**
 * A binding from a key sequence to an opaque action identifier.
 *
 * @property sequence strokes that trigger the binding.
 * @property actionId action resolved by the runtime.
 */
public data class Binding(
    public val sequence: KeySequence,
    public val actionId: ActionId,
)

/**
 * A scope with its bindings and its place in the scope tree.
 *
 * @property id scope identifier.
 * @property parentId parent scope, or null for the root scope.
 * @property bindings bindings declared in this scope.
 */
public data class ScopeDefinition(
    public val id: ScopeId,
    public val parentId: ScopeId?,
    public val bindings: List<Binding>,
)

/**
 * Immutable keymap configuration.
 *
 * A configuration is a snapshot: it is never mutated after construction, and
 * the runtime publishes a new configuration as one atomic replacement.
 *
 * @property scopes all scopes of the configuration; exactly one of them is the root.
 * @property prefixTimeoutMillis time budget for a pending sequence, in milliseconds.
 */
public data class KeymapConfig(
    public val scopes: List<ScopeDefinition>,
    public val prefixTimeoutMillis: Long = DEFAULT_PREFIX_TIMEOUT_MILLIS,
) {
    public companion object {
        /** Default time budget for a pending sequence: one second. */
        public const val DEFAULT_PREFIX_TIMEOUT_MILLIS: Long = 1_000L
    }

    /** Root scope of the configuration, if it is well formed. */
    public val rootScope: ScopeDefinition? get() = scopes.singleOrNull { it.parentId == null }

    /** Scope with the given identifier, if any. */
    public fun scope(id: ScopeId): ScopeDefinition? = scopes.firstOrNull { it.id == id }

    /** All bindings of the configuration, grouped by scope. */
    public val bindings: List<Binding> get() = scopes.flatMap { it.bindings }
}
