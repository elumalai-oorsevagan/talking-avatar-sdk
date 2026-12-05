package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.ActiveGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The gesture the manager's arbiter has active. Filled each frame; no allocation. */
internal class GestureFrame {
    var active: ActiveGesture? = null
    var durationSec: Float = 1f
    var hasClip: Boolean = false

    fun clear() { active = null; durationSec = 1f; hasClip = false }
}

internal fun interface GestureSource {
    fun read(frame: GestureFrame)
}

/**
 * Gestures (LLD §3.3). Every gesture has a procedural head/face part, so it reads even on models
 * without body animation; when the model has a glTF clip for it, the clip is requested through
 * [AvatarPose.clipGesture] and the renderer plays the body/arms.
 *
 * Time is animation time (starts when the gesture becomes active). A gesture that is interrupted
 * or stopped keeps its procedural part fading out over [FADE_OUT_SEC] while the next one fades in,
 * so there are no head snaps. Nod and HeadShake suppress the idle head noise while they run.
 */
internal class GestureChannel(private val source: GestureSource?) {
    private val frame = GestureFrame()

    private var current: ActiveGesture? = null
    private var currentStart = 0.0
    private var currentDuration = 1f
    private var currentHasClip = false

    private var fading: AvatarGesture? = null
    private var fadingElapsed = 0f
    private var fadingDuration = 1f
    private var fadeStart = 0.0

    /** Updates gesture bookkeeping and sets [AnimationContext.headNoiseScale]; call before the head channel. */
    fun update(ctx: AnimationContext) {
        frame.clear()
        source?.read(frame)
        val next = frame.active
        if (next !== current) {
            current?.let { old ->
                fading = old.gesture
                fadingElapsed = (ctx.timeSec - currentStart).toFloat()
                fadingDuration = currentDuration
                fadeStart = ctx.timeSec
            }
            current = next
            currentStart = ctx.timeSec
        }
        currentDuration = frame.durationSec.coerceAtLeast(0.1f)
        currentHasClip = frame.hasClip
        if (fading != null && ctx.timeSec - fadeStart > FADE_OUT_SEC) fading = null

        var suppress = 0f
        current?.let { if (it.gesture.drivesHead) suppress = envelope((ctx.timeSec - currentStart).toFloat(), currentDuration) }
        ctx.headNoiseScale = 1f - 0.85f * suppress
    }

    fun write(ctx: AnimationContext, pose: AvatarPose) {
        fading?.let { g ->
            val sinceFade = (ctx.timeSec - fadeStart).toFloat()
            val w = 1f - smooth((sinceFade / FADE_OUT_SEC).coerceIn(0f, 1f))
            if (w > 0f) contribute(g, (fadingElapsed + sinceFade).coerceAtMost(fadingDuration), fadingDuration, w, pose)
        }
        val c = current ?: return
        val elapsed = (ctx.timeSec - currentStart).toFloat()
        contribute(c.gesture, elapsed.coerceAtMost(currentDuration), currentDuration, 1f, pose)
        if (currentHasClip) {
            pose.clipGesture = c.gesture
            pose.clipTimeSec = elapsed
        }
    }

