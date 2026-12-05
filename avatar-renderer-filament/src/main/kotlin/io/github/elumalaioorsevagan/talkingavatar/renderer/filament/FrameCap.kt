package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

/**
 * Frame cap that keeps the *average* rate at the target on any refresh rate. Skipping vsyncs that
 * arrive earlier than "last frame + interval" would give 45 fps on a 90 Hz panel for a 60 fps cap
 * (every second vsync). Here the deadline advances by the interval, not to the frame time, so on
 * 90 Hz two of every three vsyncs render (60 fps), and on 120 Hz every second one.
 */
internal object FrameCap {
    /** Vsync timestamps jitter; accept a frame up to this much before its deadline. */
    const val SLACK_NANOS = 2_000_000L

    fun shouldRender(frameTimeNanos: Long, nextDueNanos: Long): Boolean =
        nextDueNanos == 0L || frameTimeNanos >= nextDueNanos - SLACK_NANOS

    fun nextDue(frameTimeNanos: Long, nextDueNanos: Long, intervalNanos: Long): Long {
        val next = if (nextDueNanos == 0L) frameTimeNanos + intervalNanos else nextDueNanos + intervalNanos
        // Fell behind (pause, slow frame): restart from now instead of bursting to catch up.
        return if (next < frameTimeNanos) frameTimeNanos + intervalNanos else next
    }
}
