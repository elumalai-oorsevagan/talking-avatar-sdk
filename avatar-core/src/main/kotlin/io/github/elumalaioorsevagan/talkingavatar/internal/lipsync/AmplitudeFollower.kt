package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import kotlin.math.log10

/**
 * Mode B: mouth driven by audio loudness (LLD §4.4). **Approximate**: it opens the jaw with the
 * level of the sound, it does not know which phoneme is spoken.
 *
 * Level (linear RMS, 0..1 of full scale) → dBFS → noise gate with 3 dB hysteresis → normalised
 * between the gate threshold and [FULL_OPEN_DBFS] → times [sensitivity].
 */
internal class AmplitudeFollower(
    private val silenceThresholdDb: Float,
    private val sensitivity: Float,
) {
    private var gateOpen = false

    /** Normalised openness 0..1 for linear RMS [level]; negative level means "unknown" → 0. */
    fun openness(level: Float): Float {
        if (level <= 0f) { gateOpen = false; return 0f }
        val db = 20f * log10(level)
        gateOpen = if (gateOpen) db > silenceThresholdDb else db > silenceThresholdDb + HYSTERESIS_DB
        if (!gateOpen) return 0f
        val v = (db - silenceThresholdDb) / (FULL_OPEN_DBFS - silenceThresholdDb)
        return (v * sensitivity).coerceIn(0f, 1f)
    }

    /** Writes the mouth pose for [openness] into [out] (overwritten). */
    fun pose(openness: Float, out: FloatArray) {
        out.fill(0f)
        if (openness <= 0f) return
        out[Blendshape.JawOpen.ordinal] = 0.7f * openness
        out[Blendshape.MouthLowerDownLeft.ordinal] = 0.2f * openness
        out[Blendshape.MouthLowerDownRight.ordinal] = 0.2f * openness
        out[Blendshape.MouthStretchLeft.ordinal] = 0.1f * openness
        out[Blendshape.MouthStretchRight.ordinal] = 0.1f * openness
        // Loud peaks round the lips a little so it doesn't read as a single hinge.
        out[Blendshape.MouthFunnel.ordinal] = 0.25f * (openness - 0.5f).coerceAtLeast(0f)
    }

    internal companion object {
        const val HYSTERESIS_DB = 3f
        const val FULL_OPEN_DBFS = -12f
    }
}
