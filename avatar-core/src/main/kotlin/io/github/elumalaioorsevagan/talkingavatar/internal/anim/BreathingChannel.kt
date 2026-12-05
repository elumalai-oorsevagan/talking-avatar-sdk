package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import kotlin.math.PI
import kotlin.math.sin

/**
 * Breathing on the chest joint. The phase is integrated (not computed from time) so that rate
 * changes between states never cause a jump.
 */
internal class BreathingChannel : AnimationChannel {
    private var phase = 0.0
    private var rateHz = IDLE_HZ
    private var amplitude = 0f

    override fun apply(ctx: AnimationContext, pose: AvatarPose) {
        val targetHz = when (ctx.state.animationState) {
            AvatarState.Speaking -> 0.30f
            AvatarState.Thinking -> 0.20f
            AvatarState.Happy -> 0.32f
            AvatarState.Error, AvatarState.Confused -> 0.27f
            else -> IDLE_HZ
        }
        rateHz = approach(rateHz, targetHz, ctx.dtSec, 1.5f)
        amplitude = approach(amplitude, AMPLITUDE_DEG * ctx.breathingScale, ctx.dtSec, 0.5f)
        phase = (phase + 2.0 * PI * rateHz * ctx.dtSec) % (2.0 * PI)
        // Asymmetric-ish breath: inhale slightly shorter than exhale via a second harmonic.
        val s = sin(phase) + 0.25 * sin(2 * phase - PI / 2)
        pose.chestPitch += (amplitude * s / 1.25).toFloat()
        // Small counter-motion keeps the gaze steady while the chest moves the head.
        pose.headPitch -= (amplitude * 0.5 * s / 1.25).toFloat()
    }

    private companion object {
        const val IDLE_HZ = 0.25f
        const val AMPLITUDE_DEG = 0.9f
    }
}
