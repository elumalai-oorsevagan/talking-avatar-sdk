package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * Eyes: blinking (random 2–6 s interval, sometimes a double blink, 120–180 ms close/open curve)
 * and gaze (saccades: small fast jumps every 0.5–2.5 s around a per-state focus point).
 *
 * Gaze is written both as eye-joint angles and as ARKit `eyeLook*` weights, so models that drive
 * the eyes with either bones or blendshapes follow it.
 */
internal class EyeChannel(private val random: Random) : AnimationChannel {
    // Blink
    private var nextBlinkAt = -1.0
    private var blinkStart = -1.0
    private var blinkDuration = 0.15f
    private var pendingDouble = false

    // Gaze
    private var nextSaccadeAt = 0.0
    private var saccadeYaw = 0f
    private var saccadePitch = 0f
    private var gazeYaw = 0f
    private var gazePitch = 0f
    private var focusYaw = 0f
    private var focusPitch = 0f

    /** Current blink closure, `0..1`; exposed for tests. */
    var blinkWeight: Float = 0f
        private set

    override fun apply(ctx: AnimationContext, pose: AvatarPose) {
        val state = ctx.state.animationState
        updateBlink(ctx.timeSec, state)
        updateGaze(ctx, state)

        if (blinkWeight > 0f) {
            pose[Blendshape.EyeBlinkLeft] = max(pose[Blendshape.EyeBlinkLeft], blinkWeight)
            pose[Blendshape.EyeBlinkRight] = max(pose[Blendshape.EyeBlinkRight], blinkWeight)
        }
        pose.eyeYaw += gazeYaw
        pose.eyePitch += gazePitch - blinkWeight * 2f // eyes dip slightly during a blink
        writeLookShapes(pose)
    }

    private fun updateBlink(t: Double, state: AvatarState) {
        if (nextBlinkAt < 0) nextBlinkAt = t + random.range(0.5f, 3f)
        if (blinkStart < 0 && t >= nextBlinkAt) {
            blinkStart = t
            blinkDuration = random.range(0.12f, 0.18f)
        }
        if (blinkStart >= 0) {
            val u = ((t - blinkStart) / blinkDuration).toFloat()
            blinkWeight = blinkCurve(u)
            if (u >= 1f) {
                blinkStart = -1.0
                blinkWeight = 0f
                if (pendingDouble) {
                    pendingDouble = false
                    nextBlinkAt = t + random.range(0.08f, 0.14f)
                } else {
                    val (min, max) = blinkInterval(state)
                    nextBlinkAt = t + random.range(min, max)
                    pendingDouble = random.nextFloat() < DOUBLE_BLINK_CHANCE
                }
            }
        }
    }

    private fun updateGaze(ctx: AnimationContext, state: AvatarState) {
        val dt = ctx.dtSec
        val p = gazeProfile(state)
        focusYaw = approach(focusYaw, p.focusYaw, dt, 0.3f)
        focusPitch = approach(focusPitch, p.focusPitch, dt, 0.3f)
        if (ctx.timeSec >= nextSaccadeAt) {
            val amp = ctx.motionScale
            saccadeYaw = random.range(-p.rangeYaw, p.rangeYaw) * amp
            saccadePitch = random.range(-p.rangePitch, p.rangePitch) * amp
            nextSaccadeAt = ctx.timeSec + random.range(p.minInterval, p.maxInterval)
        }
        // Saccades are fast (~30 ms time constant); the focus point drifts slowly.
        gazeYaw = approach(gazeYaw, focusYaw + saccadeYaw, dt, SACCADE_TAU)
        gazePitch = approach(gazePitch, focusPitch + saccadePitch, dt, SACCADE_TAU)
    }

    private fun writeLookShapes(pose: AvatarPose) {
        val yaw = pose.eyeYaw
        val pitch = pose.eyePitch
        // Avatar looks to its left (+yaw): left eye looks out, right eye looks in.
        val h = (abs(yaw) / LOOK_FULL_DEG).coerceAtMost(1f)
        val v = (abs(pitch) / LOOK_FULL_DEG).coerceAtMost(1f)
        if (yaw > 0f) {
            pose[Blendshape.EyeLookOutLeft] = h; pose[Blendshape.EyeLookInRight] = h
        } else if (yaw < 0f) {
            pose[Blendshape.EyeLookInLeft] = h; pose[Blendshape.EyeLookOutRight] = h
        }
        if (pitch > 0f) {
            pose[Blendshape.EyeLookUpLeft] = v; pose[Blendshape.EyeLookUpRight] = v
        } else if (pitch < 0f) {
            pose[Blendshape.EyeLookDownLeft] = v; pose[Blendshape.EyeLookDownRight] = v
        }
    }

    private class GazeProfile(
        val focusYaw: Float, val focusPitch: Float,
        val rangeYaw: Float, val rangePitch: Float,
        val minInterval: Float, val maxInterval: Float,
    )

    internal companion object {
        const val DOUBLE_BLINK_CHANCE = 0.15f
        const val SACCADE_TAU = 0.03f
        const val LOOK_FULL_DEG = 30f

        /** Fast close (35 %), short hold, slower open. `u` in 0..1 → closure 0..1. */
        fun blinkCurve(u: Float): Float = when {
            u <= 0f || u >= 1f -> 0f
            u < 0.35f -> smooth(u / 0.35f)
            u < 0.45f -> 1f
            else -> 1f - smooth((u - 0.45f) / 0.55f)
        }

        private fun smooth(x: Float): Float = x * x * (3f - 2f * x)

        fun blinkInterval(state: AvatarState): Pair<Float, Float> = when (state) {
            AvatarState.Listening -> 3f to 7f // attentive: blinks less
            AvatarState.Thinking -> 1.8f to 4.5f
            AvatarState.Speaking -> 2f to 5f
            else -> 2f to 6f
        }

        private val IDLE = GazeProfile(0f, 0f, 6f, 3f, 0.6f, 2.5f)
        private val LISTENING = GazeProfile(0f, 0f, 1.5f, 1f, 1.0f, 2.5f) // holds eye contact
        private val THINKING = GazeProfile(14f, 10f, 4f, 2.5f, 0.5f, 1.5f) // looks up and aside
        private val SPEAKING = GazeProfile(0f, 0f, 4f, 2f, 0.7f, 2.0f)
        private val HAPPY = GazeProfile(0f, 1f, 2.5f, 1.5f, 0.8f, 2.0f)
        private val CONFUSED = GazeProfile(-8f, 4f, 5f, 3f, 0.4f, 1.2f)
        private val ERROR = GazeProfile(0f, -8f, 3f, 1.5f, 0.8f, 2.0f) // looks down, apologetic

        private fun gazeProfile(state: AvatarState): GazeProfile = when (state) {
            AvatarState.Listening -> LISTENING
            AvatarState.Thinking -> THINKING
            AvatarState.Speaking -> SPEAKING
            AvatarState.Happy -> HAPPY
            AvatarState.Confused -> CONFUSED
            AvatarState.Error -> ERROR
            AvatarState.Idle, AvatarState.Stopped -> IDLE
        }
    }
}
