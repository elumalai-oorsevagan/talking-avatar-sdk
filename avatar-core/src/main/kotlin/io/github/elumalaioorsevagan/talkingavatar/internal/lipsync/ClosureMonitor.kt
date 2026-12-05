package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import kotlin.math.abs

/**
 * Measures lip-sync timing on what is actually rendered: for every P/B/M ([Viseme.PP]) event at
 * timeline time T, it records the audio-clock time at which the composed pose first shows closed
 * lips (press ≥ [CLOSED_PRESS], jaw ≤ [CLOSED_JAW]) and reports Δ = that time − T.
 *
 * Resolution is one rendered frame (≈ 11–17 ms), because the pose is only evaluated per frame. The
 * clock is the playback engine's, which includes output latency, so Δ is mouth vs. *heard* audio as
 * far as the platform timestamp is accurate. It is not an acoustic measurement.
 *
 * A closure counts from [EARLY_MS] before T; if none is seen by [LATE_MS] after T it is a miss.
 */
internal class ClosureMonitor {
    private var timeline: VisemeTimeline? = null
    private var next = 0
    private var stats = Stats()

    /** Immutable result for the debug snapshot. */
    data class Stats(
        val measured: Int = 0,
        val missed: Int = 0,
        val sumDeltaMs: Long = 0,
        val maxAbsDeltaMs: Long = 0,
        val lastDeltaMs: Long? = null,
    ) {
        val meanDeltaMs: Float get() = if (measured == 0) 0f else sumDeltaMs.toFloat() / measured
    }

    /** Stats for the most recent utterance with visemes (kept after it ends). */
    val current: Stats get() = stats

    fun onFrame(t: VisemeTimeline, rawPositionMs: Long, pose: AvatarPose) {
        if (t !== timeline) { timeline = t; next = 0; stats = Stats() }
        if (rawPositionMs < 0) return
        val closed = pose[Blendshape.MouthPressLeft] >= CLOSED_PRESS && pose[Blendshape.JawOpen] <= CLOSED_JAW
        while (true) {
            while (next < t.size && t.visemeAt(next) != Viseme.PP) next++
            if (next >= t.size) return
            val at = t.timeAt(next)
            when {
                closed && rawPositionMs >= at - EARLY_MS -> { record(rawPositionMs - at); next++; return }
                rawPositionMs > at + LATE_MS -> { stats = stats.copy(missed = stats.missed + 1); next++ } // check the next one too
                else -> return
            }
        }
    }

    private fun record(delta: Long) {
        stats = stats.copy(
            measured = stats.measured + 1,
            sumDeltaMs = stats.sumDeltaMs + delta,
            maxAbsDeltaMs = maxOf(stats.maxAbsDeltaMs, abs(delta)),
            lastDeltaMs = delta,
        )
    }

    internal companion object {
        const val CLOSED_PRESS = 0.45f // 75 % of the PP pose's press
        const val CLOSED_JAW = 0.1f
        const val EARLY_MS = 60L
        const val LATE_MS = 150L
    }
}
