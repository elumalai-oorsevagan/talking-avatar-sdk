package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.AvatarConfig
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.AvatarEventListener
import io.github.elumalaioorsevagan.talkingavatar.LipSyncMode
import io.github.elumalaioorsevagan.talkingavatar.AvatarPresentation
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.ModelInfo
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.render.StreamState
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioProvider
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeakOptions
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechOutcome
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import io.github.elumalaioorsevagan.talkingavatar.spi.AvatarPlaybackEngine
import io.github.elumalaioorsevagan.talkingavatar.spi.PlaybackException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAvatarManagerTest {

    private class FakeEngine : AvatarPlaybackEngine {
        override val status = MutableStateFlow<PlaybackStatus>(PlaybackStatus.Idle)
        private var finish = CompletableDeferred<Unit>()
        var failWith: PlaybackException? = null
        var plays = 0
        var paused = false
        var released = false

        fun completeCurrent() = finish.complete(Unit)

        var position = 42L
        var level = -1f
        override fun positionMs(): Long = if (status.value is PlaybackStatus.Playing) position else -1
        override fun levelAt(positionMs: Long): Float = level

        override suspend fun play(source: AvatarAudioSource, onStarted: () -> Unit) {
            plays++
            failWith?.let { throw it }
            status.value = PlaybackStatus.Playing(0, null)
            onStarted()
            try {
                finish.await()
            } finally {
                finish = CompletableDeferred()
                status.value = PlaybackStatus.Idle
            }
        }

        override fun pause() { paused = true }
        override fun resume() { paused = false }
        override fun release() { released = true }
    }

    private class Recorder : AvatarEventListener {
        val states = mutableListOf<AvatarState>()
        val log = mutableListOf<String>()
        override fun onStateChanged(state: AvatarState) { states += state }
        override fun onSpeakingStarted(speechId: String) { log += "started:$speechId" }
        override fun onSpeakingCompleted(speechId: String, interrupted: Boolean) { log += "completed:$speechId:$interrupted" }
        override fun onListeningStarted() { log += "listening" }
        override fun onListeningStopped() { log += "listeningStopped" }
        override fun onError(error: AvatarError) { log += "error:${error::class.simpleName}" }
        override fun onGestureStarted(gesture: AvatarGesture) { log += "gesture:$gesture" }
        override fun onGestureEnded(gesture: AvatarGesture, interrupted: Boolean) { log += "gestureEnd:$gesture:$interrupted" }
    }

    private val audio = AvatarAudioSource.Bytes(ByteArray(4))

    private fun TestScope.manager(
        config: AvatarConfig = AvatarConfig(),
        engine: AvatarPlaybackEngine? = FakeEngine(),
        renderer: AvatarRenderer? = null,
        stream: AvatarStreamSession? = null,
    ): DefaultAvatarManager {
        val d = StandardTestDispatcher(testScheduler)
        return DefaultAvatarManager(config, d, d, { testScheduler.currentTime }, { engine }, { renderer }, { stream })
    }

    private class FakeRenderer : AvatarRenderer {
        override val state = MutableStateFlow<RendererState>(RendererState.Idle)
        var loads = 0
        var released = false
        override fun load() { loads++; state.value = RendererState.Loading }
        override fun createSurface(context: android.content.Context, poseSource: io.github.elumalaioorsevagan.talkingavatar.render.AvatarPoseSource) = error("unused")
        override fun release() { released = true }
    }

    @Test fun `pose source animates from state and debug override wins`() = runTest {
        val m = manager()
        val pose = io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose()
        m.setState(AvatarState.Happy)
        runCurrent()
        var t = 1_000_000_000L
        repeat(60) { m.poseSource.updatePose(t, pose); t += 16_666_667L }
        assertTrue(pose[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileLeft] > 0.5f)

        val override = io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose().apply { headYaw = 12f }
        @OptIn(io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi::class) m.setDebugPoseOverride(override)
        m.poseSource.updatePose(t, pose)
        assertEquals(12f, pose.headYaw, 0f)
        assertEquals(0f, pose[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileLeft], 0f)
        @OptIn(io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi::class) m.setDebugPoseOverride(null)
        m.poseSource.updatePose(t + 16_666_667L, pose)
        assertTrue(pose[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthSmileLeft] > 0.5f)
        m.destroy()
    }

    private fun DefaultAvatarManager.renderFrames(count: Int, startNanos: Long = 5_000_000_000L): io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose {
        val pose = io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose()
        var t = startNanos
        repeat(count) { poseSource.updatePose(t, pose); t += 16_666_667L }
        return pose
    }

    @Test fun `viseme lip sync follows the playback clock`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.speak(
            AvatarAudioSource.Bytes(ByteArray(4)),
            listOf(VisemeEvent(0, Viseme.SIL), VisemeEvent(30, Viseme.AA), VisemeEvent(400, Viseme.PP)),
        )
        runCurrent()
        engine.position = 200
        val open = m.renderFrames(30)
        assertTrue("jawOpen=${open[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen]}", open[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] > 0.55f)
        engine.position = 600
        val closed = m.renderFrames(30, 6_000_000_000L)
        assertTrue(closed[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] < 0.08f)
        assertTrue(closed[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressLeft] > 0.5f)
        engine.completeCurrent(); advanceUntilIdle()
        val after = m.renderFrames(30, 7_000_000_000L)
        assertTrue(after[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthPressLeft] < 0.05f)
        m.destroy()
    }

    @Test fun `lip sync offset shifts the mouth later`() = runTest {
        val engine = FakeEngine()
        val m = manager(config = AvatarConfig(lipSyncTuning = io.github.elumalaioorsevagan.talkingavatar.LipSyncTuning(offsetMs = 300)), engine = engine)
        m.speak(AvatarAudioSource.Bytes(ByteArray(4)), listOf(VisemeEvent(0, Viseme.SIL), VisemeEvent(250, Viseme.AA)))
        runCurrent()
        engine.position = 400 // 400 - 300 = 100 ms: still silence
        assertTrue(m.renderFrames(30)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] < 0.1f)
        engine.position = 700 // 400 ms: AA
        assertTrue(m.renderFrames(30, 6_000_000_000L)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] > 0.55f)
        engine.completeCurrent(); advanceUntilIdle(); m.destroy()
    }

    @Test fun `amplitude lip sync opens with the audio level and closes in silence`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.speak(AvatarAudioSource.Bytes(ByteArray(4)), null)
        runCurrent()
        assertEquals(LipSyncMode.Amplitude, m.currentSpeech.value?.lipSyncMode)
        engine.level = 0.2f // about -14 dBFS
        assertTrue(m.renderFrames(30)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] > 0.5f)
        engine.level = 0.001f // -60 dBFS, below the gate
        assertTrue(m.renderFrames(30, 6_000_000_000L)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] < 0.05f)
        engine.completeCurrent(); advanceUntilIdle(); m.destroy()
    }

    @Test fun `streamed visemes are appended while playing`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        val stream = kotlinx.coroutines.flow.MutableSharedFlow<VisemeEvent>(extraBufferCapacity = 8)
        m.speak(AvatarSpeechResult(audio = AvatarAudioSource.Bytes(ByteArray(4)), visemeStream = stream))
        runCurrent()
        assertEquals(LipSyncMode.Viseme, m.currentSpeech.value?.lipSyncMode)
        engine.position = 200
        assertTrue(m.renderFrames(20)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] < 0.05f) // nothing streamed yet
        stream.tryEmit(VisemeEvent(100, Viseme.OH))
        runCurrent()
        val pose = m.renderFrames(30, 6_000_000_000L)
        assertTrue(pose[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.MouthFunnel] > 0.45f)
        engine.completeCurrent(); advanceUntilIdle(); m.destroy()
    }

    @Test fun `paused playback closes the mouth`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.speak(AvatarAudioSource.Bytes(ByteArray(4)), listOf(VisemeEvent(0, Viseme.AA)))
        runCurrent()
        engine.position = 100
        assertTrue(m.renderFrames(30)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] > 0.55f)
        engine.status.value = PlaybackStatus.Paused(100, null)
        assertTrue(m.renderFrames(30, 6_000_000_000L)[io.github.elumalaioorsevagan.talkingavatar.render.Blendshape.JawOpen] < 0.05f)
        engine.completeCurrent(); advanceUntilIdle(); m.destroy()
    }

    @Test fun `background pauses speech and foreground resumes it`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.speak(AvatarAudioSource.Bytes(ByteArray(4)), null)
        runCurrent()
        m.onAppBackgrounded()
        assertTrue(engine.paused)
        m.onAppForegrounded()
        assertFalse(engine.paused)
        engine.completeCurrent(); advanceUntilIdle(); m.destroy()
    }

    @Test fun `foreground does not resume a pause the app asked for`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.speak(AvatarAudioSource.Bytes(ByteArray(4)), null)
        runCurrent()
        m.pauseSpeaking()
        m.onAppBackgrounded()
        m.onAppForegrounded()
        assertTrue(engine.paused)
        engine.completeCurrent(); advanceUntilIdle(); m.destroy()
    }

    @Test fun `background stop and continue behaviours`() = runTest {
        val engine = FakeEngine()
        val stop = manager(config = AvatarConfig(backgroundBehavior = io.github.elumalaioorsevagan.talkingavatar.BackgroundBehavior.StopSpeech), engine = engine)
        val handle = stop.speak(AvatarAudioSource.Bytes(ByteArray(4)), null)
        runCurrent()
        stop.onAppBackgrounded()
        advanceUntilIdle()
        assertEquals(SpeechOutcome.Interrupted, handle.await())
        stop.destroy()

        val engine2 = FakeEngine()
        val cont = manager(config = AvatarConfig(backgroundBehavior = io.github.elumalaioorsevagan.talkingavatar.BackgroundBehavior.ContinueSpeech), engine = engine2)
        cont.speak(AvatarAudioSource.Bytes(ByteArray(4)), null)
        runCurrent()
        cont.onAppBackgrounded()
        assertFalse(engine2.paused)
        engine2.completeCurrent(); advanceUntilIdle(); cont.destroy()
    }

    @Test fun `renderer ready emits Initialized once and destroy releases it`() = runTest {
        val r = FakeRenderer()
        val m = manager(renderer = r)
        var inits = 0
        m.addListener(object : AvatarEventListener { override fun onAvatarInitialized() { inits++ } })
        assertTrue(m.obtainRenderer() === r)
        assertTrue(m.obtainRenderer() === r)
        runCurrent()
        assertEquals(1, r.loads)
        r.state.value = RendererState.Ready(ModelInfo("t", emptySet(), emptySet(), null))
        runCurrent()
        assertEquals(1, inits)
        m.destroy()
        assertTrue(r.released)
    }

    @Test fun `renderer failure is reported`() = runTest {
        val r = FakeRenderer()
        val m = manager(renderer = r)
        val rec = Recorder().also(m::addListener)
        m.obtainRenderer()
        runCurrent()
        r.state.value = RendererState.Failed(AvatarError.ModelNotFound("nope"))
        runCurrent()
        assertTrue(rec.log.contains("error:ModelNotFound"))
        m.destroy()
    }

    @Test fun `hybrid presentation follows expand and visibility`() = runTest {
        val s = HybridStreamControllerTest.FakeSession()
        val m = manager(stream = s)
        m.obtainStreamSession()
        val token = Any()
        m.reportViewVisible(token, true)
        m.expand()
        runCurrent()
        assertEquals(1, s.connects)
        s.state.value = StreamState.Live
        runCurrent()
        assertEquals(AvatarPresentation.Stream, m.presentation.value)
        m.collapse()
        runCurrent()
        assertEquals(AvatarPresentation.OnDevice, m.presentation.value)
        m.destroy()
        assertEquals(1, s.disconnects)
    }

    @Test fun `speak audio goes Speaking then Idle and completes`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        val rec = Recorder().also(m::addListener)

        val handle = m.speak(audio)
        runCurrent()
        assertEquals(AvatarState.Speaking, m.state.value)
        assertEquals(42L, m.playbackPositionMs())
        assertTrue(m.currentSpeech.value!!.started)

        engine.completeCurrent()
        runCurrent()
        assertEquals(SpeechOutcome.Completed, handle.await())
        assertEquals(AvatarState.Idle, m.state.value)
        assertNull(m.currentSpeech.value)
        assertEquals(listOf("started:${handle.id}", "completed:${handle.id}:false"), rec.log)
        assertEquals(listOf(AvatarState.Speaking, AvatarState.Idle), rec.states)
        m.destroy()
    }

    @Test fun `speak text uses provider and shows Thinking first`() = runTest {
        val engine = FakeEngine()
        val gate = CompletableDeferred<Unit>()
        var received: String? = null
        val provider = AvatarAudioProvider { req ->
            received = req.text
            gate.await()
            AvatarSpeechResult(audio, visemes = listOf(VisemeEvent(0, Viseme.PP)))
        }
        val m = manager(AvatarConfig(audioProvider = provider), engine)
        val handle = m.speak("Hello")
        runCurrent()
        assertEquals(AvatarState.Thinking, m.state.value)
        assertEquals("Hello", received)
        gate.complete(Unit)
        runCurrent()
        assertEquals(AvatarState.Speaking, m.state.value)
        assertEquals(LipSyncMode.Viseme, m.currentSpeech.value!!.lipSyncMode)
        engine.completeCurrent()
        assertEquals(SpeechOutcome.Completed, handle.await())
        assertEquals(AvatarState.Idle, m.state.value)
        m.destroy()
    }

    @Test fun `speak text without provider fails`() = runTest {
        val m = manager()
        val rec = Recorder().also(m::addListener)
        val outcome = m.speak("Hi").await()
        assertTrue((outcome as SpeechOutcome.Failed).error is AvatarError.ProviderFailed)
        assertEquals(listOf("error:ProviderFailed"), rec.log)
        m.destroy()
    }

    @Test fun `provider exception reported as ProviderFailed`() = runTest {
        val m = manager(AvatarConfig(audioProvider = { throw IllegalStateException("boom") }))
        val outcome = m.speak("Hi").await()
        assertTrue((outcome as SpeechOutcome.Failed).error is AvatarError.ProviderFailed)
        assertEquals(AvatarState.Error, m.state.value)
        m.destroy()
    }

    @Test fun `missing engine fails and Error state returns to Idle after hold`() = runTest {
        val m = manager(AvatarConfig(errorHoldMs = 1000), engine = null)
        val outcome = m.speak(audio).await()
        assertTrue((outcome as SpeechOutcome.Failed).error is AvatarError.AudioPlaybackFailed)
        assertEquals(AvatarState.Error, m.state.value)
        advanceTimeBy(1001)
        assertEquals(AvatarState.Idle, m.state.value)
        m.destroy()
    }

    @Test fun `playback exception maps to error kind`() = runTest {
        val engine = FakeEngine().apply { failWith = PlaybackException(PlaybackException.Kind.Decode, "bad mp3") }
        val m = manager(engine = engine)
        val outcome = m.speak(audio).await()
        assertTrue((outcome as SpeechOutcome.Failed).error is AvatarError.AudioDecodeFailed)
        m.destroy()
    }

    @Test fun `stopSpeaking passes through Stopped to Idle`() = runTest {
        val m = manager()
        val rec = Recorder().also(m::addListener)
        val handle = m.speak(audio)
        runCurrent()
        m.stopSpeaking()
        advanceUntilIdle()
        assertEquals(SpeechOutcome.Interrupted, handle.await())
        assertEquals(listOf(AvatarState.Speaking, AvatarState.Stopped, AvatarState.Idle), rec.states)
        assertTrue(rec.log.contains("completed:${handle.id}:true"))
        m.destroy()
    }

    @Test fun `setState Listening while speaking interrupts speech`() = runTest {
        val m = manager()
        val rec = Recorder().also(m::addListener)
        val handle = m.speak(audio)
        runCurrent()
        m.setState(AvatarState.Listening)
        advanceUntilIdle()
        assertEquals(SpeechOutcome.Interrupted, handle.await())
        assertEquals(AvatarState.Listening, m.state.value)
        assertTrue(rec.log.contains("listening"))
        m.destroy()
    }

    @Test fun `handle cancel returns to Idle`() = runTest {
        val m = manager()
        val handle = m.speak(audio)
        runCurrent()
        handle.cancel()
        advanceUntilIdle()
        assertEquals(SpeechOutcome.Interrupted, handle.await())
        assertEquals(AvatarState.Idle, m.state.value)
        m.destroy()
    }

    @Test fun `queued speech plays in order without Idle in between`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        val rec = Recorder().also(m::addListener)
        val first = m.speak(audio)
        val second = m.speak(audio, options = SpeakOptions(interrupt = false))
        runCurrent()
        assertEquals(1, engine.plays)
        engine.completeCurrent()
        runCurrent()
        assertEquals(SpeechOutcome.Completed, first.await())
        assertEquals(2, engine.plays)
        assertEquals(AvatarState.Speaking, m.state.value)
        engine.completeCurrent()
        assertEquals(SpeechOutcome.Completed, second.await())
        assertEquals(listOf(AvatarState.Speaking, AvatarState.Idle), rec.states)
        m.destroy()
    }

    @Test fun `interrupting speech cancels the previous one`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        val first = m.speak(audio)
        runCurrent()
        val second = m.speak(audio)
        runCurrent()
        assertEquals(SpeechOutcome.Interrupted, first.await())
        assertEquals(AvatarState.Speaking, m.state.value)
        engine.completeCurrent()
        assertEquals(SpeechOutcome.Completed, second.await())
        m.destroy()
    }

    @Test fun `happy while speaking changes emotion not state`() = runTest {
        val m = manager()
        m.speak(audio)
        runCurrent()
        m.setState(AvatarState.Happy)
        assertEquals(AvatarState.Speaking, m.state.value)
        assertEquals(AvatarEmotion.Happy, m.emotion.value.emotion)
        m.destroy()
    }

    @Test fun `speech emotion is restored afterwards`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.setEmotion(AvatarEmotion.Concerned)
        val h = m.speak(audio, options = SpeakOptions(emotion = AvatarEmotion.Excited))
        runCurrent()
        assertEquals(AvatarEmotion.Excited, m.emotion.value.emotion)
        engine.completeCurrent()
        h.await()
        assertEquals(AvatarEmotion.Concerned, m.emotion.value.emotion)
        m.destroy()
    }

    @Test fun `reaction returns to previous base state`() = runTest {
        val m = manager(AvatarConfig(reactionHoldMs = 500))
        m.setState(AvatarState.Listening)
        m.setState(AvatarState.Confused)
        assertEquals(AvatarState.Confused, m.state.value)
        advanceTimeBy(501)
        assertEquals(AvatarState.Listening, m.state.value)
        m.destroy()
    }

    @Test fun `setState Speaking is ignored`() = runTest {
        val m = manager()
        m.setState(AvatarState.Speaking)
        assertEquals(AvatarState.Idle, m.state.value)
        m.destroy()
    }

    @Test fun `amplitude mode when no visemes`() = runTest {
        val m = manager()
        m.speak(audio)
        runCurrent()
        assertEquals(LipSyncMode.Amplitude, m.currentSpeech.value!!.lipSyncMode)
        m.destroy()
    }

    @Test fun `expand collapse and resize`() = runTest {
        val m = manager()
        val events = mutableListOf<Boolean>()
        m.addListener(object : AvatarEventListener {
            override fun onExpandedChanged(expanded: Boolean) { events += expanded }
        })
        m.setAvatarSize(120, 120)
        m.expand()
        assertEquals(AvatarSize.Expanded, m.layout.value.size)
        m.collapse()
        assertEquals(AvatarSize(120, 120), m.layout.value.size)
        m.expand()
        m.setAvatarSize(AvatarSize.Small)
        assertFalse(m.layout.value.expanded)
        assertEquals(AvatarSize.Small, m.layout.value.size)
        assertEquals(listOf(true, false, true, false), events)
        m.destroy()
    }

    @Test fun `gesture priority and auto end`() = runTest {
        val m = manager()
        val rec = Recorder().also(m::addListener)
        assertTrue(m.playGesture(AvatarGesture.Greeting))
        assertFalse(m.playGesture(AvatarGesture.Explain))
        assertTrue(m.playGesture(AvatarGesture.Wave))
        advanceTimeBy(AvatarGesture.Wave.nominalDurationMs + 1)
        assertNull(m.activeGesture.value)
        assertEquals(
            listOf("gesture:Greeting", "gestureEnd:Greeting:true", "gesture:Wave", "gestureEnd:Wave:false"),
            rec.log,
        )
        m.destroy()
    }

    @Test fun `gestures disabled`() = runTest {
        val m = manager(AvatarConfig(enableGestures = false))
        assertFalse(m.playGesture(AvatarGesture.Wave))
        m.destroy()
    }

    @Test fun `throwing listener does not break others`() = runTest {
        val m = manager()
        m.addListener(object : AvatarEventListener {
            override fun onStateChanged(state: AvatarState) = throw RuntimeException("host bug")
        })
        val rec = Recorder().also(m::addListener)
        m.setState(AvatarState.Thinking)
        assertEquals(listOf(AvatarState.Thinking), rec.states)
        m.destroy()
    }

    @Test fun `events flow emits`() = runTest {
        val m = manager()
        val first = async { m.events.first() }
        runCurrent()
        m.dispatchClick()
        assertEquals(AvatarEvent.Clicked, first.await())
        m.destroy()
    }

    @Test fun `destroy releases engine and interrupts speech`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        val h = m.speak(audio)
        runCurrent()
        m.destroy()
        assertTrue(engine.released)
        assertEquals(SpeechOutcome.Interrupted, h.await())
        assertTrue(m.isDestroyed)
        m.setState(AvatarState.Listening) // ignored, no crash
        assertTrue(m.speak(audio).await() is SpeechOutcome.Failed)
    }

    @Test fun `pause and resume forward to engine`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.speak(audio)
        runCurrent()
        m.pauseSpeaking()
        assertTrue(engine.paused)
        m.resumeSpeaking()
        assertFalse(engine.paused)
        m.destroy()
    }


    @Test fun `emotion cues apply at their audio clock time and are restored after speech`() = runTest {
        val engine = FakeEngine().apply { position = 0 }
        val m = manager(engine = engine)
        m.setEmotion(AvatarEmotion.Concerned, 0.4f)
        val h = m.speak(
            AvatarSpeechResult(
                audio,
                emotions = listOf(
                    io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue(800, AvatarEmotion.Excited, 0.9f),
                    io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue(300, AvatarEmotion.Happy, 0.5f), // unsorted on purpose
                ),
            ),
        )
        runCurrent()
        advanceTimeBy(100)
        assertEquals(AvatarEmotion.Concerned, m.emotion.value.emotion) // clock at 0: nothing yet
        engine.position = 350
        advanceTimeBy(25)
        assertEquals(io.github.elumalaioorsevagan.talkingavatar.EmotionState(AvatarEmotion.Happy, 0.5f), m.emotion.value)
        // Wall time alone does not advance cues: they follow the audio clock (e.g. while buffering).
        advanceTimeBy(2_000)
        assertEquals(AvatarEmotion.Happy, m.emotion.value.emotion)
        engine.position = 820
        advanceTimeBy(25)
        assertEquals(io.github.elumalaioorsevagan.talkingavatar.EmotionState(AvatarEmotion.Excited, 0.9f), m.emotion.value)
        engine.completeCurrent()
        h.await()
        assertEquals(io.github.elumalaioorsevagan.talkingavatar.EmotionState(AvatarEmotion.Concerned, 0.4f), m.emotion.value)
        m.destroy()
    }

    @Test fun `emotion cues are ignored when emotions are disabled`() = runTest {
        val engine = FakeEngine().apply { position = 1_000 }
        val m = manager(AvatarConfig(enableEmotions = false), engine = engine)
        m.speak(AvatarSpeechResult(audio, emotions = listOf(io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue(0, AvatarEmotion.Sad))))
        runCurrent(); advanceTimeBy(100)
        assertEquals(AvatarEmotion.Neutral, m.emotion.value.emotion)
        m.destroy()
    }

    @Test fun `gesture lasts as long as the model clip and requests it in the pose`() = runTest {
        val r = FakeRenderer()
        val m = manager(renderer = r)
        m.obtainRenderer(); runCurrent()
        r.state.value = RendererState.Ready(
            ModelInfo("t", emptySet(), emptySet(), null, gestureClips = mapOf(AvatarGesture.Wave to 3_500L)),
        )
        runCurrent()
        assertTrue(m.playGesture(AvatarGesture.Wave))
        val pose = m.renderFrames(10)
        assertEquals(AvatarGesture.Wave, pose.clipGesture)
        advanceTimeBy(AvatarGesture.Wave.nominalDurationMs + 1)
        assertEquals(AvatarGesture.Wave, m.activeGesture.value?.gesture) // still running: clip is longer
        advanceTimeBy(3_500L - AvatarGesture.Wave.nominalDurationMs)
        assertNull(m.activeGesture.value)

        // A gesture without a clip keeps its nominal length and requests no clip.
        assertTrue(m.playGesture(AvatarGesture.Nod))
        assertNull(m.renderFrames(5, 9_000_000_000L).clipGesture)
        advanceTimeBy(AvatarGesture.Nod.nominalDurationMs + 1)
        assertNull(m.activeGesture.value)
        m.destroy()
    }

    @OptIn(io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi::class)
    @Test fun `debug snapshot reports speech, viseme and closure timing`() = runTest {
        val engine = FakeEngine()
        val m = manager(engine = engine)
        m.setEmotion(AvatarEmotion.Happy, 0.5f)
        m.speak(audio, listOf(VisemeEvent(0, Viseme.SIL), VisemeEvent(100, Viseme.AA), VisemeEvent(400, Viseme.PP), VisemeEvent(520, Viseme.AA)))
        runCurrent()
        engine.position = 250
        m.renderFrames(20)
        var s = m.debugSnapshot()
        assertEquals(AvatarState.Speaking, s.state)
        assertEquals(LipSyncMode.Viseme, s.lipSyncMode)
        assertEquals(250L, s.playbackPositionMs)
        assertEquals(Viseme.AA, s.currentViseme)
        assertTrue(s.mouthActivity > 0.99f)
        assertEquals(0.5f, s.emotion.intensity, 0f)

        // Drive the clock through the closure frame by frame (16 ms per frame, like a 60 Hz display).
        val pose = io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose()
        var t = 6_000_000_000L
        for (pos in 260L..600L step 16) { engine.position = pos; m.poseSource.updatePose(t, pose); t += 16_666_667L }
        s = m.debugSnapshot()
        assertEquals(1, s.lipClosures.measured)
        assertEquals(0, s.lipClosures.missed)
        assertTrue("delta=${s.lipClosures.lastDeltaMs}", s.lipClosures.maxAbsDeltaMs <= 40)
        engine.completeCurrent(); advanceUntilIdle()
        s = m.debugSnapshot()
        assertNull(s.speechId)
        assertNull(s.currentViseme)
        assertEquals(1, s.lipClosures.measured) // kept after the utterance for the panel
        m.destroy()
    }
}
