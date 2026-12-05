package io.github.elumalaioorsevagan.talkingavatar

/** Facial emotion layered on top of the current [AvatarState]. */
public enum class AvatarEmotion {
    Neutral,
    Happy,
    Sad,
    Surprised,
    Confused,
    Concerned,
    Excited,
}

/** Current emotion and its intensity in `0f..1f`. */
public data class EmotionState(
    val emotion: AvatarEmotion = AvatarEmotion.Neutral,
    val intensity: Float = 1f,
)
