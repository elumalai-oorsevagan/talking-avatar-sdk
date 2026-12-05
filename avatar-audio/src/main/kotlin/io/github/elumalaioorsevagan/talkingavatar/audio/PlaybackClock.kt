package io.github.elumalaioorsevagan.talkingavatar.audio

/**
 * Turns AudioTrack readings into a monotonic "frames heard" position (LLD §5 AudioClock).
 *
 * Prefers `AudioTrack.getTimestamp` (frame + the system time it was presented), extrapolated to
 * now, because it accounts for output latency including Bluetooth. Falls back to the playback
 * head position, unwrapping its unsigned 32-bit counter. The result never goes backwards and
 * never exceeds what has been written. Pure logic: the engine feeds it readings.
 */
internal class PlaybackClock(private val sampleRate: Int) {
    private var lastFrames = 0L
    private var lastRawHead = 0L
    private var headWraps = 0L

    /** @param tsFrame/tsNanos latest timestamp, or tsFrame < 0 when none is available. */
    fun update(
        nowNanos: Long,
        tsFrame: Long,
        tsNanos: Long,
        rawHeadPosition: Int,
        writtenFrames: Long,
        running: Boolean,
    ): Long {
        val head = unwrapHead(rawHeadPosition)
        val candidate = if (tsFrame > 0) {
            if (running) tsFrame + ((nowNanos - tsNanos).coerceAtLeast(0) * sampleRate / 1_000_000_000L) else tsFrame
        } else {
            head
        }
        val clamped = candidate.coerceAtMost(writtenFrames)
        if (clamped > lastFrames) lastFrames = clamped
        return lastFrames
    }

    private fun unwrapHead(raw: Int): Long {
        val unsigned = raw.toLong() and 0xFFFF_FFFFL
        if (unsigned < lastRawHead && lastRawHead - unsigned > 0x8000_0000L) headWraps++
        lastRawHead = unsigned
        return unsigned + (headWraps shl 32)
    }

    val frames: Long get() = lastFrames

    fun framesToMs(frames: Long): Long = frames * 1000 / sampleRate
}
