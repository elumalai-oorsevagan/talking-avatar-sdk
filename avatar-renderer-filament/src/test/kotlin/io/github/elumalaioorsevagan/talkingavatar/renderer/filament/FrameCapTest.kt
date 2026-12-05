package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameCapTest {
    /** Simulates [seconds] of vsyncs at [hz] with a [capFps] cap; returns rendered frames per second. */
    private fun fps(hz: Double, capFps: Int, seconds: Int = 10, pauseAtSec: Double? = null): Double {
        val vsync = 1e9 / hz
        val interval = 1_000_000_000L / capFps
        var due = 0L
        var rendered = 0
        var t = 1_000_000_000.0
        val end = t + seconds * 1e9
        while (t < end) {
            val now = t.toLong()
            if (FrameCap.shouldRender(now, due)) {
                due = FrameCap.nextDue(now, due, interval)
                rendered++
            }
            t += vsync
            if (pauseAtSec != null && t >= 1e9 + pauseAtSec * 1e9 && t < 1e9 + pauseAtSec * 1e9 + vsync) t += 2e9
        }
        return rendered / seconds.toDouble()
    }

    @Test fun `60 fps cap renders 60 fps on 60, 90 and 120 Hz`() {
        assertEquals(60.0, fps(60.0, 60), 1.0)
        assertEquals(60.0, fps(90.0, 60), 1.0)
        assertEquals(60.0, fps(120.0, 60), 1.0)
    }

    @Test fun `lower caps and throttled intervals hold their average`() {
        assertEquals(30.0, fps(90.0, 30), 1.0)
        assertEquals(30.0, fps(120.0, 30), 1.0)
        assertEquals(45.0, fps(90.0, 45), 1.0)
    }

    @Test fun `cap above refresh rate renders every vsync`() {
        assertEquals(60.0, fps(60.0, 120), 1.0)
    }

    @Test fun `after a pause it does not burst to catch up`() {
        val interval = 16_666_666L
        val due = FrameCap.nextDue(10_000_000_000L, 1_000_000_000L, interval)
        assertEquals(10_000_000_000L + interval, due)
    }
}
