package io.github.gazon1.keymap.core

/**
 * Result of matching one stroke against a configuration.
 *
 * @property scopeId deepest scope that declared a matching binding.
 * @property actionId action of the complete binding, or null when the matched
 *   prefix is only the beginning of a longer sequence.
 * @property hasLongerCandidates whether longer sequences continue the matched prefix.
 */
public data class KeymapMatch(
    public val scopeId: ScopeId,
    public val actionId: ActionId?,
    public val hasLongerCandidates: Boolean,
)

/**
 * Stateless resolution of key strokes against an immutable configuration.
 *
 * The resolver owns no state. It maps the strokes that were matched so far,
 * the next stroke, and the active scope path to the bindings of the deepest
 * scope that declares a candidate. Ancestors are considered only when a scope
 * closer to the leaf declares no candidate at all.
 *
 * The runtime resolves every stroke of a sequence against the whole active
 * path. A caller that wants to keep a sequence inside a single scope passes
 * that scope as [KeymapResolver.resolve] `ownerScopeId`.
 *
 * Example:
 *
 *     val match = KeymapResolver.resolve(
 *         config = config,
 *         scopePath = ScopePath(listOf(ScopeId("global"))),
 *         matchedStrokes = emptyList(),
 *         stroke = KeyStroke(KeyId.named("ENTER")),
 *     )
 *     match?.actionId // action bound to Enter in the deepest active scope
 */
public object KeymapResolver {
    /**
     * Matches one stroke against the configuration.
     *
     * @param config configuration to resolve against.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param matchedStrokes strokes that were matched before the given stroke.
     * @param stroke stroke to match.
     * @param ownerScopeId scope that owns the sequence, when the caller wants
     *   to restrict the search to that scope. Without it the search covers the
     *   whole active path, from the leaf scope to the root scope.
     * @return the match of the deepest scope that declares a candidate, or null
     *   when no scope of the path declares one.
     */
    public fun resolve(
        config: KeymapConfig,
        scopePath: ScopePath,
        matchedStrokes: List<KeyStroke>,
        stroke: KeyStroke,
        ownerScopeId: ScopeId? = null,
    ): KeymapMatch? {
        val searchedScopeIds =
            if (ownerScopeId == null) scopePath.ids.asReversed() else listOf(ownerScopeId)
        searchedScopeIds.forEach { scopeId ->
            val scope = config.scope(scopeId) ?: return@forEach
            val candidates = scope.bindings.filter { binding ->
                binding.sequence.strokes.size > matchedStrokes.size &&
                    binding.sequence.strokes.take(matchedStrokes.size) == matchedStrokes &&
                    binding.sequence.strokes[matchedStrokes.size] == stroke
            }
            if (candidates.isEmpty()) {
                return@forEach
            }
            val expectedSize = matchedStrokes.size + 1
            val complete = candidates.firstOrNull { it.sequence.strokes.size == expectedSize }
            val longer = candidates.any { it.sequence.strokes.size > expectedSize }
            return KeymapMatch(scopeId, complete?.actionId, longer)
        }
        return null
    }

    /**
     * Lists the sequences that continue the given prefix.
     *
     * The deepest scope that declares a continuation wins, exactly like during
     * resolution.
     *
     * @param config configuration to inspect.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param matchedStrokes strokes that were matched already.
     * @return candidate continuation sequences.
     */
    public fun continuations(
        config: KeymapConfig,
        scopePath: ScopePath,
        matchedStrokes: List<KeyStroke>,
    ): List<KeySequence> {
        scopePath.ids.asReversed().forEach { scopeId ->
            val scope = config.scope(scopeId) ?: return@forEach
            val candidates = scope.bindings
                .filter { binding ->
                    binding.sequence.strokes.size > matchedStrokes.size &&
                        binding.sequence.strokes.take(matchedStrokes.size) == matchedStrokes
                }
                .map { it.sequence }
            if (candidates.isNotEmpty()) {
                return candidates
            }
        }
        return emptyList()
    }

    /**
     * Finds the action of a complete binding of the given sequence.
     *
     * Only the scope that owns the pending sequence is inspected: the scope
     * precedence of the contract lets a deeper scope win the whole sequence,
     * so a complete binding of an ancestor scope does not replace it.
     *
     * @param config configuration to inspect.
     * @param scopeId scope that owns the pending sequence.
     * @param sequence sequence that was matched already.
     * @return action of the complete binding, or null when the sequence is not
     *   bound in the scope.
     */
    public fun fallbackAction(
        config: KeymapConfig,
        scopeId: ScopeId,
        sequence: KeySequence,
    ): ActionId? =
        config.scope(scopeId)
            ?.bindings
            ?.firstOrNull { it.sequence == sequence }
            ?.actionId
}
