package io.github.gazon1.keymap.core

/**
 * Default [KeymapRuntime] implementation.
 *
 * The runtime owns exactly one immutable configuration snapshot at a time. An
 * event is always processed against one snapshot, and a replacement is
 * published synchronously.
 *
 * The runtime owns its snapshot: the configuration is copied on construction
 * and on every replacement, so later mutations of the collections the caller
 * passed in cannot change the active configuration.
 *
 * @param config initial configuration; it is copied and validated on construction.
 * @throws IllegalArgumentException when the initial configuration is invalid.
 */
public class DefaultKeymapRuntime(config: KeymapConfig) : KeymapRuntime {
    private var config: KeymapConfig
    private var version: Long = 1L
    private var pendingState: PendingState? = null
    private val seenEventIds: LinkedHashSet<InputEventId> = LinkedHashSet()

    init {
        // The configuration is validated before it is copied: a copy of an
        // invalid configuration can fail in a constructor, and an invalid
        // configuration must be reported, not thrown.
        val validation = KeymapValidator.validate(config)
        require(validation.isValid) {
            "Initial configuration is invalid: " + validation.errors.joinToString { it.message }
        }
        this.config = config.ownedCopy()
    }

    override val configVersion: Long get() = version

    override val activeConfig: KeymapConfig get() = config.ownedCopy()

    override val pending: PendingSequence? get() = pendingState?.let {
        PendingSequence(
            sequence = it.sequence.ownedCopy(),
            scopePath = it.scopePath.ownedCopy(),
            scopeId = it.scopeId,
            deadlineMillis = it.deadlineMillis,
        )
    }

    override fun process(
        input: KeyInput,
        scopePath: ScopePath,
        context: ContextId,
        nowMillis: Long,
    ): KeymapResult {
        if (input.isRepeat) {
            return KeymapResult.Unmatched
        }
        if (!rememberEvent(input.eventId)) {
            return KeymapResult.InvalidInput(InvalidInputReason.DUPLICATE_EVENT_ID)
        }
        if (!isValidScopePath(scopePath)) {
            return KeymapResult.InvalidInput(InvalidInputReason.INVALID_SCOPE_PATH)
        }

        val pending = pendingState
        if (pending != null && (pending.context != context || pending.scopePath != scopePath)) {
            // A change of the host state cancels the pending sequence before
            // the deadline of that sequence is considered: the fallback of a
            // sequence that belongs to the previous context is never
            // dispatched after the host changed the context or the scope
            // path.
            pendingState = null
            val current = resolve(input.stroke, scopePath, context, null, nowMillis)
            return KeymapResult.ContextChanged(
                cancellation = KeymapResult.Cancelled(CancelReason.CONTEXT_CHANGED),
                current = current,
            )
        }
        if (pending != null && nowMillis >= pending.deadlineMillis) {
            // The host did not advance the time before the event, so the
            // expired sequence is resolved here. The result is the same as
            // the result of advanceTime: a shorter complete binding resolves
            // its action, a prefix without one is cancelled.
            pendingState = null
            return timeoutResult(pending)
        }

        return resolve(input.stroke, scopePath, context, pending, nowMillis)
    }

    override fun advanceTime(nowMillis: Long): KeymapResult {
        val pending = pendingState ?: return KeymapResult.Unmatched
        if (nowMillis < pending.deadlineMillis) {
            return KeymapResult.Unmatched
        }
        pendingState = null
        return timeoutResult(pending)
    }

    override fun cancel(): KeymapResult {
        if (pendingState == null) {
            return KeymapResult.Unmatched
        }
        pendingState = null
        return KeymapResult.Cancelled(CancelReason.HOST_REQUEST)
    }

    override fun replaceConfig(config: KeymapConfig): ValidationResult {
        // The candidate is validated before it is copied, so an invalid
        // configuration is reported instead of failing in a constructor.
        val validation = KeymapValidator.validate(config)
        if (!validation.isValid) {
            return validation
        }
        this.config = config.ownedCopy()
        version += 1
        pendingState = null
        return validation
    }

    override fun continuationCandidates(): List<KeySequence> {
        val pending = pendingState ?: return emptyList()
        return candidates(pending.scopePath, pending.sequence).map { it.ownedCopy() }
    }

