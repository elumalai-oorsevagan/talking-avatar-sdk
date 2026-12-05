package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import kotlin.math.cos
import kotlin.math.sin

/** Minimal column-major 4×4 helpers (Filament convention). */
internal object Mat4 {
    fun identity(out: FloatArray = FloatArray(16)): FloatArray {
        out.fill(0f); out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
        return out
    }

    /** out = a × b (column-major). [out] must not alias [a] or [b]. */
    fun multiply(a: FloatArray, b: FloatArray, out: FloatArray): FloatArray {
        for (c in 0 until 4) for (r in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]
            out[c * 4 + r] = s
        }
        return out
    }

    /**
     * Rotation for avatar-space angles in degrees: yaw > 0 turns towards the avatar's left (+X),
     * pitch > 0 looks up, roll > 0 tilts towards the avatar's left shoulder. R = Ry(yaw)·Rx(−pitch)·Rz(−roll).
     */
    fun rotationYawPitchRoll(yawDeg: Float, pitchDeg: Float, rollDeg: Float, out: FloatArray, tmp: FloatArray, tmp2: FloatArray): FloatArray {
        val y = Math.toRadians(yawDeg.toDouble())
        val p = Math.toRadians(-pitchDeg.toDouble())
        val r = Math.toRadians(-rollDeg.toDouble())
        // Ry
        identity(tmp)
        tmp[0] = cos(y).toFloat(); tmp[8] = sin(y).toFloat(); tmp[2] = -sin(y).toFloat(); tmp[10] = cos(y).toFloat()
        // Rx
        identity(tmp2)
        tmp2[5] = cos(p).toFloat(); tmp2[9] = -sin(p).toFloat(); tmp2[6] = sin(p).toFloat(); tmp2[10] = cos(p).toFloat()
        multiply(tmp, tmp2, out)
        // Rz
        identity(tmp2)
        tmp2[0] = cos(r).toFloat(); tmp2[4] = -sin(r).toFloat(); tmp2[1] = sin(r).toFloat(); tmp2[5] = cos(r).toFloat()
        out.copyInto(tmp)
        return multiply(tmp, tmp2, out)
    }
}
