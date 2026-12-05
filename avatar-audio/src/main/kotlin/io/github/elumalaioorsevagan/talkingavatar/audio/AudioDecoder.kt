package io.github.elumalaioorsevagan.talkingavatar.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.elumalaioorsevagan.talkingavatar.speech.AudioEncoding
import io.github.elumalaioorsevagan.talkingavatar.speech.AudioFormatHint
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.spi.PlaybackException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.nio.ByteOrder

/** Receives decoded audio. Implemented by the engine's AudioTrack writer. */
internal interface PcmSink {
    /** Called before the first samples (and again if the stream format changes). Channels is 1 or 2. */
    suspend fun format(sampleRate: Int, channels: Int)

    /** Interleaved 16-bit samples. May suspend while the output is full. */
    suspend fun pcm(samples: ShortArray, count: Int)

    /** Total duration if the container knows it up front. */
    fun durationHint(durationMs: Long) {}
}

/**
 * Decodes any [AvatarAudioSource] to 16-bit PCM (LLD §5 AudioDecoder):
 * - raw PCM16 (format hint) and [AvatarAudioSource.PcmStream] are read directly;
 * - everything else (WAV, MP3, AAC/M4A, Ogg/Opus, …) goes through `MediaExtractor` + `MediaCodec`.
 *
 * Runs on the caller's (background) dispatcher and checks for cancellation between buffers.
 */
internal class AudioDecoder {

    suspend fun decode(source: AvatarAudioSource, sink: PcmSink) {
        when (source) {
            is AvatarAudioSource.PcmStream -> decodePcmStream(source, sink)
            is AvatarAudioSource.Bytes ->
                if (source.format.isRawPcm()) decodeRaw(source.data.inputStream(), source.format, sink)
                else decodeCompressed(sink, isNetwork = false) { setDataSource(ByteArrayDataSource(source.data)) }
            is AvatarAudioSource.LocalFile ->
                if (source.format.isRawPcm()) source.file.inputStream().use { decodeRaw(it, source.format, sink) }
                else decodeCompressed(sink, isNetwork = false) { setDataSource(source.file.absolutePath) }
            is AvatarAudioSource.Stream -> {
                val stream = try { source.open() } catch (e: IOException) {
                    throw PlaybackException(PlaybackException.Kind.Decode, "Could not open audio stream: ${e.message}", e)
                }
                stream.use {
                    if (source.format.isRawPcm()) {
                        decodeRaw(it, source.format, sink)
                    } else {
                        // MediaExtractor needs random access: buffer the (typically small) TTS clip.
                        val bytes = it.readBytes()
                        decodeCompressed(sink, isNetwork = false) { setDataSource(ByteArrayDataSource(bytes)) }
                    }
                }
            }
            is AvatarAudioSource.Url -> decodeCompressed(sink, isNetwork = true) { setDataSource(source.url, source.headers) }
        }
    }

    private fun AudioFormatHint.isRawPcm(): Boolean = encoding == AudioEncoding.Pcm16

    private suspend fun decodeRaw(input: InputStream, hint: AudioFormatHint, sink: PcmSink) {
        val rate = hint.sampleRate
        val channels = hint.channels
        if (rate == null || rate <= 0 || channels == null || channels !in 1..2) {
            throw PlaybackException(PlaybackException.Kind.Decode, "Raw PCM16 needs sampleRate > 0 and channels 1 or 2 in AudioFormatHint")
        }
        sink.format(rate, channels)
        val framer = PcmFramer(channels)
        val buf = ByteArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            framer.push(buf, n) { shorts, count -> sink.pcm(shorts, count) }
        }
    }

    private suspend fun decodePcmStream(source: AvatarAudioSource.PcmStream, sink: PcmSink) {
        sink.format(source.sampleRate, source.channels)
        val framer = PcmFramer(source.channels)
        source.chunks.collect { chunk ->
            currentCoroutineContext().ensureActive()
            framer.push(chunk, chunk.size) { shorts, count -> sink.pcm(shorts, count) }
        }
    }

    private suspend fun decodeCompressed(sink: PcmSink, isNetwork: Boolean, setSource: MediaExtractor.() -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            try {
                extractor.setSource()
            } catch (e: IOException) {
                val kind = if (isNetwork) PlaybackException.Kind.Network else PlaybackException.Kind.Decode
                throw PlaybackException(kind, "Could not open audio: ${e.message}", e)
            } catch (e: IllegalArgumentException) {
                throw PlaybackException(PlaybackException.Kind.Decode, "Could not open audio: ${e.message}", e)
            }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw PlaybackException(PlaybackException.Kind.Decode, "No audio track found")
            extractor.selectTrack(track)
            val inputFormat = extractor.getTrackFormat(track)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                sink.durationHint(inputFormat.getLong(MediaFormat.KEY_DURATION) / 1000)
            }
            codec = try {
                MediaCodec.createDecoderByType(mime).apply { configure(inputFormat, null, null, 0); start() }
            } catch (e: Exception) {
                throw PlaybackException(PlaybackException.Kind.Decode, "No decoder for $mime: ${e.message}", e)
            }
            pump(extractor, codec, sink)
        } catch (e: CancellationException) {
            throw e // a subclass of IllegalStateException: must not become a decode error
        } catch (e: MediaCodec.CodecException) {
            throw PlaybackException(PlaybackException.Kind.Decode, "Decoder error: ${e.diagnosticInfo}", e)
        } catch (e: IllegalStateException) {
            throw PlaybackException(PlaybackException.Kind.Decode, "Decoder error: ${e.message}", e)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    private suspend fun pump(extractor: MediaExtractor, codec: MediaCodec, sink: PcmSink) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var channels = 0
        var outChannels = 0
        var float = false
        var shorts = ShortArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    outChannels = if (channels <= 2) channels else 1
                    sink.format(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), outChannels)
                }
                outIndex >= 0 -> {
                    if (info.size > 0 && channels == 0) {
                        // Some decoders never send INFO_OUTPUT_FORMAT_CHANGED: use the current output format.
                        val f = codec.outputFormat
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        outChannels = if (channels <= 2) channels else 1
                        sink.format(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), outChannels)
                    }
                    if (info.size > 0) {
                        val buffer = codec.getOutputBuffer(outIndex)!!
                        buffer.position(info.offset).limit(info.offset + info.size)
                        buffer.order(ByteOrder.nativeOrder())
                        var count: Int
                        if (float) {
                            val fb = buffer.asFloatBuffer()
                            count = fb.remaining()
                            if (shorts.size < count) shorts = ShortArray(count)
                            for (i in 0 until count) shorts[i] = Pcm.floatToShort(fb.get(i))
                        } else {
                            val sb = buffer.asShortBuffer()
                            count = sb.remaining()
                            if (shorts.size < count) shorts = ShortArray(count)
                            sb.get(shorts, 0, count)
                        }
                        if (channels > 2) count = Pcm.downmixToMono(shorts, count, channels)
                        codec.releaseOutputBuffer(outIndex, false)
                        if (count > 0) sink.pcm(shorts, count)
                    } else {
                        codec.releaseOutputBuffer(outIndex, false)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private class ByteArrayDataSource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val n = minOf(size.toLong(), data.size - position).toInt()
            System.arraycopy(data, position.toInt(), buffer, offset, n)
            return n
        }

        override fun getSize(): Long = data.size.toLong()
        override fun close() = Unit
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}
