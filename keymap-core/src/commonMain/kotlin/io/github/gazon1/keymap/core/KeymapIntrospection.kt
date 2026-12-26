package io.github.gazon1.keymap.core

/**
 * Introspection data of a binding.
 *
 * The data is meant for host owned user interfaces, for example a shortcut
 * settings screen. The runtime never renders it.
 *
 * @property sequence strokes of the binding.
 * @property actionId action resolved by the binding.
 * @property notation sequence in the compact textual notation.
 */
public data class BindingInfo(
    public val sequence: KeySequence,
    public val actionId: ActionId,
    public val notation: String,
)

/**
 * Introspection data of a scope.
 *
 * @property id identifier of the scope.
 * @property parentId parent scope, or null for the root scope.
 * @property bindings bindings of the scope.
 */
public data class ScopeInfo(
    public val id: ScopeId,
    public val parentId: ScopeId?,
    public val bindings: List<BindingInfo>,
)

/**
 * Read only views on a keymap configuration.
 *
 * The runtime exposes the same information for host owned user interfaces
 * without implementing those interfaces itself.
 */
public object KeymapIntrospection {
    /**
     * Describes all scopes of a configuration.
     *
     * @param config configuration to inspect.
     * @return scope descriptions in declaration order.
     */
    public fun scopes(config: KeymapConfig): List<ScopeInfo> = config.scopes.map { scope ->
        ScopeInfo(
            id = scope.id,
            parentId = scope.parentId,
            bindings = scope.bindings.map { binding ->
                BindingInfo(
                    sequence = binding.sequence,
                    actionId = binding.actionId,
                    notation = binding.sequence.toNotation(),
                )
            },
        )
    }

    /**
     * Describes one scope of a configuration.
     *
     * @param config configuration to inspect.
     * @param scopeId identifier of the scope.
     * @return scope description, or null when the scope is not declared.
     */
    public fun scope(config: KeymapConfig, scopeId: ScopeId): ScopeInfo? =
        scopes(config).firstOrNull { it.id == scopeId }

    /**
     * Lists the sequences that continue the given prefix.
     *
     * The deepest active scope that declares a continuation wins, exactly like
     * during resolution.
     *
     * @param config configuration to inspect.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param prefix strokes that were already matched.
     * @return candidate continuation sequences.
     */
    public fun continuations(
        config: KeymapConfig,
        scopePath: ScopePath,
        prefix: KeySequence,
    ): List<KeySequence> {
        val matched = prefix.strokes
        scopePath.ids.asReversed().forEach { scopeId ->
            val scope = config.scope(scopeId) ?: return@forEach
            val candidates = scope.bindings
                .filter { it.sequence.strokes.size > matched.size }
                .filter { it.sequence.strokes.take(matched.size) == matched }
                .map { it.sequence }
            if (candidates.isNotEmpty()) {
                return candidates
            }
        }
        return emptyList()
    }
}
