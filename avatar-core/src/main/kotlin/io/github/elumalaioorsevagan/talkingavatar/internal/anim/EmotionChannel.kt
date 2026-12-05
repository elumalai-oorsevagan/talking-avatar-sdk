package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.BrowDownLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.BrowDownRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.BrowInnerUp
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.BrowOuterUpLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.BrowOuterUpRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.CheekSquintLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.CheekSquintRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.EyeSquintLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.EyeSquintRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.EyeWideLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.EyeWideRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthFrownLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthFrownRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthFunnel
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthShrugLower
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileRight

/**
 * Emotion layer (`setEmotion`, `SpeakOptions.emotion`, timed `EmotionCue`s): a facial expression
 * scaled by intensity, plus head carriage (e.g. Sad lowers the head) and head-motion energy.
 *
 * It sits on top of the state expression and partly replaces it: at full intensity the state face
 * is scaled to 50 %, so "Happy while Listening" reads as happy but still attentive. Cross-fades:
 * faces rise in 0.25 s and relax in 0.4 s; head carriage moves with a 0.4 s time constant.
 */
internal class EmotionChannel : AnimationChannel {
    private val current = FloatArray(Blendshape.entries.size)
    private var yaw = 0f
    private var pitch = 0f
    private var roll = 0f
    private var gaze = 0f
    private var energy = 1f
    private var strength = 0f

    override fun apply(ctx: AnimationContext, pose: AvatarPose) {
        val dt = ctx.dtSec
        val profile = PROFILES[ctx.emotion.ordinal]
        val intensity = if (ctx.emotion == AvatarEmotion.Neutral) 0f else ctx.emotionIntensity.coerceIn(0f, 1f)
        strength = approach(strength, intensity, dt, 0.3f)
        for (i in current.indices) {
            val target = profile.face[i] * intensity
            current[i] = approach(current[i], target, dt, if (target > current[i]) RISE_TAU else FALL_TAU)
            if (current[i] > 1e-4f) pose.weights[i] += current[i]
        }
        yaw = approach(yaw, profile.yaw * intensity, dt, HEAD_TAU)
        pitch = approach(pitch, profile.pitch * intensity, dt, HEAD_TAU)
        roll = approach(roll, profile.roll * intensity, dt, HEAD_TAU)
        gaze = approach(gaze, profile.gazePitch * intensity, dt, HEAD_TAU)
        energy = approach(energy, 1f + (profile.energy - 1f) * intensity, dt, HEAD_TAU)
        pose.headYaw += yaw
        pose.headPitch += pitch
        pose.headRoll += roll
        pose.eyePitch += gaze

        ctx.stateExpressionScale = 1f - 0.5f * strength
        ctx.headEnergy = energy
    }

    internal class Profile(
        val face: FloatArray,
        val yaw: Float = 0f, val pitch: Float = 0f, val roll: Float = 0f,
        val energy: Float = 1f, val gazePitch: Float = 0f,
    )

    internal companion object {
        const val RISE_TAU = 0.25f
        const val FALL_TAU = 0.4f
        const val HEAD_TAU = 0.4f

        private fun face(vararg pairs: Pair<Blendshape, Float>): FloatArray =
            FloatArray(Blendshape.entries.size).also { a -> pairs.forEach { (s, w) -> a[s.ordinal] = w } }

        /** Indexed by [AvatarEmotion.ordinal]. Reasoned defaults, not tuned against a final model. */
        val PROFILES: Array<Profile> = Array(AvatarEmotion.entries.size) { i ->
            when (AvatarEmotion.entries[i]) {
                AvatarEmotion.Neutral -> Profile(face())
                AvatarEmotion.Happy -> Profile(
                    face(MouthSmileLeft to 0.6f, MouthSmileRight to 0.6f, CheekSquintLeft to 0.4f, CheekSquintRight to 0.4f,
                        EyeSquintLeft to 0.25f, EyeSquintRight to 0.25f, BrowOuterUpLeft to 0.1f, BrowOuterUpRight to 0.1f),
                    pitch = 2f, roll = -2f, energy = 1.1f,
                )
                AvatarEmotion.Sad -> Profile(
                    face(BrowInnerUp to 0.7f, BrowDownLeft to 0.15f, BrowDownRight to 0.15f, MouthFrownLeft to 0.5f,
                        MouthFrownRight to 0.5f, MouthShrugLower to 0.25f, EyeSquintLeft to 0.1f, EyeSquintRight to 0.1f),
                    pitch = -6f, roll = 3f, energy = 0.6f, gazePitch = -6f,
                )
                AvatarEmotion.Surprised -> Profile(
                    face(BrowInnerUp to 0.7f, BrowOuterUpLeft to 0.7f, BrowOuterUpRight to 0.7f, EyeWideLeft to 0.6f,
                        EyeWideRight to 0.6f, JawOpen to 0.25f, MouthFunnel to 0.15f),
                    pitch = 3f, energy = 0.8f, gazePitch = 2f,
                )
                AvatarEmotion.Confused -> Profile(
                    face(BrowDownLeft to 0.45f, BrowOuterUpRight to 0.5f, BrowInnerUp to 0.3f, MouthLeft to 0.25f, MouthPressLeft to 0.3f),
                    yaw = -3f, roll = -7f, energy = 0.8f,
                )
                AvatarEmotion.Concerned -> Profile(
                    face(BrowInnerUp to 0.55f, BrowDownLeft to 0.25f, BrowDownRight to 0.25f, MouthPressLeft to 0.3f,
                        MouthPressRight to 0.3f, MouthFrownLeft to 0.2f, MouthFrownRight to 0.2f, EyeSquintLeft to 0.15f, EyeSquintRight to 0.15f),
                    pitch = -2f, roll = 3f, energy = 0.8f,
                )
                AvatarEmotion.Excited -> Profile(
                    face(MouthSmileLeft to 0.8f, MouthSmileRight to 0.8f, CheekSquintLeft to 0.5f, CheekSquintRight to 0.5f,
                        EyeWideLeft to 0.3f, EyeWideRight to 0.3f, BrowOuterUpLeft to 0.4f, BrowOuterUpRight to 0.4f,
                        BrowInnerUp to 0.2f, JawOpen to 0.15f),
                    pitch = 3f, energy = 1.4f,
                )
            }
        }
    }
}
