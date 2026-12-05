package io.github.elumalaioorsevagan.talkingavatar.speech

import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.InputStream

/** Container/encoding of compressed or raw audio. [Auto] lets the decoder detect it. */
public enum class AudioEncoding { Auto, Pcm16, Wav, Mp3, Aac, OggOpus }

/**
 * Format details for sources whose bytes don't describe themselves.
 * [sampleRate] and [channels] are required for [AudioEncoding.Pcm16].
 */
public data class AudioFormatHint(
    val encoding: AudioEncoding = AudioEncoding.Auto,
    val sampleRate: Int? = null,
    val channels: Int? = null,
)

/** Audio the avatar should speak. */
public sealed interface AvatarAudioSource {
    public data class Url(val url: String, val headers: Map<String, String> = emptyMap()) : AvatarAudioSource

    public data class LocalFile(val file: File, val format: AudioFormatHint = AudioFormatHint()) : AvatarAudioSource

    public class Bytes(public val data: ByteArray, public val format: AudioFormatHint = AudioFormatHint()) : AvatarAudioSource

    /** [open] is called on a background thread; the SDK closes the stream. */
    public class Stream(public val open: () -> InputStream, public val format: AudioFormatHint = AudioFormatHint()) : AvatarAudioSource

    /** Streaming 16-bit little-endian PCM chunks (for example from a WebSocket). */
    public class PcmStream(
        public val chunks: Flow<ByteArray>,
        public val sampleRate: Int,
        public val channels: Int = 1,
    ) : AvatarAudioSource {
        init {
            require(sampleRate > 0) { "sampleRate must be > 0" }
            require(channels == 1 || channels == 2) { "channels must be 1 or 2" }
        }
    }
}
