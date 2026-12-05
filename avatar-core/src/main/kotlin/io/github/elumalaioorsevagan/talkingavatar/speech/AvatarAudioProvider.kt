package io.github.elumalaioorsevagan.talkingavatar.speech

import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/**
 * Host-implemented TTS integration. The SDK never generates speech itself.
 * Called from a background dispatcher. Cancellation means the speech was interrupted.
 */
public fun interface AvatarAudioProvider {
    public suspend fun generateSpeech(request: SpeechRequest): AvatarSpeechResult
}

public data class SpeechRequest(
    val text: String,
    val emotion: AvatarEmotion? = null,
    val locale: Locale? = null,
)

/** Emotion change at [timeMs] of the audio timeline. */
public data class EmotionCue(val timeMs: Long, val emotion: AvatarEmotion, val intensity: Float = 1f)

/**
 * Speech produced by a provider or supplied by the host.
 *
 * @property visemes complete viseme timeline, when known up front
 * @property visemeStream visemes that arrive while streaming (used if [visemes] is null)
 * @property durationMs total duration if known (improves progress reporting)
 */
public data class AvatarSpeechResult(
    val audio: AvatarAudioSource,
    val visemes: List<VisemeEvent>? = null,
    val visemeStream: Flow<VisemeEvent>? = null,
    val emotions: List<EmotionCue>? = null,
    val durationMs: Long? = null,
)
