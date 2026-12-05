package io.github.elumalaioorsevagan.talkingavatar.audio

import kotlin.math.sqrt

/**
 * RMS level per 10 ms window, computed when PCM is written and looked up by playback position
 * (LLD §4.4). Written by the audio thread, read by the main thread every frame; access is
 * synchronised (the critical sections are tiny).
 */
internal class LevelEnvelope(sampleRate: Int, private val channels: Int) {
    val windowFrames: Int = maxOf(1, sampleRate / 100)
    private val frameRate = sampleRate
    private var levels = FloatArray(1024)
    private var count = 0
    private var sumSquares = 0.0
    private var framesInWindow = 0

    /** Adds interleaved 16-bit samples ([sampleCount] values, a whole number of frames). */
    fun add(samples: ShortArray, sampleCount: Int) {
        var i = 0
        while (i + channels <= sampleCount) {
            var mixed = 0f
            for (c in 0 until channels) mixed += samples[i + c] / 32768f
            mixed /= channels
            sumSquares += (mixed * mixed).toDouble()
            framesInWindow++
            if (framesInWindow == windowFrames) push()
            i += channels
        }
    }

    /** Closes the last partial window. */
    fun finish() {
        if (framesInWindow > 0) push()
    }

    private fun push() {
        val rms = sqrt(sumSquares / framesInWindow).toFloat()
        synchronized(this) {
            if (count == levels.size) levels = levels.copyOf(levels.size * 2)
            levels[count++] = rms
        }
        sumSquares = 0.0
        framesInWindow = 0
    }

    /** RMS (0..1) of the window containing [positionMs]; 0 past the end or before the start. */
    fun levelAt(positionMs: Long): Float {
        if (positionMs < 0) return 0f
        val index = (positionMs * frameRate / 1000 / windowFrames).toInt()
        synchronized(this) {
            return if (index < count) levels[index] else 0f
        }
    }

    val windowCount: Int get() = synchronized(this) { count }
}
