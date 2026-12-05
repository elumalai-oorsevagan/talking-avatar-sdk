package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClosureMonitorTest {
    private val open = AvatarPose().apply { this[Blendshape.JawOpen] = 0.6f }
    private val closed = AvatarPose().apply { this[Blendshape.MouthPressLeft] = 0.55f; this[Blendshape.JawOpen] = 0.03f }

    private fun timeline(vararg e: Pair<Long, Viseme>) = VisemeTimeline(e.map { VisemeEvent(it.first, it.second) })

    /** Feeds frames every 16 ms; [closedAt] says when the rendered mouth is closed. */
    private fun ClosureMonitor.run(t: VisemeTimeline, untilMs: Long, closedAt: (Long) -> Boolean) {
        var pos = 0L
        while (pos <= untilMs) { onFrame(t, pos, if (closedAt(pos)) closed else open); pos += 16 }
    }

    @Test fun `on-time and late closures give their delta`() {
        val t = timeline(0L to Viseme.SIL, 200L to Viseme.PP, 300L to Viseme.AA, 600L to Viseme.PP, 700L to Viseme.AA)
        val m = ClosureMonitor()
        // first closure drawn from 192 ms (8 ms early), second from 640 ms (40 ms late)
        m.run(t, 900) { it in 192L..290L || it in 640L..690L }
        val s = m.current
        assertEquals(2, s.measured)
        assertEquals(0, s.missed)
        assertEquals(-8L + 40L, s.sumDeltaMs)
        assertEquals(40L, s.maxAbsDeltaMs)
        assertEquals(40L, s.lastDeltaMs)
        assertEquals(16f, s.meanDeltaMs, 0f)
    }

    @Test fun `a closure that never renders is a miss, and FF is not measured`() {
        val t = timeline(0L to Viseme.SIL, 200L to Viseme.FF, 300L to Viseme.AA, 500L to Viseme.PP, 600L to Viseme.AA)
        val m = ClosureMonitor()
        m.run(t, 900) { false }
        assertEquals(0, m.current.measured)
        assertEquals(1, m.current.missed)
        assertNull(m.current.lastDeltaMs)
    }

    @Test fun `closed lips long before the event do not count`() {
        val t = timeline(0L to Viseme.PP, 50L to Viseme.AA, 400L to Viseme.PP, 500L to Viseme.AA)
        val m = ClosureMonitor()
        // Mouth closed at the start (first event, measured at 0), then open until 400 → second closes at 400.
        m.run(t, 700) { it < 40 || it in 400L..480L }
        assertEquals(2, m.current.measured)
        assertEquals(0L, m.current.maxAbsDeltaMs)
    }

    @Test fun `a new timeline resets the stats and streamed events are measured`() {
        val m = ClosureMonitor()
        val a = timeline(0L to Viseme.SIL, 100L to Viseme.PP)
        m.run(a, 300) { it >= 112 }
        assertEquals(1, m.current.measured)
        val b = timeline(0L to Viseme.SIL)
        m.onFrame(b, 0, open)
        assertEquals(0, m.current.measured)
        b.append(VisemeEvent(300, Viseme.PP)) // arrives while playing
        var pos = 16L
        while (pos <= 500) { m.onFrame(b, pos, if (pos >= 304) closed else open); pos += 16 }
        assertEquals(1, m.current.measured)
        assertEquals(4L, m.current.lastDeltaMs)
    }
}
