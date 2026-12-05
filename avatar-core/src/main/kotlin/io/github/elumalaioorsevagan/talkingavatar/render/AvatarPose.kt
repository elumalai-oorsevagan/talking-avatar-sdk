package io.github.elumalaioorsevagan.talkingavatar.render

import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture

/**
 * One frame of avatar animation in engine-agnostic terms. Instances are mutable and reused every
 * frame (no per-frame allocation). Angles are in degrees; weights in `0f..1f`.
 *
 * Axes (avatar facing the viewer): yaw > 0 turns towards the avatar's left, pitch > 0 looks up,
 * roll > 0 tilts the head towards the avatar's left shoulder. [chestPitch] > 0 lifts the chest
 * (breathing); renderers apply it to the `chest` joint when the model maps one.
 */
public class AvatarPose {
    public val weights: FloatArray = FloatArray(Blendshape.entries.size)
    public var headYaw: Float = 0f
    public var headPitch: Float = 0f
    public var headRoll: Float = 0f
    public var neckYaw: Float = 0f
    public var neckPitch: Float = 0f
    public var eyeYaw: Float = 0f
    public var eyePitch: Float = 0f
    public var chestPitch: Float = 0f

    /** Gesture whose glTF clip should play this frame (`null` = none), and the clip time in seconds. */
    public var clipGesture: AvatarGesture? = null
    public var clipTimeSec: Float = 0f

    public operator fun get(shape: Blendshape): Float = weights[shape.ordinal]

    public operator fun set(shape: Blendshape, value: Float) {
        weights[shape.ordinal] = value.coerceIn(0f, 1f)
    }

    public fun reset() {
        weights.fill(0f)
        headYaw = 0f; headPitch = 0f; headRoll = 0f
        neckYaw = 0f; neckPitch = 0f
        eyeYaw = 0f; eyePitch = 0f
        chestPitch = 0f
        clipGesture = null; clipTimeSec = 0f
    }

    public fun copyFrom(other: AvatarPose) {
        other.weights.copyInto(weights)
        headYaw = other.headYaw; headPitch = other.headPitch; headRoll = other.headRoll
        neckYaw = other.neckYaw; neckPitch = other.neckPitch
        eyeYaw = other.eyeYaw; eyePitch = other.eyePitch
        chestPitch = other.chestPitch
        clipGesture = other.clipGesture; clipTimeSec = other.clipTimeSec
    }
}

/** Supplies the pose for each rendered frame. Called on the main thread. */
public fun interface AvatarPoseSource {
    public fun updatePose(frameTimeNanos: Long, pose: AvatarPose)
}
