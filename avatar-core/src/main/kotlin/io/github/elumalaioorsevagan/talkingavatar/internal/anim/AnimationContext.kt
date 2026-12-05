package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose

/** Per-frame inputs shared by all animation channels. Mutable and reused. */
internal class AnimationContext {
    /** Animation time in seconds; advances only while frames are produced. */
    var timeSec: Double = 0.0

    /** Seconds since the previous frame, clamped to `0..0.1`. */
    var dtSec: Float = 0f

    /** Behaviour state ([AvatarState.Stopped] is treated as Idle by channels). */
    var state: AvatarState = AvatarState.Idle

    /** Scale for random idle motion (head noise, gaze wander): 0 when idle motion is disabled or reduced motion is on. */
    var motionScale: Float = 1f

    /** Scale for breathing. */
    var breathingScale: Float = 1f

    /** Current emotion and its intensity (0..1); Neutral means no emotion layer. */
    var emotion: AvatarEmotion = AvatarEmotion.Neutral
    var emotionIntensity: Float = 0f

    /** Set each frame by [EmotionChannel]: scale for the state expression (an emotion partly replaces it). */
    var stateExpressionScale: Float = 1f

    /** Set each frame by [EmotionChannel]: multiplier on idle head-motion amplitude (Excited livelier, Sad calmer). */
    var headEnergy: Float = 1f

    /** Set each frame by [GestureChannel]: idle head noise is suppressed while a nod/shake drives the head. */
    var headNoiseScale: Float = 1f

    val speaking: Boolean get() = state == AvatarState.Speaking
}

/**
 * One procedural animation layer. Channels are applied in a fixed order onto a pose that starts
 * neutral every frame; each channel owns certain parameters (see [AnimationOrchestrator]).
 * Implementations must not allocate per frame.
 */
internal interface AnimationChannel {
    fun apply(ctx: AnimationContext, pose: AvatarPose)
}

/** Maps transient [AvatarState.Stopped] onto Idle for animation purposes. */
internal val AvatarState.animationState: AvatarState
    get() = if (this == AvatarState.Stopped) AvatarState.Idle else this
