package io.github.elumalaioorsevagan.talkingavatar.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.elumalaioorsevagan.talkingavatar.speech.AudioEncoding
import io.github.elumalaioorsevagan.talkingavatar.speech.AudioFormatHint
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus
import io.github.elumalaioorsevagan.talkingavatar.spi.AvatarPlaybackEngine
import io.github.elumalaioorsevagan.talkingavatar.spi.PlaybackException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Real AudioTrack playback on the device (audio is audible). Timing tolerances are generous for
 * output latency and scheduling, but tight enough to catch clock or completion bugs.
 */
@RunWith(AndroidJUnit4::class)
class AudioTrackPlaybackEngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine: AvatarPlaybackEngine = AudioTrackPlaybackEngine.Factory().create(context)

    @After fun tearDown() = engine.release()

    // ---- generated audio ----

    /** Mono/stereo 16-bit tone; [silentFromMs] makes the rest silent. */
    private fun pcm(rate: Int, ms: Int, channels: Int = 1, amp: Float = 0.25f, silentFromMs: Int = Int.MAX_VALUE): ByteArray {
        val frames = rate * ms / 1000
        val buf = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val v = if (f * 1000L / rate >= silentFromMs) 0 else (amp * 32767 * sin(2 * PI * 330 * f / rate)).toInt()
            repeat(channels) { buf.putShort(v.toShort()) }
        }
        return buf.array()
    }

    private fun wav(rate: Int, ms: Int, channels: Int = 1, silentFromMs: Int = Int.MAX_VALUE): ByteArray {
        val data = pcm(rate, ms, channels, silentFromMs = silentFromMs)
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        h.put("data".toByteArray()).putInt(data.size)
        return h.array() + data
    }

    /** Encodes a tone to AAC in an .m4a file with the platform encoder. */
    private fun aacFile(rate: Int, ms: Int): File {
        val out = File(context.cacheDir, "tone.m4a").apply { delete() }
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val src = pcm(rate, ms)
        var offset = 0
        var track = -1
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val b = codec.getInputBuffer(i)!!
                    val n = minOf(b.remaining(), src.size - offset)
                    val pts = offset / 2 * 1_000_000L / rate
                    if (n <= 0) {
                        codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                    } else {
                        b.put(src, offset, n); offset += n
                        codec.queueInputBuffer(i, 0, n, pts, 0)
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat); muxer.start()
            } else if (o >= 0) {
                val b = codec.getOutputBuffer(o)!!
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) muxer.writeSampleData(track, b, info)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        codec.stop(); codec.release(); muxer.stop(); muxer.release()
        return out
    }

    // ---- helpers ----

    private class Run(val startedAt: Long, val endedAt: Long, val positions: List<Pair<Long, Long>>)

    /** Plays and samples (wallMs, positionMs) every 20 ms. */
    private fun playAndSample(source: AvatarAudioSource, during: suspend (Long) -> Unit = {}): Run = runBlocking {
        var startedAt = -1L
        val samples = mutableListOf<Pair<Long, Long>>()
        val job = async { engine.play(source) { startedAt = SystemClock.elapsedRealtime() } }
        val t0 = SystemClock.elapsedRealtime()
        while (!job.isCompleted) {
            val pos = engine.positionMs()
            if (pos >= 0) samples += SystemClock.elapsedRealtime() to pos
            during(SystemClock.elapsedRealtime() - t0)
            delay(20)
        }
        job.await()
        Run(startedAt, SystemClock.elapsedRealtime(), samples)
    }

    private fun assertMonotonic(run: Run) {
        run.positions.zipWithNext().forEach { (a, b) -> assertTrue("position went back ${a.second} → ${b.second}", b.second >= a.second) }
    }

    // ---- tests ----

    @Test fun wavPlaysToTheEndAndClockTracksWallTime() {
        val run = playAndSample(AvatarAudioSource.Bytes(wav(16_000, 1_000)))
        assertTrue("onStarted not called", run.startedAt > 0)
        val heard = run.endedAt - run.startedAt
        val trace = run.positions.take(25).joinToString { "${it.first - run.startedAt}:${it.second}" }
        assertTrue("played for $heard ms; trace(wall since start:pos)=$trace", heard in 900..1_400)
        assertMonotonic(run)
        assertTrue("final position ${run.positions.last().second}", run.positions.last().second in 900..1_000)
        // Clock rate ≈ real time between 200 ms and 800 ms.
        val mid = run.positions.filter { it.second in 200..800 }
        val rate = (mid.last().second - mid.first().second).toDouble() / (mid.last().first - mid.first().first)
        assertEquals("clock rate", 1.0, rate, 0.08)
        assertEquals(PlaybackStatus.Idle, engine.status.value)
        assertEquals(-1L, engine.positionMs())
    }

    @Test fun rawPcmStereoPlays() {
        val run = playAndSample(AvatarAudioSource.Bytes(pcm(48_000, 500, channels = 2), AudioFormatHint(AudioEncoding.Pcm16, 48_000, 2)))
        assertTrue(run.endedAt - run.startedAt in 400..900)
        assertMonotonic(run)
    }

    @Test fun aacFileDecodesThroughMediaCodec() {
        val file = aacFile(44_100, 1_200)
        val run = playAndSample(AvatarAudioSource.LocalFile(file))
        val heard = run.endedAt - run.startedAt
        assertTrue("played for $heard ms", heard in 1_000..1_700)
        assertTrue(run.positions.last().second in 1_050..1_350)
    }

    @Test fun pcmStreamWithSlowChunksPlaysEverything() {
        val data = pcm(16_000, 1_000)
        val chunks = flow {
            var off = 0
            while (off < data.size) {
                val n = minOf(3_001, data.size - off) // odd sizes: re-framing must hold
                emit(data.copyOfRange(off, off + n)); off += n
                delay(60) // ~94 ms of audio per 60 ms: slightly faster than real time
            }
        }
        val run = playAndSample(AvatarAudioSource.PcmStream(chunks, 16_000, 1))
        assertTrue(run.positions.last().second in 900..1_000)
        assertMonotonic(run)
    }

    @Test fun levelFollowsTheAudio() {
        val levels = mutableMapOf<Long, Float>()
        playAndSample(AvatarAudioSource.Bytes(wav(16_000, 800, silentFromMs = 400))) {
            val pos = engine.positionMs()
            if (pos >= 0) levels[pos] = engine.levelAt(pos)
        }
        val loud = levels.filterKeys { it in 50..350 }.values
        val quiet = levels.filterKeys { it in 450..750 }.values
        assertTrue("no samples", loud.isNotEmpty() && quiet.isNotEmpty())
        assertTrue("loud ${loud.min()}", loud.all { it > 0.12f }) // 0.25 sine → RMS ≈ 0.177
        assertTrue("quiet ${quiet.max()}", quiet.all { it < 0.01f })
    }

    @Test fun pauseHoldsThePositionAndResumeContinues() {
        var pausedPos = -1L
        var pausedHeld = true
        var phase = 0
        val run = playAndSample(AvatarAudioSource.Bytes(wav(16_000, 1_000))) { elapsed ->
            val pos = engine.positionMs()
            when {
                phase == 0 && pos > 300 -> { engine.pause(); phase = 1 }
                phase == 1 && elapsed > 1_000 -> { pausedPos = pos; phase = 2 }
                phase == 2 && elapsed < 1_600 -> if (abs(pos - pausedPos) > 30) pausedHeld = false
                phase == 2 -> { engine.resume(); phase = 3 }
            }
        }
        assertTrue("position moved while paused", pausedHeld)
        assertTrue(pausedPos in 300..500)
        val heard = run.endedAt - run.startedAt
        assertTrue("total $heard ms should include the pause", heard >= 1_400)
    }

    @Test fun cancellingStopsPromptly() = runBlocking {
        val job = async { engine.play(AvatarAudioSource.Bytes(wav(16_000, 5_000))) {} }
        withTimeout(3_000) { while (engine.positionMs() < 200) delay(10) }
        val t = SystemClock.elapsedRealtime()
        job.cancel()
        runCatching { job.await() }
        assertTrue("cancel took ${SystemClock.elapsedRealtime() - t} ms", SystemClock.elapsedRealtime() - t < 300)
        assertEquals(-1L, engine.positionMs())
        assertEquals(PlaybackStatus.Idle, engine.status.value)
    }

    @Test fun veryShortClipCompletes() {
        val run = playAndSample(AvatarAudioSource.Bytes(wav(16_000, 60)))
        assertTrue(run.startedAt > 0)
        assertTrue(run.endedAt - run.startedAt < 600)
    }

    @Test fun garbageFailsWithDecodeError() = runBlocking {
        try {
            engine.play(AvatarAudioSource.Bytes(ByteArray(2_000) { (it * 31).toByte() })) {}
            fail("expected PlaybackException")
        } catch (e: PlaybackException) {
            assertEquals(PlaybackException.Kind.Decode, e.kind)
        }
        assertEquals(PlaybackStatus.Idle, engine.status.value)
    }

    @Test fun engineIsReusableAcrossUtterances() {
        repeat(3) {
            val run = playAndSample(AvatarAudioSource.Bytes(wav(22_050, 300)))
            assertTrue(run.startedAt > 0)
        }
    }
}
