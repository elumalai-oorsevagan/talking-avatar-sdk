package io.github.elumalaioorsevagan.talkingavatar

/**
 * Body/hand/head gestures.
 *
 * [defaultPriority] decides conflicts: a gesture with priority >= the active gesture's priority
 * replaces it; a lower-priority request is rejected.
 *
 * [nominalDurationMs] is used to schedule the gesture until a renderer reports the real clip
 * length. The SDK does not draw gestures until a renderer and a rigged model with gesture clips
 * are present.
 */
public enum class AvatarGesture(
    public val defaultPriority: Int,
    public val nominalDurationMs: Long,
) {
    Greeting(50, 1800),
    Wave(50, 1500),
    Nod(30, 800),
    HeadShake(30, 900),
    Point(40, 1200),
    Shrug(40, 1200),
    ThumbsUp(40, 1200),
    Explain(20, 2000),
}

/** A gesture that is currently playing. */
public data class ActiveGesture(
    val gesture: AvatarGesture,
    val priority: Int,
    val startedAtMs: Long,
)
