package io.github.gazon1.keymap.core

/**
 * Outcome of processing one input event.
 *
 * The [claimed] flag always describes the *current* input event: only results
 * that resolved or extended a sequence claim the event. Results produced by
 * [KeymapRuntime.advanceTime] describe a timeout resolution and never consume
 * an event. The same holds for the timeout that [KeymapRuntime.process] resolves
 * when the host did not advance the time before the event: such a result
 * describes the timeout of the expired sequence, not the current event.
 */
public sealed interface KeymapResult {
    /** Whether the current input event was claimed by the runtime. */
    public val claimed: Boolean

    /** The event did not match any binding and remains available to normal input handling. */
    public data object Unmatched : KeymapResult {
        override val claimed: Boolean get() = false
    }

    /**
     * A prefix was matched and the runtime waits for a continuation.
     *
     * @property sequence strokes matched so far.
     * @property deadlineMillis monotonic time at which the pending sequence expires.
     */
    public data class Pending(
        public val sequence: KeySequence,
        public val deadlineMillis: Long,
    ) : KeymapResult {
        override val claimed: Boolean get() = true
    }

    /**
     * A binding was resolved.
     *
     * @property actionId action to dispatch.
     * @property matchedSequence strokes that matched the binding.
     */
    public data class Resolved(
        public val actionId: ActionId,
        public val matchedSequence: KeySequence,
    ) : KeymapResult {
        override val claimed: Boolean get() = true
    }

    /**
     * Pending input was cancelled.
     *
     * @property reason why the pending input was cancelled.
     * @property fallbackActionId action of the previously claimed shorter binding, if any.
     */
    public data class Cancelled(
        public val reason: CancelReason,
        public val fallbackActionId: ActionId? = null,
    ) : KeymapResult {
        override val claimed: Boolean get() = false
    }

    /**
     * The event could not be processed.
     *
     * @property reason why the event was rejected.
     */
    public data class InvalidInput(public val reason: InvalidInputReason) : KeymapResult {
        override val claimed: Boolean get() = false
    }

    /**
     * The host context changed: pending input was cancelled before the current
     * event was processed.
     *
     * @property cancellation description of the cancelled pending input.
     * @property current result of processing the current event against an empty sequence state.
     */
    public data class ContextChanged(
        public val cancellation: Cancelled,
        public val current: KeymapResult,
    ) : KeymapResult {
        override val claimed: Boolean get() = current.claimed
    }
}

/**
 * Reason why pending input was cancelled.
 *
 * The reason describes the *previous* pending sequence. It never describes the
 * current input event, whose consumption is always reported by
 * [KeymapResult.claimed].
 */
public enum class CancelReason {
    /** The host cancelled the pending sequence explicitly. */
    HOST_REQUEST,

    /** The host changed the context identity or the active scope path. */
    CONTEXT_CHANGED,

    /** A new configuration was published. */
    CONFIG_REPLACED,

    /** The deadline expired and no complete binding could be resolved. */
    TIMEOUT_WITHOUT_FALLBACK,

    /** The continuation did not match any binding of the pending sequence. */
    INVALID_CONTINUATION,
}

/** Reason why an input event was rejected. */
public enum class InvalidInputReason {
    INVALID_SCOPE_PATH,
    DUPLICATE_EVENT_ID,
}
