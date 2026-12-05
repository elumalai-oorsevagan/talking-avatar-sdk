package io.github.elumalaioorsevagan.talkingavatar.speech

import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarError

/**
 * @property interrupt `true` stops current speech immediately; `false` waits for it to finish
 *   (speech is queued in call order)
 * @property emotion emotion to show while speaking (restored afterwards)
 */
public data class SpeakOptions(
    val interrupt: Boolean = true,
    val emotion: AvatarEmotion? = null,
)

/** How one utterance ended. */
public sealed interface SpeechOutcome {
    public data object Completed : SpeechOutcome
    public data object Interrupted : SpeechOutcome
    public data class Failed(val error: AvatarError) : SpeechOutcome
}

/** Handle to one `speak` call. */
public interface SpeechHandle {
    public val id: String

    /** Suspends until the utterance completes, is interrupted, or fails. */
    public suspend fun await(): SpeechOutcome

    /** Stops this utterance if it's queued or playing. No effect once finished. */
    public fun cancel()
}

/** Audio playback status, for UI and debugging. */
public sealed interface PlaybackStatus {
    public data object Idle : PlaybackStatus
    public data object Preparing : PlaybackStatus
    public data class Buffering(val positionMs: Long) : PlaybackStatus
    public data class Playing(val positionMs: Long, val durationMs: Long?) : PlaybackStatus
    public data class Paused(val positionMs: Long, val durationMs: Long?) : PlaybackStatus
}
