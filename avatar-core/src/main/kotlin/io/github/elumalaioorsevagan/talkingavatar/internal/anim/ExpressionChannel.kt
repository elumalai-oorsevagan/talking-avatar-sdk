package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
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
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthRollLower
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthShrugLower
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileRight
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthStretchLeft
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthStretchRight

/**
 * Facial expression per behaviour state (face, brows, mouth). Weights cross-fade towards the
 * state's target: faster when a shape rises than when it relaxes, which reads more naturally.
 *
 * Emotions (`setEmotion`) layer on top of this in Phase 7.
 */
internal class ExpressionChannel : AnimationChannel {
    private val current = FloatArray(SHAPE_COUNT)

    override fun apply(ctx: AnimationContext, pose: AvatarPose) {
        val target = TARGETS[ctx.state.animationState.ordinal]
        for (i in 0 until SHAPE_COUNT) {
            val tau = if (target[i] > current[i]) RISE_TAU else FALL_TAU
            current[i] = approach(current[i], target[i], ctx.dtSec, tau)
            if (current[i] > EPSILON) pose.weights[i] += current[i] * ctx.stateExpressionScale
        }
    }

    internal companion object {
        private val SHAPE_COUNT = Blendshape.entries.size
        const val RISE_TAU = 0.15f
        const val FALL_TAU = 0.3f
        private const val EPSILON = 1e-4f

        private fun face(vararg pairs: Pair<Blendshape, Float>): FloatArray =
            FloatArray(SHAPE_COUNT).also { arr -> pairs.forEach { (s, w) -> arr[s.ordinal] = w } }

        /** Target weights indexed by [AvatarState.ordinal]. */
        val TARGETS: Array<FloatArray> = Array(AvatarState.entries.size) { i ->
            when (AvatarState.entries[i]) {
                AvatarState.Idle, AvatarState.Stopped -> face(MouthSmileLeft to 0.08f, MouthSmileRight to 0.08f)
                AvatarState.Listening -> face(
                    BrowInnerUp to 0.25f, BrowOuterUpLeft to 0.15f, BrowOuterUpRight to 0.15f,
                    EyeWideLeft to 0.1f, EyeWideRight to 0.1f,
                    MouthSmileLeft to 0.12f, MouthSmileRight to 0.12f,
                )
                AvatarState.Thinking -> face(
                    BrowDownLeft to 0.35f, BrowDownRight to 0.15f, BrowOuterUpRight to 0.2f,
                    EyeSquintLeft to 0.2f, EyeSquintRight to 0.2f,
                    MouthPressLeft to 0.35f, MouthPressRight to 0.35f, MouthRollLower to 0.15f, MouthLeft to 0.2f,
                )
                AvatarState.Speaking -> face(
                    BrowInnerUp to 0.1f, MouthSmileLeft to 0.1f, MouthSmileRight to 0.1f,
                )
                AvatarState.Happy -> face(
                    MouthSmileLeft to 0.7f, MouthSmileRight to 0.7f, CheekSquintLeft to 0.5f, CheekSquintRight to 0.5f,
                    EyeSquintLeft to 0.3f, EyeSquintRight to 0.3f, BrowOuterUpLeft to 0.2f, BrowOuterUpRight to 0.2f,
                    JawOpen to 0.08f,
                )
                AvatarState.Confused -> face(
                    BrowInnerUp to 0.5f, BrowDownLeft to 0.4f, BrowOuterUpRight to 0.5f,
                    MouthPressLeft to 0.3f, MouthLeft to 0.25f, MouthFrownLeft to 0.15f, MouthFrownRight to 0.15f,
                )
                AvatarState.Error -> face(
                    BrowInnerUp to 0.6f, BrowDownLeft to 0.2f, BrowDownRight to 0.2f,
                    MouthFrownLeft to 0.5f, MouthFrownRight to 0.5f, MouthShrugLower to 0.2f,
                    MouthStretchLeft to 0.15f, MouthStretchRight to 0.15f,
                )
            }
        }
    }
}
