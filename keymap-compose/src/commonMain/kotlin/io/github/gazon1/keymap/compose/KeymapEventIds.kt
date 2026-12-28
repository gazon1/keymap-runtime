package io.github.gazon1.keymap.compose

import io.github.gazon1.keymap.core.InputEventId
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Source of the input event identifiers of the Compose adapter.
 *
 * The identifiers are shared by every bridge of the process. A runtime that
 * remembers the identifiers of the recent events therefore never rejects the
 * first event of a new attachment as a duplicate, even when the attachment
 * follows a detach of the same runtime.
 *
 * The identifiers grow monotonically and are never reused. The counter is
 * atomic because bridges of different windows may live on different threads,
 * while the runtime itself stays single-thread confined.
 */
@OptIn(ExperimentalAtomicApi::class)
internal object KeymapEventIds {
    private val counter: AtomicLong = AtomicLong(0L)

    /**
     * Next identifier of the process.
     *
     * @return identifier that was never used before.
     */
    fun next(): InputEventId = InputEventId(counter.addAndFetch(1L))
}
