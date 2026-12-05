package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.ActiveGesture
import io.github.elumalaioorsevagan.talkingavatar.ActiveSpeech
import io.github.elumalaioorsevagan.talkingavatar.AvatarConfig
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarEventListener
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarLayoutState
import io.github.elumalaioorsevagan.talkingavatar.AvatarLogger
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarMargins
import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.EmotionState
import io.github.elumalaioorsevagan.talkingavatar.BackgroundBehavior
import io.github.elumalaioorsevagan.talkingavatar.LipSyncMode
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugSnapshot
import io.github.elumalaioorsevagan.talkingavatar.LipClosureStats
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.AvatarPresentation
import io.github.elumalaioorsevagan.talkingavatar.internal.anim.AnimationOrchestrator
import io.github.elumalaioorsevagan.talkingavatar.internal.lipsync.LipSyncSource
import io.github.elumalaioorsevagan.talkingavatar.internal.lipsync.VisemeTimeline
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPoseSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarPreset
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeakOptions
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechHandle
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechOutcome
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechRequest
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeParsers
import io.github.elumalaioorsevagan.talkingavatar.spi.AvatarPlaybackEngine
import io.github.elumalaioorsevagan.talkingavatar.spi.PlaybackException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/**
 * Default [AvatarManager]. All mutable state is confined to [mainDispatcher]; the provider runs
 * on [ioDispatcher].
 */
