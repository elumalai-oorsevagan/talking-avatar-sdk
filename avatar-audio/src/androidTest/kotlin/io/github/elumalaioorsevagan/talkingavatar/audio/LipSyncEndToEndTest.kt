package io.github.elumalaioorsevagan.talkingavatar.audio

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.elumalaioorsevagan.talkingavatar.AvatarConfig
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.LipSyncMode
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.speech.AudioEncoding
import io.github.elumalaioorsevagan.talkingavatar.speech.AudioFormatHint
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechHandle
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechOutcome
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Real AudioTrack engine + real manager + animation pipeline: the mouth pose must match the
 * viseme (or loudness) at the audio clock position reported by the engine.
 */
@RunWith(AndroidJUnit4::class)
class LipSyncEndToEndTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var manager: AvatarManager

    @Before fun setUp() {
        instrumentation.runOnMainSync {
            TalkingAvatar.getOrNull()?.destroy()
            manager = TalkingAvatar.initialize(
                instrumentation.targetContext,
                AvatarConfig(playbackEngineFactory = AudioTrackPlaybackEngine.Factory()),
            )
        }
    }

    @After fun tearDown() = instrumentation.runOnMainSync { manager.destroy() }

    private val rate = 16_000

    /** Tone where [loud] says so, silence elsewhere. */
    private fun audio(totalMs: Int, loud: (Int) -> Boolean): ByteArray {
        val frames = rate * totalMs / 1000
        val b = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val ms = (f * 1000L / rate).toInt()
            b.putShort(if (loud(ms)) (0.3 * 32767 * sin(2 * PI * 220 * f / rate)).toInt().toShort() else 0)
        }
        return b.array()
    }

    private class Sample(val positionMs: Long, val jaw: Float, val press: Float, val pucker: Float)

    /** Samples position + pose on the main thread every ~10 ms until the utterance ends. */
    private fun speakAndSample(result: AvatarSpeechResult): Pair<List<Sample>, SpeechOutcome> {
        lateinit var handle: SpeechHandle
        instrumentation.runOnMainSync { handle = manager.speak(result) }
        val pose = AvatarPose()
        val samples = mutableListOf<Sample>()
        var sawSpeaking = false
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var done = false
        while (!done && SystemClock.elapsedRealtime() < deadline) {
            instrumentation.runOnMainSync {
                if (manager.state.value == AvatarState.Speaking) sawSpeaking = true
                val pos = manager.playbackPositionMs()
                manager.poseSource.updatePose(System.nanoTime(), pose)
                if (pos >= 0) samples += Sample(pos, pose[Blendshape.JawOpen], pose[Blendshape.MouthPressLeft], pose[Blendshape.MouthPucker])
                done = manager.currentSpeech.value == null && samples.isNotEmpty()
            }
            SystemClock.sleep(8) // dense enough for ≥3 samples in the 60 ms windows below
        }
        assertTrue("never entered Speaking", sawSpeaking)
        return samples to runBlocking { handle.await() }
    }

    @Test fun visemeMouthFollowsTheAudioClock() {
        val visemes = listOf(
            VisemeEvent(0, Viseme.SIL), VisemeEvent(200, Viseme.AA), VisemeEvent(600, Viseme.PP),
            VisemeEvent(800, Viseme.OU), VisemeEvent(1200, Viseme.SIL),
        )
        val pcm = audio(1_400) { it in 200 until 600 || it in 800 until 1200 }
        val result = AvatarSpeechResult(AvatarAudioSource.Bytes(pcm, AudioFormatHint(AudioEncoding.Pcm16, rate, 1)), visemes)
        val (samples, outcome) = speakAndSample(result)
        assertEquals(SpeechOutcome.Completed, outcome)

        fun window(range: LongRange) = samples.filter { it.positionMs in range }.also {
            assertTrue("no samples in $range", it.size >= 3)
        }
        window(300L..520L).forEach { assertTrue("AA jaw=${it.jaw} @${it.positionMs}", it.jaw > 0.5f) }
        window(680L..740L).forEach { assertTrue("PP press=${it.press} jaw=${it.jaw} @${it.positionMs}", it.press > 0.4f && it.jaw < 0.15f) }
        window(900L..1120L).forEach { assertTrue("OU pucker=${it.pucker} @${it.positionMs}", it.pucker > 0.6f) }
        window(50L..150L).forEach { assertTrue("SIL jaw=${it.jaw} @${it.positionMs}", it.jaw < 0.05f) }
    }

    @Test fun amplitudeMouthFollowsLoudness() {
        val pcm = audio(1_000) { it < 450 }
        val result = AvatarSpeechResult(AvatarAudioSource.Bytes(pcm, AudioFormatHint(AudioEncoding.Pcm16, rate, 1)))
        val (samples, outcome) = speakAndSample(result)
        assertEquals(SpeechOutcome.Completed, outcome)
        val loud = samples.filter { it.positionMs in 120L..400L }
        val quiet = samples.filter { it.positionMs in 650L..950L } // ≥ 200 ms after the sound stops (90 ms release)
        assertTrue(loud.size >= 3 && quiet.size >= 3)
        loud.forEach { assertTrue("loud jaw=${it.jaw} @${it.positionMs}", it.jaw > 0.4f) }
        quiet.forEach { assertTrue("quiet jaw=${it.jaw} @${it.positionMs}", it.jaw < 0.08f) }
    }

    @Test fun emotionCuesFollowTheAudioClock() {
        val pcm = audio(1_400) { it in 100 until 1300 }
        val result = AvatarSpeechResult(
            AvatarAudioSource.Bytes(pcm, AudioFormatHint(AudioEncoding.Pcm16, rate, 1)),
            emotions = listOf(EmotionCue(400, AvatarEmotion.Happy, 0.7f), EmotionCue(900, AvatarEmotion.Surprised)),
        )
        lateinit var handle: SpeechHandle
        instrumentation.runOnMainSync { handle = manager.speak(result) }
        val seen = mutableListOf<Pair<Long, AvatarEmotion>>()
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var done = false
        while (!done && SystemClock.elapsedRealtime() < deadline) {
            instrumentation.runOnMainSync {
                val pos = manager.playbackPositionMs()
                if (pos >= 0) seen += pos to manager.emotion.value.emotion
                done = manager.currentSpeech.value == null && seen.isNotEmpty()
            }
            SystemClock.sleep(10)
        }
        assertEquals(SpeechOutcome.Completed, runBlocking { handle.await() })
        // Cues are polled every 20 ms on the main thread: allow 60 ms after each cue time.
        fun at(range: LongRange) = seen.filter { it.first in range }.map { it.second }.also { assertTrue("no samples in $range", it.size >= 3) }
        assertTrue(at(50L..380L).all { it == AvatarEmotion.Neutral })
        assertTrue(at(460L..880L).all { it == AvatarEmotion.Happy })
        assertTrue(at(960L..1250L).all { it == AvatarEmotion.Surprised })
        val firstHappy = seen.first { it.second == AvatarEmotion.Happy }.first
        assertTrue("Happy applied at $firstHappy ms (cue 400)", firstHappy in 400L..460L)
        var restored: AvatarEmotion? = null
        instrumentation.runOnMainSync { restored = manager.emotion.value.emotion }
        assertEquals("emotion restored after speech", AvatarEmotion.Neutral, restored)
    }
}
