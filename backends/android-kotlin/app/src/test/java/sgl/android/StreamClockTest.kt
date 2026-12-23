package sgl.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamClockTest {
    @Test
    fun aSoundPlaysForItsLength() {
        val clock = StreamClock(durationMs = 1000, loop = 0, rate = 1f, now = 500)
        assertTrue(clock.isPlaying(500))
        assertTrue(clock.isPlaying(1499))
        assertFalse(clock.isPlaying(1500))
    }

    @Test
    fun loopsAndRateChangeTheLength() {
        val looped = StreamClock(durationMs = 1000, loop = 2, rate = 1f, now = 0)
        assertTrue(looped.isPlaying(2999))
        assertFalse(looped.isPlaying(3000))
        val fast = StreamClock(durationMs = 1000, loop = 0, rate = 2f, now = 0)
        assertTrue(fast.isPlaying(499))
        assertFalse(fast.isPlaying(500))
    }

    @Test
    fun timePausedIsNotPlayed() {
        val clock = StreamClock(durationMs = 1000, loop = 0, rate = 1f, now = 0)
        clock.pause(400)
        assertTrue(clock.isPlaying(60000))
        clock.resume(60000)
        clock.resume(60300)
        assertTrue(clock.isPlaying(60599))
        assertFalse(clock.isPlaying(60600))
    }

    @Test
    fun aSoundThatLoopsForeverPlaysUntilItsLoopIsEnded() {
        val clock = StreamClock(durationMs = 1000, loop = -1, rate = 1f, now = 0)
        assertTrue(clock.isPlaying(3_600_000))
        clock.endLoop(2500)
        assertTrue(clock.isPlaying(2999))
        assertFalse(clock.isPlaying(3000))
    }

    @Test
    fun endingTheLoopNeverMakesASoundLonger() {
        val clock = StreamClock(durationMs = 1000, loop = 1, rate = 1f, now = 0)
        clock.endLoop(300)
        assertFalse(clock.isPlaying(1000))
        val last = StreamClock(durationMs = 1000, loop = 1, rate = 1f, now = 0)
        last.endLoop(1500)
        assertTrue(last.isPlaying(1999))
        assertFalse(last.isPlaying(2000))
    }

    @Test
    fun aSoundOfUnknownLengthIsOverUnlessItLoopsForever() {
        assertFalse(StreamClock(durationMs = 0, loop = 0, rate = 1f, now = 0).isPlaying(0))
        val forever = StreamClock(durationMs = 0, loop = -1, rate = 1f, now = 0)
        assertTrue(forever.isPlaying(1000))
        forever.endLoop(1000)
        assertFalse(forever.isPlaying(1000))
    }
}
