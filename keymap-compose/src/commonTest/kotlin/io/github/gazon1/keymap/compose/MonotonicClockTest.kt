package io.github.gazon1.keymap.compose

import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

class MonotonicClockTest {
    @Test
    fun `should measure every reading against the same mark`() {
        val source = FakeTimeSource()
        val clock = MonotonicClock(source)

        source.elapsedMillis = 250L
        clock.nowMillis() shouldBe 250L
        source.elapsedMillis = 1_000L
        clock.nowMillis() shouldBe 1_000L
        source.markCount shouldBe 1
    }

    @Test
    fun `should never go backwards`() {
        val clock = MonotonicClock(FakeTimeSource())

        clock.nowMillis() shouldBe 0L
        clock.nowMillis() shouldBe 0L
    }

    @Test
    fun `should expose a monotonic public clock`() {
        val first = monotonicNowMillis()
        val second = monotonicNowMillis()

        second shouldBeGreaterThanOrEqual first
    }
}

/**
 * Time source whose elapsed time is controlled by the test.
 *
 * A mark reports the time that elapsed since the mark was created, so a clock
 * that takes a new mark for every reading would always report zero.
 */
private class FakeTimeSource : TimeSource {
    var elapsedMillis: Long = 0L
    var markCount: Int = 0

    override fun markNow(): TimeMark {
        markCount += 1
        val start = elapsedMillis
        return object : TimeMark {
            override fun elapsedNow(): Duration = (elapsedMillis - start).milliseconds
        }
    }
}
