package io.github.gazon1.keymap.core

/**
 * State of a sequence that is waiting for a continuation.
 *
 * @property sequence strokes matched so far.
 * @property scopePath scope path the sequence was started in.
 * @property scopeId deepest scope that matched the pending prefix.
 * @property deadlineMillis monotonic time at which the sequence expires.
 */
public data class PendingSequence(
    public val sequence: KeySequence,
    public val scopePath: ScopePath,
    public val scopeId: ScopeId,
    public val deadlineMillis: Long,
)

/**
 * Resolves key input against an immutable keymap configuration.
 *
 * The runtime is single-thread confined: the host serializes event, time,
 * cancellation, and configuration calls. Calls are not thread-safe and no
 * cross-thread guarantee is provided.
 */
public interface KeymapRuntime {
    /**
     * Processes one normalized key-down event.
     *
     * The host calls [advanceTime] with the current monotonic time before it
     * submits the event, so that an expired pending sequence is resolved
     * before the new event is processed. When the host does not advance the
     * clock, the runtime still expires a pending sequence whose deadline has
     * passed, but it does not submit the current event afterwards: the event
     * is neither claimed nor replayed.
     *
     * @param input normalized key press.
     * @param scopePath root-to-leaf path of the currently active scopes.
     * @param context opaque host context identity.
     * @param nowMillis current monotonic time in milliseconds.
     * @return result describing whether the event was claimed and what happened.
     */
    public fun process(
        input: KeyInput,
        scopePath: ScopePath,
        context: ContextId,
        nowMillis: Long,
    ): KeymapResult

    /**
     * Advances the runtime clock and resolves an expired pending sequence.
     *
     * @param nowMillis current monotonic time in milliseconds.
     * @return resolution of the expired sequence, or [KeymapResult.Unmatched].
     */
    public fun advanceTime(nowMillis: Long): KeymapResult

    /**
     * Cancels pending input at the request of the host.
     *
     * @return [KeymapResult.Cancelled] when pending input was cancelled.
     */
    public fun cancel(): KeymapResult

    /**
     * Validates a candidate configuration and publishes it when it is valid.
     *
     * A successful replacement cancels pending input. A rejected replacement
     * keeps the active configuration and the pending state untouched.
     *
     * @param config candidate configuration.
     * @return diagnostics of the candidate configuration.
     */
    public fun replaceConfig(config: KeymapConfig): ValidationResult

    /** Monotonically increasing version of the active configuration. */
    public val configVersion: Long

    /** The active configuration snapshot. */
    public val activeConfig: KeymapConfig

    /** The pending sequence, if the runtime waits for a continuation. */
    public val pending: PendingSequence?

    /**
     * Sequences that would continue the pending sequence.
     *
     * The result is empty when no sequence is pending. It is meant for
     * which-key style user interfaces built by the host application.
     *
     * @return candidate continuation sequences.
     */
    public fun continuationCandidates(): List<KeySequence>
}
