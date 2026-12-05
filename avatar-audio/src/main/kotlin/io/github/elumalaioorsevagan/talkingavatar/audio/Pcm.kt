package io.github.elumalaioorsevagan.talkingavatar.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** PCM helpers. All output is interleaved 16-bit signed, native order arrays. */
internal object Pcm {
    /** Little-endian 16-bit bytes → shorts. Returns the number of samples written into [out]. */
    fun bytesToShorts(src: ByteArray, offset: Int, length: Int, out: ShortArray): Int {
        val n = length / 2
        ByteBuffer.wrap(src, offset, n * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out, 0, n)
        return n
    }

    /** Float PCM (-1..1) → 16-bit, clipping. */
    fun floatToShort(v: Float): Short = (v.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

    /**
     * Mixes [channels] interleaved channels down to mono in place; returns the new sample count.
     * Used for sources with more than 2 channels, which AudioTrack output for speech doesn't need.
     */
    fun downmixToMono(samples: ShortArray, count: Int, channels: Int): Int {
        val frames = count / channels
        for (f in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) sum += samples[f * channels + c]
            samples[f] = (sum / channels).toShort()
        }
        return frames
    }
}

/**
 * Re-frames arbitrary byte chunks of little-endian PCM16 into whole frames, carrying the partial
 * frame at the end of a chunk over to the next one (network chunks rarely align to frames).
 */
internal class PcmFramer(channels: Int) {
    private val frameBytes = 2 * channels
    private var pending = ByteArray(0)
    private var pendingSize = 0
    private var shorts = ShortArray(4096)

    suspend fun push(chunk: ByteArray, length: Int, emit: suspend (ShortArray, Int) -> Unit) {
        val total = pendingSize + length
        if (pending.size < total) pending = pending.copyOf(maxOf(total, pending.size * 2))
        System.arraycopy(chunk, 0, pending, pendingSize, length)
        val usable = total - total % frameBytes
        if (usable > 0) {
            if (shorts.size < usable / 2) shorts = ShortArray(usable / 2)
            val count = Pcm.bytesToShorts(pending, 0, usable, shorts)
            emit(shorts, count)
            System.arraycopy(pending, usable, pending, 0, total - usable)
        }
        pendingSize = total - usable
    }
}