internal class DefaultAvatarManager(
    override val config: AvatarConfig,
    mainDispatcher: CoroutineDispatcher,
    private val ioDispatcher: CoroutineDispatcher,
    private val clockMs: () -> Long,
    private val playbackEngineFactory: () -> AvatarPlaybackEngine?,
    private val rendererFactory: (AvatarModelSource) -> AvatarRenderer? = { null },
    private val streamSessionFactory: () -> AvatarStreamSession? = { null },
    animationRandom: Random = Random.Default,
    reducedMotion: () -> Boolean = { false },
    private val onDestroyed: (DefaultAvatarManager) -> Unit = {},
) : AvatarManager {

    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val log = config.logger

    private val stateMachine = AvatarStateMachine()
    private val gestures = GestureArbiter()
    private val listeners = CopyOnWriteArrayList<AvatarEventListener>()

    private val _state = MutableStateFlow(AvatarState.Idle)
    private val _emotion = MutableStateFlow(EmotionState())
    private val _activeGesture = MutableStateFlow<ActiveGesture?>(null)
    private val _layout = MutableStateFlow(
        AvatarLayoutState(
            size = config.defaultSize,
            collapsedSize = config.defaultSize,
            expanded = false,
            position = config.defaultPosition,
            margins = config.margins,
            draggable = config.draggable,
        ),
    )
    private val _currentSpeech = MutableStateFlow<ActiveSpeech?>(null)
    private val _events = MutableSharedFlow<AvatarEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val engine = MutableStateFlow<AvatarPlaybackEngine?>(null)

    override val state: StateFlow<AvatarState> = _state.asStateFlow()
    override val emotion: StateFlow<EmotionState> = _emotion.asStateFlow()
    override val activeGesture: StateFlow<ActiveGesture?> = _activeGesture.asStateFlow()
    override val layout: StateFlow<AvatarLayoutState> = _layout.asStateFlow()
    override val currentSpeech: StateFlow<ActiveSpeech?> = _currentSpeech.asStateFlow()
    override val events: SharedFlow<AvatarEvent> = _events.asSharedFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val playback: StateFlow<PlaybackStatus> = engine
        .flatMapLatest { it?.status ?: flowOf(PlaybackStatus.Idle) }
        .stateIn(scope, SharingStarted.Eagerly, PlaybackStatus.Idle)

    @Volatile
    override var isDestroyed: Boolean = false
        private set

    // Speech bookkeeping (main thread only).
    private val speechMutex = Mutex()
    private val speechJobs = LinkedHashMap<String, Job>()
    private var speechCounter = 0
    private var emotionBeforeSpeech: EmotionState? = null
    /** Id of the speech that set the current Thinking/Speaking base state, if any. */
    private var speechStateOwner: String? = null

    private var reactionJob: Job? = null
    private var stoppedJob: Job? = null
    private var gestureJob: Job? = null

    // ------------------------------------------------------------------ layout

    override fun setAvatarSize(widthDp: Int, heightDp: Int, animate: Boolean) =
        setAvatarSize(AvatarSize(widthDp, heightDp), animate)

    override fun setAvatarSize(size: AvatarSize, animate: Boolean) {
        if (checkDestroyed("setAvatarSize")) return
        val wasExpanded = _layout.value.expanded
        _layout.value = _layout.value.copy(size = size, collapsedSize = size, expanded = false, animate = animate)
        if (wasExpanded) {
            emit(AvatarEvent.ExpandedChanged(false))
            updateHybrid()
        }
    }

    override fun setPosition(position: AvatarPosition, margins: AvatarMargins?, animate: Boolean) {
        if (checkDestroyed("setPosition")) return
        val current = _layout.value
        _layout.value = current.copy(position = position, margins = margins ?: current.margins, animate = animate)
    }

    override fun setDraggable(draggable: Boolean) {
        if (checkDestroyed("setDraggable")) return
        _layout.value = _layout.value.copy(draggable = draggable, animate = false)
    }

    override fun expand() {
        if (checkDestroyed("expand")) return
        val current = _layout.value
        if (current.expanded) return
        _layout.value = current.copy(size = config.expandedSize, expanded = true, animate = true)
        emit(AvatarEvent.ExpandedChanged(true))
        updateHybrid()
    }

    override fun collapse() {
        if (checkDestroyed("collapse")) return
        val current = _layout.value
        if (!current.expanded) return
        _layout.value = current.copy(size = current.collapsedSize, expanded = false, animate = true)
        emit(AvatarEvent.ExpandedChanged(false))
        updateHybrid()
    }

    override fun toggleExpanded() = if (_layout.value.expanded) collapse() else expand()

    // --------------------------------------------------------------- behaviour

    override fun setState(state: AvatarState) {
        if (checkDestroyed("setState")) return
        val speaking = isSpeechActive()
        when (state) {
            AvatarState.Speaking ->
                log.log(AvatarLogger.Level.Warn, "setState(Speaking) ignored: Speaking follows audio playback. Use speak().", null)

            AvatarState.Stopped -> stopSpeaking()

            AvatarState.Happy, AvatarState.Confused -> if (speaking) {
                setEmotion(if (state == AvatarState.Happy) AvatarEmotion.Happy else AvatarEmotion.Confused)
            } else {
                showReaction(state, config.reactionHoldMs)
            }

            AvatarState.Error -> {
                speechStateOwner = null
                if (speaking) cancelAllSpeech()
                showReaction(AvatarState.Error, config.errorHoldMs)
            }

            AvatarState.Idle, AvatarState.Listening, AvatarState.Thinking -> {
                speechStateOwner = null
                if (speaking) cancelAllSpeech()
                applyChange(stateMachine.setBase(state))
            }
        }
    }

    override fun setEmotion(emotion: AvatarEmotion, intensity: Float) {
        if (checkDestroyed("setEmotion")) return
        if (!config.enableEmotions) {
            log.log(AvatarLogger.Level.Debug, "setEmotion ignored: emotions disabled in config", null)
            return
        }
        updateEmotion(EmotionState(emotion, intensity.coerceIn(0f, 1f)))
    }

    override fun playGesture(gesture: AvatarGesture, priority: Int): Boolean {
        if (checkDestroyed("playGesture")) return false
        if (!config.enableGestures) return false
        return when (val decision = gestures.request(gesture, priority, clockMs())) {
            GestureArbiter.Decision.Rejected -> false
            is GestureArbiter.Decision.Started -> {
                gestureJob?.cancel()
                decision.replaced?.let { emit(AvatarEvent.GestureEnded(it.gesture, interrupted = true)) }
                _activeGesture.value = decision.gesture
                emit(AvatarEvent.GestureStarted(gesture))
                gestureJob = scope.launch {
                    delay(gestureClipMs(gesture) ?: gesture.nominalDurationMs)
                    gestures.finish(decision.gesture)?.let {
                        _activeGesture.value = null
                        emit(AvatarEvent.GestureEnded(it.gesture, interrupted = false))
                    }
                }
                true
            }
        }
    }

    override fun stopGesture() {
        if (checkDestroyed("stopGesture")) return
        gestureJob?.cancel()
        gestures.clear()?.let {
            _activeGesture.value = null
            emit(AvatarEvent.GestureEnded(it.gesture, interrupted = true))
        }
    }

    // ------------------------------------------------------------------ speech

    override fun speak(text: String, options: SpeakOptions): SpeechHandle {
        val provider = config.audioProvider
        if (provider == null) {
            return failedHandle(AvatarError.ProviderFailed("No AvatarAudioProvider configured in AvatarConfig"))
        }
        if (text.isBlank()) return failedHandle(AvatarError.ProviderFailed("Text is blank"))
        return startSpeech(options, fromProvider = true) {
            withContext(ioDispatcher) { provider.generateSpeech(SpeechRequest(text, options.emotion)) }
        }
    }

    override fun speak(audio: AvatarAudioSource, visemes: List<VisemeEvent>?, options: SpeakOptions): SpeechHandle =
        speak(AvatarSpeechResult(audio = audio, visemes = visemes), options)

    override fun speak(result: AvatarSpeechResult, options: SpeakOptions): SpeechHandle =
        startSpeech(options, fromProvider = false) { result }

    override fun pauseSpeaking() {
        if (checkDestroyed("pauseSpeaking")) return
        pausedByUser = true
        engine.value?.pause()
    }

    override fun resumeSpeaking() {
        if (checkDestroyed("resumeSpeaking")) return
        pausedByUser = false
        pausedByBackground = false
        engine.value?.resume()
    }

    private var pausedByUser = false
    private var pausedByBackground = false

    /** Process went to the background (all activities stopped): apply [AvatarConfig.backgroundBehavior]. */
    internal fun onAppBackgrounded() {
        if (isDestroyed || !isSpeechActive()) return
        when (config.backgroundBehavior) {
            BackgroundBehavior.PauseSpeech -> {
                engine.value?.pause()
                pausedByBackground = true
            }
            BackgroundBehavior.StopSpeech -> stopSpeaking()
            BackgroundBehavior.ContinueSpeech -> Unit
        }
    }

    /** Process came back to the foreground: undo a background pause (but not a pause the app asked for). */
    internal fun onAppForegrounded() {
        if (!pausedByBackground) return
        pausedByBackground = false
        if (!isDestroyed && !pausedByUser) engine.value?.resume()
    }

    override fun stopSpeaking() {
        if (checkDestroyed("stopSpeaking")) return
        val hadSpeech = isSpeechActive()
        speechStateOwner = null
        cancelAllSpeech()
        if (hadSpeech || stateMachine.base == AvatarState.Speaking) {
            applyChange(stateMachine.showStopped())
            stoppedJob?.cancel()
            stoppedJob = scope.launch {
                // Stopped is transient: observers receive Speaking→Stopped then Stopped→Idle.
                applyChange(stateMachine.settleStopped())
            }
        }
    }

    override fun playbackPositionMs(): Long = engine.value?.positionMs() ?: -1L

    private fun isSpeechActive(): Boolean = speechJobs.isNotEmpty()

    private fun cancelAllSpeech() {
        // Copy: completion handlers remove entries.
        speechJobs.values.toList().forEach { it.cancel() }
    }

    private fun startSpeech(
        options: SpeakOptions,
        fromProvider: Boolean,
        source: suspend () -> AvatarSpeechResult,
    ): SpeechHandle {
        if (isDestroyed) return failedHandle(AvatarError.InvalidState("AvatarManager is destroyed"))
        val id = "speech-${++speechCounter}"
        val outcome = CompletableDeferred<SpeechOutcome>()
        if (options.interrupt) cancelAllSpeech()

        val job = scope.launch {
            speechMutex.withLock { runSpeech(id, options, fromProvider, source, outcome) }
        }
        speechJobs[id] = job
        job.invokeOnCompletion {
            speechJobs.remove(id)
            outcome.complete(SpeechOutcome.Interrupted) // no-op if already completed
        }
        return object : SpeechHandle {
            override val id: String = id
            override suspend fun await(): SpeechOutcome = outcome.await()
            override fun cancel() = job.cancel()
        }
    }

    private suspend fun runSpeech(
        id: String,
        options: SpeakOptions,
        fromProvider: Boolean,
        source: suspend () -> AvatarSpeechResult,
        outcome: CompletableDeferred<SpeechOutcome>,
    ) {
        var started = false
        try {
            if (fromProvider) {
                stateMachine.endReaction()?.let(::applyChange)
                applyChange(stateMachine.setBase(AvatarState.Thinking))
                speechStateOwner = id
            }

            val result = try {
                source()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw SpeechFailure(AvatarError.ProviderFailed("AvatarAudioProvider failed: ${e.message}", e))
            }

            val visemes = result.visemes?.let { raw ->
                val normalized = VisemeParsers.normalize(raw)
                normalized.warnings.forEach { log.log(AvatarLogger.Level.Warn, "Visemes ($id): $it", null) }
                normalized.events
            }

            val playbackEngine = engine.value ?: playbackEngineFactory()?.also { engine.value = it }
                ?: throw SpeechFailure(
                    AvatarError.AudioPlaybackFailed(
                        "No playback engine configured. Add the avatar-audio module or set AvatarConfig.playbackEngineFactory.",
                    ),
                )

            options.emotion?.let { emotion ->
                if (config.enableEmotions) {
                    emotionBeforeSpeech = _emotion.value
                    updateEmotion(EmotionState(emotion))
                }
            }

            val speech = ActiveSpeech(
                id = id,
                visemes = visemes,
                emotions = result.emotions,
                lipSyncMode = resolveLipSyncMode(hasVisemes = !visemes.isNullOrEmpty() || result.visemeStream != null),
                durationMs = result.durationMs,
                started = false,
            )
            activeTimeline = VisemeTimeline(visemes ?: emptyList())
            activeTimelineId = id
            result.visemeStream?.let { stream ->
                val timeline = activeTimeline
                visemeStreamJob = scope.launch {
                    try {
                        stream.collect { event ->
                            if (activeTimelineId == id) timeline?.append(event)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log.log(AvatarLogger.Level.Warn, "Viseme stream ($id) failed: ${e.message}; mouth stays closed for the rest", e)
                    }
                }
            }
            _currentSpeech.value = speech

            val cues = result.emotions?.takeIf { config.enableEmotions }?.sortedBy { it.timeMs }
            if (!cues.isNullOrEmpty()) {
                emotionCueJob?.cancel()
                emotionCueJob = scope.launch { runEmotionCues(id, cues, playbackEngine) }
            }

            try {
                playbackEngine.play(result.audio) {
                    if (!started) {
                        started = true
                        _currentSpeech.value = speech.copy(started = true)
                        stateMachine.endReaction()?.let(::applyChange)
                        applyChange(stateMachine.setBase(AvatarState.Speaking))
                        speechStateOwner = id
                        emit(AvatarEvent.SpeakingStarted(id))
                    }
                }
            } catch (e: PlaybackException) {
                throw SpeechFailure(e.toAvatarError())
            }

            finishSpeech(id, started, interrupted = false)
            outcome.complete(SpeechOutcome.Completed)
        } catch (e: SpeechFailure) {
            finishSpeech(id, started, interrupted = true)
            emit(AvatarEvent.Error(e.error))
            showReaction(AvatarState.Error, config.errorHoldMs, newBase = AvatarState.Idle)
            outcome.complete(SpeechOutcome.Failed(e.error))
        } catch (e: CancellationException) {
            finishSpeech(id, started, interrupted = true)
            outcome.complete(SpeechOutcome.Interrupted)
            throw e
        }
    }

    /** Applies timed [EmotionCue]s when the audio clock reaches them (polled every [cuePollMs]). */
    private suspend fun runEmotionCues(id: String, cues: List<EmotionCue>, engine: AvatarPlaybackEngine) {
        var next = 0
        while (next < cues.size) {
            val speech = _currentSpeech.value
            if (speech == null || speech.id != id) return
            val pos = if (speech.started) engine.positionMs() else -1L
            while (pos >= 0 && next < cues.size && cues[next].timeMs <= pos) {
                val cue = cues[next++]
                if (emotionBeforeSpeech == null) emotionBeforeSpeech = _emotion.value
                updateEmotion(EmotionState(cue.emotion, cue.intensity.coerceIn(0f, 1f)))
            }
            delay(cuePollMs)
        }
    }

    private var emotionCueJob: Job? = null
    private val cuePollMs = 20L

    private fun finishSpeech(id: String, started: Boolean, interrupted: Boolean) {
        if (_currentSpeech.value?.id == id) {
            emotionCueJob?.cancel()
            emotionCueJob = null
        }
        if (_currentSpeech.value?.id == id) _currentSpeech.value = null
        pausedByUser = false
        pausedByBackground = false
        if (activeTimelineId == id) {
            visemeStreamJob?.cancel()
            visemeStreamJob = null
            activeTimeline = null
            activeTimelineId = null
        }
        emotionBeforeSpeech?.let {
            emotionBeforeSpeech = null
            updateEmotion(it)
        }
        if (started) emit(AvatarEvent.SpeakingCompleted(id, interrupted))
        // Only return to Idle if this speech still owns the state (setState/stopSpeaking already moved on
        // otherwise). A queued utterance keeps the current state to avoid an Idle flicker.
        if (speechStateOwner == id) {
            speechStateOwner = null
            val othersWaiting = speechJobs.keys.any { it != id && speechJobs[it]?.isActive == true }
            if (!othersWaiting) applyChange(stateMachine.setBase(AvatarState.Idle))
        }
    }

    private fun resolveLipSyncMode(hasVisemes: Boolean): LipSyncMode = when (config.effectiveLipSyncMode) {
        LipSyncMode.Auto -> if (hasVisemes) LipSyncMode.Viseme else LipSyncMode.Amplitude
        else -> config.effectiveLipSyncMode
    }

    private fun failedHandle(error: AvatarError): SpeechHandle {
        log.log(AvatarLogger.Level.Error, "speak failed: ${error.message}", error.cause)
        if (!isDestroyed) emit(AvatarEvent.Error(error))
        val outcome = SpeechOutcome.Failed(error)
        val id = "speech-${++speechCounter}"
        return object : SpeechHandle {
            override val id: String = id
            override suspend fun await(): SpeechOutcome = outcome
            override fun cancel() = Unit
        }
    }

    private class SpeechFailure(val error: AvatarError) : Exception(error.message, error.cause)

    private fun PlaybackException.toAvatarError(): AvatarError = when (kind) {
        PlaybackException.Kind.Decode -> AvatarError.AudioDecodeFailed(message ?: "Decode failed", this)
        PlaybackException.Kind.Output -> AvatarError.AudioPlaybackFailed(message ?: "Playback failed", this)
        PlaybackException.Kind.FocusLost -> AvatarError.AudioFocusLost(message ?: "Audio focus lost")
        PlaybackException.Kind.Network -> AvatarError.NetworkError(message ?: "Network error", this)
    }

    // ------------------------------------------------------------ state helpers

    private fun showReaction(state: AvatarState, holdMs: Long, newBase: AvatarState? = null) {
        newBase?.let { applyChange(stateMachine.setBase(it)) }
        applyChange(stateMachine.showReaction(state))
        reactionJob?.cancel()
        reactionJob = scope.launch {
            delay(holdMs)
            applyChange(stateMachine.endReaction())
        }
    }

    private fun applyChange(change: AvatarStateMachine.Change?) {
        if (change == null) return
        if (!change.toVisible.isReaction) reactionJob?.cancel()
        if (change.toVisible != AvatarState.Stopped) stoppedJob?.cancel()
        if (change.visibleChanged) {
            _state.value = change.toVisible
            emit(AvatarEvent.StateChanged(change.fromVisible, change.toVisible))
        }
        if (change.baseChanged) {
            if (change.fromBase == AvatarState.Listening) emit(AvatarEvent.ListeningStopped)
            if (change.toBase == AvatarState.Listening) emit(AvatarEvent.ListeningStarted)
        }
    }

    private fun updateEmotion(value: EmotionState) {
        if (_emotion.value == value) return
        _emotion.value = value
        animation.setEmotion(value.emotion, value.intensity)
        emit(AvatarEvent.EmotionChanged(value))
    }

    // --------------------------------------------------------------- rendering

    private var renderer: AvatarRenderer? = null
    private var streamSession: AvatarStreamSession? = null
    private val _rendererState = MutableStateFlow<RendererState>(RendererState.Idle)
    override val rendererState: StateFlow<RendererState> = _rendererState.asStateFlow()
    private var debugPose: AvatarPose? = null

    /** Viseme timeline of the utterance being played (Mode A); appended to by streaming visemes. */
    private var activeTimeline: VisemeTimeline? = null
    private var activeTimelineId: String? = null
    private var visemeStreamJob: Job? = null

    private val lipSyncSource = LipSyncSource { f ->
        val speech = _currentSpeech.value ?: return@LipSyncSource
        val eng = engine.value ?: return@LipSyncSource
        if (!speech.started || eng.status.value is PlaybackStatus.Paused) return@LipSyncSource
        val pos = eng.positionMs()
        if (pos < 0) return@LipSyncSource
        f.playing = true
        f.mode = speech.lipSyncMode
        f.positionMs = (pos - config.lipSyncTuning.offsetMs).coerceAtLeast(0)
        f.rawPositionMs = pos
        if (f.mode == LipSyncMode.Viseme) {
            f.timeline = if (activeTimelineId == speech.id) activeTimeline else null
        } else {
            f.level = eng.levelAt(f.positionMs)
        }
    }

    private val animation = AnimationOrchestrator(
        random = animationRandom,
        idleMotionEnabled = config.enableIdleMotion,
        reducedMotion = reducedMotion,
        lipSyncSource = lipSyncSource,
        silenceThresholdDb = config.lipSyncTuning.silenceThresholdDb,
        amplitudeSensitivity = config.lipSyncTuning.sensitivity,
        gestureSource = { f ->
            val active = gestures.active
            if (active != null) {
                f.active = active
                val clipMs = gestureClipMs(active.gesture)
                f.hasClip = clipMs != null
                f.durationSec = (clipMs ?: active.gesture.nominalDurationMs) / 1000f
            }
        },
    )

    @AvatarDebugApi
    override fun debugSnapshot(): AvatarDebugSnapshot {
        val pose = animation.lastPose
        val c = animation.lipSync.closures.current
        val speech = _currentSpeech.value
        return AvatarDebugSnapshot(
            state = _state.value,
            emotion = _emotion.value,
            gesture = gestures.active?.gesture,
            clipGesture = pose.clipGesture,
            speechId = speech?.id,
            lipSyncMode = speech?.lipSyncMode,
            playbackPositionMs = playbackPositionMs(),
            currentViseme = if (speech != null) animation.lipSync.currentViseme else null, // last frame may predate the end
            mouthActivity = animation.lipSync.activityLevel,
            jawOpen = pose[Blendshape.JawOpen],
            lipClosures = LipClosureStats(c.measured, c.missed, c.meanDeltaMs, c.maxAbsDeltaMs, c.lastDeltaMs),
        )
    }

    /** Clip length if the loaded model has a glTF clip for [gesture]. */
    private fun gestureClipMs(gesture: AvatarGesture): Long? =
        (_rendererState.value as? RendererState.Ready)?.model?.gestureClips?.get(gesture)

    /**
     * Procedural animation driven by [state] (breathing, head motion, blinks, gaze, expressions),
     * or the debug override when one is set.
     */
    override val poseSource: AvatarPoseSource = AvatarPoseSource { frameTimeNanos, pose ->
        val override = debugPose
        if (override != null) pose.copyFrom(override) else animation.update(frameTimeNanos, _state.value, pose)
    }

    @AvatarDebugApi
    override fun setDebugPoseOverride(pose: AvatarPose?) {
        debugPose = pose
    }

    private val _avatarModel = MutableStateFlow(config.model)
    override val avatarModel: StateFlow<AvatarModelSource> = _avatarModel.asStateFlow()
    private val _appearance = MutableStateFlow(config.appearance)
    override val appearance: StateFlow<AvatarAppearance> = _appearance.asStateFlow()

    override fun setAvatar(model: AvatarModelSource, appearance: AvatarAppearance) {
        if (isDestroyed) return
        val r = renderer
        if (r == null) {
            // Not rendering yet: the first renderer will load this model.
            _avatarModel.value = model
            _appearance.value = appearance
            return
        }
        val accepted = r.switchModel(model) { error ->
            if (error != null) {
                log.log(AvatarLogger.Level.Error, "Avatar switch failed: ${error.message}", error.cause)
                emit(AvatarEvent.Error(error))
            } else {
                (r.state.value as? RendererState.Ready)?.let { emit(AvatarEvent.AvatarChanged(it.model)) }
            }
        }
        if (!accepted) {
            emit(AvatarEvent.Error(AvatarError.InvalidState("The configured renderer can't switch avatars at runtime")))
            return
        }
        _avatarModel.value = model
        setAppearance(appearance)
    }

    override fun setAvatar(preset: AvatarPreset): Unit = setAvatar(preset.model, preset.appearance)

    override fun setAppearance(appearance: AvatarAppearance) {
        if (isDestroyed) return
        _appearance.value = appearance
        renderer?.setAppearance(appearance)
    }

    override fun obtainRenderer(): AvatarRenderer? {
        if (isDestroyed) return null
        renderer?.let { return it }
        val created = try {
            rendererFactory(_avatarModel.value)
        } catch (e: Exception) {
            val error = AvatarError.RendererInitFailed("Renderer factory failed: ${e.message}", e)
            _rendererState.value = RendererState.Failed(error)
            emit(AvatarEvent.Error(error))
            null
        } ?: return null
        renderer = created
        created.setAppearance(_appearance.value)
        scope.launch {
            created.state.collect { s ->
                val previous = _rendererState.value
                _rendererState.value = s
                when {
                    s is RendererState.Ready && previous !is RendererState.Ready -> emit(AvatarEvent.Initialized)
                    s is RendererState.Failed && previous !is RendererState.Failed -> {
                        log.log(AvatarLogger.Level.Error, "Renderer failed: ${s.error.message}", s.error.cause)
                        emit(AvatarEvent.Error(s.error))
                    }
                }
            }
        }
        created.load()
        return created
    }

    override fun obtainStreamSession(): AvatarStreamSession? {
        if (isDestroyed) return null
        streamSession?.let { return it }
        val session = try {
            streamSessionFactory()
        } catch (e: Exception) {
            emit(AvatarEvent.Error(AvatarError.NetworkError("Stream session creation failed: ${e.message}", e)))
            null
        } ?: return null
        streamSession = session
        val controller = HybridStreamController(scope, config.streamPolicy, session) { emit(AvatarEvent.Error(it)) }
        hybrid = controller
        scope.launch { controller.presentation.collect { _presentation.value = it } }
        updateHybrid()
        return session
    }

    private var hybrid: HybridStreamController? = null
    private val visibleViews = mutableSetOf<Any>()
    private val _presentation = MutableStateFlow(AvatarPresentation.OnDevice)
    override val presentation: StateFlow<AvatarPresentation> = _presentation.asStateFlow()

    override fun reportViewVisible(token: Any, visible: Boolean) {
        if (isDestroyed) return
        val changed = if (visible) visibleViews.add(token) else visibleViews.remove(token)
        if (changed) updateHybrid()
    }

    private fun updateHybrid() {
        hybrid?.update(expanded = _layout.value.expanded, visible = visibleViews.isNotEmpty())
    }

    // ------------------------------------------------------------------ events

    override fun addListener(listener: AvatarEventListener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    override fun removeListener(listener: AvatarEventListener) {
        listeners.remove(listener)
    }

    override fun dispatchClick() {
        if (checkDestroyed("dispatchClick")) return
        emit(AvatarEvent.Clicked)
    }

    private fun emit(event: AvatarEvent) {
        _events.tryEmit(event)
        for (l in listeners) {
            try {
                when (event) {
                    AvatarEvent.Initialized -> l.onAvatarInitialized()
                    is AvatarEvent.StateChanged -> l.onStateChanged(event.to)
                    is AvatarEvent.EmotionChanged -> l.onEmotionChanged(event.emotion)
                    is AvatarEvent.SpeakingStarted -> l.onSpeakingStarted(event.speechId)
                    is AvatarEvent.SpeakingCompleted -> l.onSpeakingCompleted(event.speechId, event.interrupted)
                    AvatarEvent.ListeningStarted -> l.onListeningStarted()
                    AvatarEvent.ListeningStopped -> l.onListeningStopped()
                    is AvatarEvent.GestureStarted -> l.onGestureStarted(event.gesture)
                    is AvatarEvent.GestureEnded -> l.onGestureEnded(event.gesture, event.interrupted)
                    AvatarEvent.Clicked -> l.onAvatarClicked()
                    is AvatarEvent.ExpandedChanged -> l.onExpandedChanged(event.expanded)
                    is AvatarEvent.AvatarChanged -> l.onAvatarChanged(event.model)
                    is AvatarEvent.Error -> l.onError(event.error)
                }
            } catch (t: Throwable) {
                log.log(AvatarLogger.Level.Error, "AvatarEventListener threw while handling $event", t)
            }
        }
    }

    // --------------------------------------------------------------- lifecycle

    private fun checkDestroyed(op: String): Boolean {
        if (isDestroyed) log.log(AvatarLogger.Level.Warn, "$op ignored: AvatarManager is destroyed", null)
        return isDestroyed
    }

    override fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        listeners.clear()
        scope.cancel()
        speechJobs.clear()
        engine.value?.release()
        engine.value = null
        streamSession?.disconnect()
        streamSession?.release()
        streamSession = null
        hybrid = null
        visibleViews.clear()
        renderer?.release()
        renderer = null
        onDestroyed(this)
    }
}
