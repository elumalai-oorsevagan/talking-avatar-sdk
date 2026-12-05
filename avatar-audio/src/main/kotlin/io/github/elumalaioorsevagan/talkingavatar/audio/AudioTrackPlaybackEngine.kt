package io.github.elumalaioorsevagan.talkingavatar.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus
import io.github.elumalaioorsevagan.talkingavatar.spi.AvatarPlaybackEngine
import io.github.elumalaioorsevagan.talkingavatar.spi.PlaybackException
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Default audio engine (`avatar-audio`): every source is decoded to 16-bit PCM and played through
 * one `AudioTrack` in stream mode, so the SDK has a sample-accurate playback clock and PCM access
 * for amplitude lip sync, with no `Visualizer` and no `RECORD_AUDIO` permission.
 *
 * - **Clock:** [positionMs] uses `AudioTrack.getTimestamp` extrapolated to now (includes output
 *   latency, e.g. Bluetooth), falling back to the playback head. Monotonic.
 * - **Completion:** [play] returns when the last written frame has been *heard*, not when the
 *   last `write()` returns, so the final syllable isn't cut.
 * - **Focus:** transient focus with ducking; a transient loss pauses and resumes, a permanent loss
 *   fails the utterance with [PlaybackException.Kind.FocusLost]. Unplugging headphones pauses.
 * - **Threads:** decoding and writing run on one dedicated audio-priority thread; [play]'s polling,
 *   [positionMs], [levelAt], [pause] and [resume] are called on the main thread.
 *
 * Use with `AvatarConfig(playbackEngineFactory = AudioTrackPlaybackEngine.Factory())`.
 */
