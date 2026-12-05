package io.github.elumalaioorsevagan.talkingavatar.spi

import android.content.Context
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus

/**
 * Service-provider interface for audio playback. Implemented by `avatar-audio` (Phase 6) or by
 * hosts with their own audio stack. Not meant to be called by app code.
 */
public interface AvatarPlaybackEngine {

    public fun interface Factory {
        public fun create(context: Context): AvatarPlaybackEngine
    }

    public val status: kotlinx.coroutines.flow.StateFlow<PlaybackStatus>

    /**
     * Current position of the audio actually being heard, in ms from the start of [play]'s source.
     * Must be driven by the audio output clock (for example `AudioTrack.getTimestamp`), not by
     * wall-clock timers. Returns -1 when nothing is playing. Called every display frame.
     */
    public fun positionMs(): Long

    /**
     * Plays [source] to the end, suspending until the last sample has been heard.
     * [onStarted] is called once, when audio output actually begins.
     * Cancelling the calling coroutine must stop playback promptly.
     * Throws [PlaybackException] on decode/playback failures.
     */
    /**
     * Linear RMS level (0..1 of full scale) of the audio around [positionMs], used by amplitude
     * lip sync. Return a negative value if not supported (amplitude lip sync then stays closed).
     * Called every display frame on the main thread: must be cheap and non-blocking.
     */
    public fun levelAt(positionMs: Long): Float = -1f

    public suspend fun play(source: AvatarAudioSource, onStarted: () -> Unit)

    public fun pause()
    public fun resume()

    /** Frees all resources. The engine is unusable afterwards. */
    public fun release()
}

/** Thrown by [AvatarPlaybackEngine.play]. */
public class PlaybackException(
    public val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    public enum class Kind { Decode, Output, FocusLost, Network }
}
