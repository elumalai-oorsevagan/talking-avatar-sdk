package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent

/**
 * Viseme events on the audio timeline, sampled every frame (LLD §4.3).
 *
 * Between two events the current viseme holds; during the last [COARTICULATION_MS] (or
 * [CLOSURE_COARTICULATION_MS] when the next viseme closes the lips) before the next onset it
 * blends into the next one, so speech looks continuous rather than stepped. Sampling keeps a
 * cursor, so monotonic playback is O(1) per frame; seeking backwards falls back to binary search.
 *
 * Events can be appended while playing (streaming visemes). Main thread only.
 */
internal class VisemeTimeline(initial: List<VisemeEvent> = emptyList()) {
    private var times = LongArray(maxOf(16, initial.size))
    private var visemes = arrayOfNulls<Viseme>(times.size)
    private var weights = FloatArray(times.size)
    var size: Int = 0
        private set
    private var cursor = 0

    /** Dominant viseme at the last [sample] (null before the first event); for the debug panel. */
    var lastDominant: Viseme? = null
        private set

    fun timeAt(i: Int): Long = times[i]
    fun visemeAt(i: Int): Viseme = visemes[i]!!

    init {
        initial.sortedBy { it.timeMs }.forEach { append(it) }
    }

    /** Adds an event; out-of-order events are inserted in time order. */
    fun append(event: VisemeEvent) {
        if (event.timeMs < 0) return
        if (size == times.size) grow()
        var i = size
        while (i > 0 && times[i - 1] > event.timeMs) {
            times[i] = times[i - 1]; visemes[i] = visemes[i - 1]; weights[i] = weights[i - 1]
            i--
        }
        times[i] = event.timeMs; visemes[i] = event.viseme; weights[i] = event.weight.coerceIn(0f, 1f)
        size++
        if (i <= cursor) cursor = 0
    }

    /**
     * Writes the mouth pose at audio time [timeMs] into [out] (full blendshape vector, overwritten).
     * @return true when the dominant viseme at [timeMs] is a lip closure (PP/FF), so the caller can
     *   close the mouth faster than its normal release.
     */
    fun sample(timeMs: Long, out: FloatArray): Boolean {
        out.fill(0f)
        if (size == 0 || timeMs < times[0]) { lastDominant = null; return false }
        val i = indexAt(timeMs)
        var dominant = visemes[i]!!
        addPose(out, dominant, weights[i], 1f)
        if (i + 1 < size) {
            val next = visemes[i + 1]!!
            val window = if (VisemeShapes.isClosure(next)) CLOSURE_COARTICULATION_MS else COARTICULATION_MS
            val segment = times[i + 1] - times[i]
            val w = minOf(window, segment / 2).coerceAtLeast(1L)
            val startBlend = times[i + 1] - w
            if (timeMs > startBlend) {
                val b = smooth(((timeMs - startBlend).toFloat() / w).coerceIn(0f, 1f))
                for (k in out.indices) out[k] *= (1f - b)
                addPose(out, next, weights[i + 1], b)
                if (b > 0.5f) dominant = next
            }
        }
        lastDominant = dominant
        return VisemeShapes.isClosure(dominant)
    }

    /** Index of the last event at or before [timeMs] (caller guarantees `timeMs >= times[0]`). */
    internal fun indexAt(timeMs: Long): Int {
        var c = cursor.coerceIn(0, size - 1)
        if (times[c] > timeMs) c = binarySearch(timeMs)
        while (c + 1 < size && times[c + 1] <= timeMs) c++
        cursor = c
        return c
    }

    private fun binarySearch(timeMs: Long): Int {
        var lo = 0; var hi = size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (times[mid] <= timeMs) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun addPose(out: FloatArray, v: Viseme, weight: Float, scale: Float) {
        val pose = VisemeShapes.POSES[v.ordinal]
        val s = weight * scale
        for (k in out.indices) out[k] += pose[k] * s
    }

    private fun grow() {
        val n = times.size * 2
        times = times.copyOf(n); visemes = visemes.copyOf(n); weights = weights.copyOf(n)
    }

    private fun smooth(x: Float): Float = x * x * (3f - 2f * x)

    internal companion object {
        const val COARTICULATION_MS = 60L
        const val CLOSURE_COARTICULATION_MS = 35L
    }
}