public class AudioTrackPlaybackEngine internal constructor(
    context: Context,
    private val requestAudioFocus: Boolean,
) : AvatarPlaybackEngine {

    /**
     * @param requestAudioFocus request transient audio focus per utterance (recommended). Turn off
     *   only if the host app manages focus itself.
     */
    public class Factory @JvmOverloads constructor(
        private val requestAudioFocus: Boolean = true,
    ) : AvatarPlaybackEngine.Factory {
        override fun create(context: Context): AvatarPlaybackEngine =
            AudioTrackPlaybackEngine(context.applicationContext, requestAudioFocus)
    }

    private val appContext = context.applicationContext
    private val decoder = AudioDecoder()
    private val audioDispatcher: ExecutorCoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            r.run()
        }, "avatar-audio")
    }.asCoroutineDispatcher()

    private val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(if (Build.VERSION.SDK_INT >= 26) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val _status = MutableStateFlow<PlaybackStatus>(PlaybackStatus.Idle)
    override val status: StateFlow<PlaybackStatus> = _status.asStateFlow()

    @Volatile private var session: Session? = null
    @Volatile private var released = false

    override fun positionMs(): Long {
        val s = session ?: return -1
        val frames = s.positionFrames()
        return if (frames < 0) -1 else frames * 1000 / s.sampleRate
    }

    override fun levelAt(positionMs: Long): Float = session?.envelope?.levelAt(positionMs) ?: -1f

    override suspend fun play(source: AvatarAudioSource, onStarted: () -> Unit) {
        if (released) throw PlaybackException(PlaybackException.Kind.Output, "Engine released")
        val s = Session()
        session = s
        _status.value = PlaybackStatus.Preparing
        val focus = if (requestAudioFocus) AudioFocusController(appContext, attributes, s) else null
        try {
            if (focus != null && !focus.acquire()) {
                throw PlaybackException(PlaybackException.Kind.FocusLost, "Audio focus was denied")
            }
            coroutineScope {
                launch(audioDispatcher) {
                    decoder.decode(source, s)
                    s.finishWriting()
                }
                s.monitor(onStarted)
            }
        } finally {
            focus?.release()
            s.releaseTrack()
            if (session === s) session = null
            _status.value = PlaybackStatus.Idle
        }
    }

    override fun pause() {
        val s = session ?: return
        s.userPaused = true
        s.applyRunState()
    }

    override fun resume() {
        val s = session ?: return
        s.userPaused = false
        s.applyRunState()
    }

    override fun release() {
        released = true
        session?.failure = PlaybackException(PlaybackException.Kind.Output, "Engine released")
        audioDispatcher.close()
    }

    /** One utterance: AudioTrack, counters, clock and envelope. */
    private inner class Session : PcmSink, AudioInterruptionListener {
        @Volatile var track: AudioTrack? = null
        @Volatile var sampleRate: Int = 1
        @Volatile var channels: Int = 1
        @Volatile var envelope: LevelEnvelope? = null
        @Volatile var decodeDone = false
        @Volatile var durationHintMs = -1L
        @Volatile var userPaused = false
        @Volatile var focusPaused = false
        @Volatile var ducked = false
        @Volatile var failure: PlaybackException? = null
        val writtenFrames = AtomicLong(0)
        private var clock: PlaybackClock? = null
        private val timestamp = AudioTimestamp()
        private var shorts = ShortArray(0)

        // ---- audio thread: PcmSink ----

        override suspend fun format(sampleRate: Int, channels: Int) {
            val existing = track
            if (existing != null) {
                if (sampleRate == this.sampleRate && channels == this.channels) return
                throw PlaybackException(PlaybackException.Kind.Decode, "Audio format changed mid-stream ($sampleRate Hz/$channels ch)")
            }
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuffer = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuffer <= 0) throw PlaybackException(PlaybackException.Kind.Output, "Unsupported output format $sampleRate Hz/$channels ch")
            val bufferBytes = maxOf(minBuffer * 2, sampleRate * channels * 2 / 5) // ≥ ~200 ms
            val t = try {
                AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(mask)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                throw PlaybackException(PlaybackException.Kind.Output, "AudioTrack creation failed: ${e.message}", e)
            }
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                t.release()
                throw PlaybackException(PlaybackException.Kind.Output, "AudioTrack not initialised")
            }
            this.sampleRate = sampleRate
            this.channels = channels
            envelope = LevelEnvelope(sampleRate, channels)
            track = t
            applyRunState()
        }

        override suspend fun pcm(samples: ShortArray, count: Int) {
            val t = track ?: throw PlaybackException(PlaybackException.Kind.Decode, "PCM before format")
            envelope?.add(samples, count)
            writeFully(t, samples, count, countsAsContent = true)
        }

        override fun durationHint(durationMs: Long) {
            durationHintMs = durationMs
        }

        /** Pads with silence so short clips cross AudioTrack's start threshold and the tail plays out. */
        suspend fun finishWriting() {
            envelope?.finish()
            val t = track
            if (t != null) {
                val padFrames = t.bufferSizeInFrames
                if (shorts.size < padFrames * channels) shorts = ShortArray(padFrames * channels)
                shorts.fill(0, 0, padFrames * channels)
                writeFully(t, shorts, padFrames * channels, countsAsContent = false)
            }
            decodeDone = true
        }

        /**
         * Writes in non-blocking slices. Content frames are counted per slice: decoders may hand over
         * a whole clip in one buffer, and the clock is clamped to what has been written.
         */
        private suspend fun writeFully(t: AudioTrack, samples: ShortArray, count: Int, countsAsContent: Boolean) {
            var offset = 0
            var carrySamples = 0
            while (offset < count) {
                currentCoroutineContext().ensureActive()
                val n = t.write(samples, offset, count - offset, AudioTrack.WRITE_NON_BLOCKING)
                when {
                    n < 0 -> throw PlaybackException(PlaybackException.Kind.Output, "AudioTrack.write failed ($n)")
                    n == 0 -> delay(WRITE_RETRY_MS) // buffer full (or paused): wait, stay cancellable
                    else -> {
                        offset += n
                        if (countsAsContent) {
                            val total = carrySamples + n
                            writtenFrames.addAndGet((total / channels).toLong())
                            carrySamples = total % channels
                        }
                    }
                }
            }
        }

        // ---- main thread ----

        /** Frames heard so far, or -1 before the track exists. */
        @Synchronized
        fun positionFrames(): Long {
            val t = track ?: return -1
            val c = clock ?: PlaybackClock(sampleRate).also { clock = it }
            val running = t.playState == AudioTrack.PLAYSTATE_PLAYING
            val hasTimestamp = try { t.getTimestamp(timestamp) } catch (_: Exception) { false }
            return c.update(
                nowNanos = System.nanoTime(),
                tsFrame = if (hasTimestamp) timestamp.framePosition else -1,
                tsNanos = timestamp.nanoTime,
                rawHeadPosition = t.playbackHeadPosition,
                writtenFrames = writtenFrames.get(),
                running = running,
            )
        }

        /** Polls until everything written has been heard; drives [status] and [onStarted]. */
        suspend fun monitor(onStarted: () -> Unit) {
            var started = false
            var lastStatusNanos = 0L
            var lastProgressFrames = -1L
            var stalledMs = 0L
            while (true) {
                failure?.let { throw it }
                val pos = positionFrames()
                val written = writtenFrames.get()
                if (!started && pos > 0) {
                    started = true
                    onStarted()
                }
                if (decodeDone && (written == 0L || pos >= written)) return

                val paused = userPaused || focusPaused
                if (decodeDone && !paused) {
                    if (pos == lastProgressFrames) stalledMs += POLL_MS else stalledMs = 0
                    if (stalledMs > STALL_TIMEOUT_MS) {
                        throw PlaybackException(PlaybackException.Kind.Output, "Audio output stalled at ${pos * 1000 / sampleRate} ms")
                    }
                }
                lastProgressFrames = pos

                val now = System.nanoTime()
                if (now - lastStatusNanos > STATUS_INTERVAL_NANOS) {
                    lastStatusNanos = now
                    val posMs = maxOf(0L, pos) * 1000 / sampleRate
                    val duration = if (decodeDone) written * 1000 / sampleRate else durationHintMs.takeIf { it >= 0 }
                    _status.value = when {
                        paused -> PlaybackStatus.Paused(posMs, duration)
                        !started && track == null -> PlaybackStatus.Preparing
                        started && !decodeDone && written - pos < sampleRate / UNDERRUN_FRACTION -> PlaybackStatus.Buffering(posMs)
                        started -> PlaybackStatus.Playing(posMs, duration)
                        else -> PlaybackStatus.Preparing
                    }
                }
                delay(POLL_MS)
            }
        }

        /** Applies pause/resume/duck to the track (any thread). */
        fun applyRunState() {
            val t = track ?: return
            try {
                t.setVolume(if (ducked) DUCK_VOLUME else 1f)
                if (userPaused || focusPaused) {
                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.pause()
                } else if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    t.play()
                }
            } catch (_: IllegalStateException) {
                // Track released concurrently.
            }
            if (userPaused || focusPaused) {
                val posMs = maxOf(0L, positionFrames()) * 1000 / sampleRate
                _status.value = PlaybackStatus.Paused(posMs, null)
            }
        }

        fun releaseTrack() {
            val t = track ?: return
            track = null
            try { t.pause(); t.flush() } catch (_: IllegalStateException) {}
            t.release()
        }

        // ---- AudioInterruptionListener (main thread) ----
        override fun onPauseRequested() { focusPaused = true; applyRunState() }
        override fun onResumeAllowed() { if (focusPaused) { focusPaused = false; applyRunState() } }
        override fun onDuck(ducked: Boolean) { this.ducked = ducked; applyRunState() }
        override fun onFocusLost() { failure = PlaybackException(PlaybackException.Kind.FocusLost, "Audio focus lost to another app") }
        override fun onBecomingNoisy() { userPaused = true; applyRunState() }
    }

    private companion object {
        private const val POLL_MS = 10L
        private const val WRITE_RETRY_MS = 5L
        private const val STALL_TIMEOUT_MS = 3_000L
        private const val STATUS_INTERVAL_NANOS = 100_000_000L
        private const val UNDERRUN_FRACTION = 50 // < 20 ms queued while still decoding → Buffering
        private const val DUCK_VOLUME = 0.3f
    }
}