    /** Adds gesture [g] at time [t] of [d] seconds, scaled by [w]. */
    private fun contribute(g: AvatarGesture, t: Float, d: Float, w: Float, pose: AvatarPose) {
        val p = (t / d).coerceIn(0f, 1f)
        val env = envelope(t, d) * w
        if (env <= 0f) return
        fun face(shape: Blendshape, v: Float) { pose.weights[shape.ordinal] += v * env }
        when (g) {
            AvatarGesture.Nod -> {
                // Two downward nods; starts and ends level.
                pose.headPitch += -7f * ((1 - cos(2 * PI * 2 * p)) / 2).toFloat() * w
                pose.neckPitch += -2f * ((1 - cos(2 * PI * 2 * p)) / 2).toFloat() * w
            }
            AvatarGesture.HeadShake -> {
                val s = (sin(2 * PI * 1.5 * p) * sin(PI * p)).toFloat()
                pose.headYaw += 10f * s * w
                pose.neckYaw += 3f * s * w
            }
            AvatarGesture.Greeting -> {
                face(Blendshape.MouthSmileLeft, 0.5f); face(Blendshape.MouthSmileRight, 0.5f)
                face(Blendshape.BrowOuterUpLeft, 0.4f); face(Blendshape.BrowOuterUpRight, 0.4f); face(Blendshape.BrowInnerUp, 0.2f)
                pose.headRoll += 6f * env
                pose.headPitch += -4f * (sin(PI * (p / 0.6f).coerceAtMost(1f))).toFloat() * w
            }
            AvatarGesture.Wave -> {
                face(Blendshape.MouthSmileLeft, 0.4f); face(Blendshape.MouthSmileRight, 0.4f)
                face(Blendshape.BrowOuterUpLeft, 0.3f); face(Blendshape.BrowOuterUpRight, 0.3f)
                pose.headRoll += 4f * env
            }
            AvatarGesture.Point -> {
                face(Blendshape.BrowOuterUpLeft, 0.3f); face(Blendshape.BrowOuterUpRight, 0.3f)
                pose.headYaw += -12f * env
                pose.eyeYaw += -10f * env
            }
            AvatarGesture.Shrug -> {
                face(Blendshape.BrowInnerUp, 0.5f); face(Blendshape.BrowOuterUpLeft, 0.5f); face(Blendshape.BrowOuterUpRight, 0.5f)
                face(Blendshape.MouthShrugLower, 0.5f); face(Blendshape.MouthShrugUpper, 0.3f)
                face(Blendshape.MouthFrownLeft, 0.2f); face(Blendshape.MouthFrownRight, 0.2f)
                pose.headRoll += 8f * env
                pose.headPitch += 2f * env
                pose.chestPitch += 3f * env // shoulders up, approximated on the chest joint
            }
            AvatarGesture.ThumbsUp -> {
                face(Blendshape.MouthSmileLeft, 0.6f); face(Blendshape.MouthSmileRight, 0.6f)
                face(Blendshape.CheekSquintLeft, 0.3f); face(Blendshape.CheekSquintRight, 0.3f)
                face(Blendshape.EyeSquintLeft, 0.2f); face(Blendshape.EyeSquintRight, 0.2f)
                pose.headPitch += -5f * ((1 - cos(2 * PI * p)) / 2).toFloat() * w
            }
            AvatarGesture.Explain -> {
                val beat = ((1 - cos(2 * PI * 3 * p)) / 2).toFloat()
                face(Blendshape.BrowInnerUp, 0.35f * beat); face(Blendshape.BrowOuterUpLeft, 0.25f * beat); face(Blendshape.BrowOuterUpRight, 0.25f * beat)
                pose.headYaw += 5f * sin(2 * PI * 1.5 * p).toFloat() * env
                pose.headPitch += -2f * beat * env
            }
        }
    }

    internal companion object {
        const val FADE_IN_SEC = 0.25f // 12° head turns peak near 70°/s: natural, not a snap
        const val FADE_OUT_SEC = 0.2f
        private const val TAIL_SEC = 0.25f

        private val AvatarGesture.drivesHead: Boolean
            get() = this == AvatarGesture.Nod || this == AvatarGesture.HeadShake

        /** 0→1 over the first [FADE_IN_SEC] (at most half of [d]), 1→0 over the last [TAIL_SEC] of [d]. */
        fun envelope(t: Float, d: Float): Float {
            if (t < 0f || t > d) return 0f
            val attack = smooth((t / minOf(FADE_IN_SEC, d / 2)).coerceIn(0f, 1f))
            val release = smooth(((d - t) / minOf(TAIL_SEC, d / 2)).coerceIn(0f, 1f))
            return minOf(attack, release)
        }

        private fun smooth(x: Float): Float = x * x * (3f - 2f * x)
    }
}
