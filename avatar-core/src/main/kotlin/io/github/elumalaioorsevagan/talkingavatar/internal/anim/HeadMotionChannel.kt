package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import kotlin.random.Random

/**
 * Head and neck: smooth noise per axis (idle life) plus a per-state held offset ("bias"), e.g.
 * looking up and aside while thinking or tilting the head when confused. Biases and amplitudes
 * cross-fade so state changes are smooth. 35 % of the result goes to the neck, the rest to the head.
 */
internal class HeadMotionChannel(random: Random) : AnimationChannel {
    private val noiseYaw = SmoothNoise(random)
    private val noisePitch = SmoothNoise(random)
    private val noiseRoll = SmoothNoise(random)

    private var biasYaw = 0f
    private var biasPitch = 0f
    private var biasRoll = 0f
    private var amp = 0f // fades in on start
    private var speed = 1f
    private var noiseTime = 0.0

    override fun apply(ctx: AnimationContext, pose: AvatarPose) {
        val p = profile(ctx.state.animationState)
        val dt = ctx.dtSec
        biasYaw = approach(biasYaw, p.yaw, dt, BIAS_TAU)
        biasPitch = approach(biasPitch, p.pitch, dt, BIAS_TAU)
        biasRoll = approach(biasRoll, p.roll, dt, BIAS_TAU)
        amp = approach(amp, p.amplitude * ctx.motionScale * ctx.headEnergy * ctx.headNoiseScale, dt, 0.25f)
        speed = approach(speed, p.speed, dt, 0.6f)
        noiseTime += dt * speed

        val yaw = biasYaw + amp * YAW_DEG * noiseYaw.sample(noiseTime * 0.23)
        val pitch = biasPitch + amp * PITCH_DEG * noisePitch.sample(noiseTime * 0.19 + 50.0)
        val roll = biasRoll + amp * ROLL_DEG * noiseRoll.sample(noiseTime * 0.17 + 100.0)

        pose.neckYaw += yaw * NECK_SHARE
        pose.neckPitch += pitch * NECK_SHARE
        pose.headYaw += yaw * (1f - NECK_SHARE)
        pose.headPitch += pitch * (1f - NECK_SHARE)
        pose.headRoll += roll
    }

    private class Profile(val yaw: Float, val pitch: Float, val roll: Float, val amplitude: Float, val speed: Float)

    private companion object {
        const val YAW_DEG = 3f
        const val PITCH_DEG = 2f
        const val ROLL_DEG = 1.5f
        const val NECK_SHARE = 0.35f
        const val BIAS_TAU = 0.35f

        val IDLE = Profile(0f, 0f, 0f, 1f, 1f)
        val LISTENING = Profile(0f, -1.5f, 3f, 0.5f, 0.8f)
        val THINKING = Profile(7f, 5f, 3.5f, 0.6f, 0.7f)
        val SPEAKING = Profile(0f, 0f, 0f, 1.4f, 1.6f)
        val HAPPY = Profile(0f, 3f, -2f, 1.1f, 1.3f)
        val CONFUSED = Profile(-3f, 0f, -8f, 0.6f, 0.8f)
        val ERROR = Profile(0f, -4f, 2f, 0.5f, 0.8f)

        fun profile(state: AvatarState): Profile = when (state) {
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
