package io.github.gazon1.keymap.compose

import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Monotonic clock that measures every reading against one mark.
 *
 * The mark is taken when the clock is created, so a reading is the time that
 * elapsed since that moment. A clock that took a new mark for every reading
 * would report a duration close to zero every time.
 *
 * @param timeSource source of the monotonic mark.
 */
internal class MonotonicClock(private val timeSource: TimeSource) {
    private val mark: TimeMark = timeSource.markNow()

    /**
     * Milliseconds elapsed since this clock was created.
     *
     * @return elapsed milliseconds of the monotonic source.
     */
    fun nowMillis(): Long = mark.elapsedNow().inWholeMilliseconds
}
