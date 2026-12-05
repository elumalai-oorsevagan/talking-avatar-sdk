package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import kotlin.math.exp
import kotlin.math.floor
import kotlin.random.Random

/**
 * Smooth 1D gradient (Perlin-style) noise. Deterministic for a seed; output roughly in `-1f..1f`,
 * continuous with continuous first derivative. Period 256 units.
 */
internal class SmoothNoise(random: Random) {
    private val gradients = FloatArray(256) { random.nextFloat() * 2f - 1f }

    fun sample(x: Double): Float {
        val fl = floor(x)
        val i = fl.toInt()
        val t = (x - fl).toFloat()
        val g0 = gradients[i and 255]
        val g1 = gradients[(i + 1) and 255]
        val n0 = g0 * t
        val n1 = g1 * (t - 1f)
        val fade = t * t * t * (t * (t * 6f - 15f) + 10f)
        // 1D gradient noise peaks at ±0.5; scale to about ±1.
        return (n0 + (n1 - n0) * fade) * 2f
    }
}

/**
 * Frame-rate independent exponential approach of [current] towards [target] with time constant
 * [tauSec] (63 % of the way after `tau`).
 */
internal fun approach(current: Float, target: Float, dtSec: Float, tauSec: Float): Float {
    if (tauSec <= 0f || dtSec <= 0f) return if (dtSec <= 0f) current else target
    return current + (target - current) * (1f - exp(-dtSec / tauSec))
}

internal fun Random.range(min: Float, max: Float): Float = min + nextFloat() * (max - min)