    private fun resolve(
        stroke: KeyStroke,
        scopePath: ScopePath,
        context: ContextId,
        pending: PendingState?,
        nowMillis: Long,
    ): KeymapResult {
        val matchedSoFar = pending?.sequence?.strokes.orEmpty()
        val match = findMatch(scopePath, matchedSoFar, stroke)
        if (match == null) {
            if (pending == null) {
                return KeymapResult.Unmatched
            }
            pendingState = null
            return KeymapResult.Cancelled(
                CancelReason.INVALID_CONTINUATION,
                fallbackActionOf(pending),
            )
        }

        val newSequence = KeySequence(matchedSoFar + stroke.ownedCopy())
        if (match.hasLongerCandidates) {
            val deadline = nowMillis + config.prefixTimeoutMillis
            pendingState = PendingState(
                sequence = newSequence,
                scopePath = scopePath.ownedCopy(),
                scopeId = match.scopeId,
                context = context,
                deadlineMillis = deadline,
            )
            return KeymapResult.Pending(newSequence, deadline)
        }

        pendingState = null
        val actionId =
            requireNotNull(match.actionId) { "A complete match always carries an action" }
        return KeymapResult.Resolved(actionId, newSequence)
    }

    private fun timeoutResult(pending: PendingState): KeymapResult {
        val fallback = fallbackActionOf(pending)
        return if (fallback != null) {
            KeymapResult.Resolved(fallback, pending.sequence)
        } else {
            KeymapResult.Cancelled(CancelReason.TIMEOUT_WITHOUT_FALLBACK)
        }
    }

    private fun fallbackActionOf(pending: PendingState): ActionId? =
        config.scope(pending.scopeId)
            ?.bindings
            ?.firstOrNull { it.sequence == pending.sequence }
            ?.actionId

    private fun findMatch(
        scopePath: ScopePath,
        matchedSoFar: List<KeyStroke>,
        stroke: KeyStroke,
    ): Match? {
        scopePath.ids.asReversed().forEach { scopeId ->
            val scope = config.scope(scopeId) ?: return@forEach
            val candidates = scope.bindings.filter { binding ->
                binding.sequence.strokes.size > matchedSoFar.size &&
                    binding.sequence.strokes.take(matchedSoFar.size) == matchedSoFar &&
                    binding.sequence.strokes[matchedSoFar.size] == stroke
            }
            if (candidates.isEmpty()) {
                return@forEach
            }
            val expectedSize = matchedSoFar.size + 1
            val complete = candidates.firstOrNull { it.sequence.strokes.size == expectedSize }
            val longer = candidates.any { it.sequence.strokes.size > expectedSize }
            return Match(scopeId, complete?.actionId, longer)
        }
        return null
    }

    private fun candidates(scopePath: ScopePath, prefix: KeySequence): List<KeySequence> {
        val matchedSoFar = prefix.strokes
        scopePath.ids.asReversed().forEach { scopeId ->
            val scope = config.scope(scopeId) ?: return@forEach
            val scopeCandidates = scope.bindings.filter { binding ->
                binding.sequence.strokes.size > matchedSoFar.size &&
                    binding.sequence.strokes.take(matchedSoFar.size) == matchedSoFar
            }
            if (scopeCandidates.isNotEmpty()) {
                return scopeCandidates.map { it.sequence }
            }
        }
        return emptyList()
    }

    private fun isValidScopePath(scopePath: ScopePath): Boolean {
        // The host supplies a non-empty root-to-leaf path, so an empty path is
        // invalid and must not be resolved against the configuration.
        if (scopePath.ids.isEmpty()) {
            return false
        }
        var expectedParent: ScopeId? = null
        var isRoot = true
        scopePath.ids.forEach { scopeId ->
            val scope = config.scope(scopeId) ?: return false
            if (isRoot) {
                if (scope.parentId != null) {
                    return false
                }
                isRoot = false
            } else if (scope.parentId != expectedParent) {
                return false
            }
            expectedParent = scopeId
        }
        return true
    }

    private fun rememberEvent(eventId: InputEventId): Boolean {
        if (!seenEventIds.add(eventId)) {
            return false
        }
        while (seenEventIds.size > MAX_TRACKED_EVENT_IDS) {
            val oldest = seenEventIds.first()
            seenEventIds.remove(oldest)
        }
        return true
    }

    private data class PendingState(
        val sequence: KeySequence,
        val scopePath: ScopePath,
        val scopeId: ScopeId,
        val context: ContextId,
        val deadlineMillis: Long,
    )

    private data class Match(
        val scopeId: ScopeId,
        val actionId: ActionId?,
        val hasLongerCandidates: Boolean,
    )

    private companion object {
        const val MAX_TRACKED_EVENT_IDS = 64
    }
}
