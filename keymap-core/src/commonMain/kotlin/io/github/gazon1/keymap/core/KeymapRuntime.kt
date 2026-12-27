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
     * The host advances the monotonic clock with [advanceTime] before it submits
     * an event whose timestamp is at or beyond the deadline of a pending
     * sequence. The runtime resolves the expired sequence itself when the host
     * did not, and reports the outcome together with the result of the current
     * event.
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
     * The host calls this method with its own monotonic clock, either from a
     * timer or before it submits an event at or beyond the deadline. The
     * runtime never reads a clock itself.
     *
     * @param nowMillis current monotonic time in milliseconds.
     * @return resolution of the expired sequence, or [KeymapResult.Unmatched]
     *   when nothing expired.
     */
    public fun advanceTime(nowMillis: Long): KeymapResult

    /**
     * Cancels pending input at the request of the host.
     *
     * The host calls this method when the pending sequence became irrelevant,
     * for example when the focused element disappeared. The cancelled event
     * stays available to the regular input handling: the cancellation never
     * claims an event.
     *
     * @return [KeymapResult.Cancelled] when pending input was cancelled, or
     *   [KeymapResult.Unmatched] when nothing was pending.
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
