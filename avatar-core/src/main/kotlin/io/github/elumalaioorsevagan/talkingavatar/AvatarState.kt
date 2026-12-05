package io.github.elumalaioorsevagan.talkingavatar

/**
 * High-level behaviour state of the avatar.
 *
 * - **Base states** ([Idle], [Listening], [Thinking], [Speaking]) persist until changed.
 * - **Reaction states** ([Happy], [Confused], [Error]) are timed overlays: after
 *   [AvatarConfig.reactionHoldMs] / [AvatarConfig.errorHoldMs] the avatar returns to the base
 *   state it was in before.
 * - [Stopped] is transient: it stops active speech and then settles in [Idle].
 */
public enum class AvatarState {
    Idle,
    Listening,
    Thinking,
    Speaking,
    Happy,
    Confused,
    Error,
    Stopped;

    /** True for persistent states. */
    public val isBase: Boolean get() = this == Idle || this == Listening || this == Thinking || this == Speaking

    /** True for timed reaction overlays. */
    public val isReaction: Boolean get() = this == Happy || this == Confused || this == Error
}
