package io.github.elumalaioorsevagan.talkingavatar

import androidx.annotation.MainThread
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPoseSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeakOptions
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechHandle
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** The utterance currently being prepared or played. Used by lip sync and debug tooling. */
public data class ActiveSpeech(
    val id: String,
    val visemes: List<VisemeEvent>?,
    val emotions: List<EmotionCue>?,
    val lipSyncMode: LipSyncMode,
    val durationMs: Long?,
    val started: Boolean,
)

/**
 * Main SDK entry point, obtained from [TalkingAvatar.initialize]. Process-scoped: it outlives
 * Activities and holds no Activity reference.
 *
 * Threading: call control methods on the main thread. Flows and listeners deliver on the main thread.
 *
 * The floating view is created by the `avatar-ui` module (`AvatarManager.createAvatarView`).
 */
public interface AvatarManager {
    public val config: AvatarConfig

    /** Visible behaviour state. */
    public val state: StateFlow<AvatarState>
    public val emotion: StateFlow<EmotionState>
    public val activeGesture: StateFlow<ActiveGesture?>
    public val layout: StateFlow<AvatarLayoutState>
    public val playback: StateFlow<PlaybackStatus>
    public val currentSpeech: StateFlow<ActiveSpeech?>
    public val events: SharedFlow<AvatarEvent>
    public val isDestroyed: Boolean

    /** Audio-clock position of the current speech in ms, or -1. Cheap; safe to call every frame. */
    public fun playbackPositionMs(): Long

    // ---- Layout ----
    @MainThread public fun setAvatarSize(widthDp: Int, heightDp: Int, animate: Boolean = true)
    @MainThread public fun setAvatarSize(size: AvatarSize, animate: Boolean = true)
    @MainThread public fun setPosition(position: AvatarPosition, margins: AvatarMargins? = null, animate: Boolean = true)
    @MainThread public fun setDraggable(draggable: Boolean)
    @MainThread public fun expand()
    @MainThread public fun collapse()
    @MainThread public fun toggleExpanded()

    // ---- Behaviour ----
    /**
     * Requests a state change.
     * - [AvatarState.Speaking] can't be set directly; it follows audio playback. Requests are ignored.
     * - [AvatarState.Idle], [AvatarState.Listening], [AvatarState.Thinking] while speaking stop the speech.
     * - [AvatarState.Happy]/[AvatarState.Confused] while speaking change the emotion instead, so
     *   speech isn't interrupted.
     * - [AvatarState.Stopped] is the same as [stopSpeaking].
     */
    @MainThread public fun setState(state: AvatarState)
    @MainThread public fun setEmotion(emotion: AvatarEmotion, intensity: Float = 1f)

    // ---- Avatar and appearance ----

    /** The model currently shown (or being loaded first). */
    public val avatarModel: StateFlow<io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource>

    /** The current appearance parameters. */
    public val appearance: StateFlow<AvatarAppearance>

    /**
     * Switches to another avatar at runtime, with [appearance] applied. The current avatar keeps
     * showing until the new one is loaded; then [AvatarEvent.AvatarChanged] is emitted. On failure the
     * current avatar stays and [AvatarEvent.Error] (ModelNotFound / ModelInvalid) is emitted.
     * Speech, state, emotion and gestures carry on across the switch.
     */
    @MainThread public fun setAvatar(
        model: io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource,
        appearance: AvatarAppearance = AvatarAppearance.Default,
    )

    /** Switches to [preset]'s model and appearance. */
    @MainThread public fun setAvatar(preset: AvatarPreset)

    /** Changes colours, shape sliders and variant options of the current avatar immediately. */
    @MainThread public fun setAppearance(appearance: AvatarAppearance)

    /** @return `true` if the gesture started, `false` if rejected (disabled or lower priority). */
    @MainThread public fun playGesture(gesture: AvatarGesture, priority: Int = gesture.defaultPriority): Boolean
    @MainThread public fun stopGesture()

    // ---- Speech ----
    /** Generates speech with the configured [AvatarConfig.audioProvider] and speaks it. */
    @MainThread public fun speak(text: String, options: SpeakOptions = SpeakOptions()): SpeechHandle

    /** Speaks host-supplied audio, with optional viseme timestamps relative to the audio start. */
    @MainThread public fun speak(
        audio: AvatarAudioSource,
        visemes: List<VisemeEvent>? = null,
        options: SpeakOptions = SpeakOptions(),
    ): SpeechHandle

    /** Speaks a complete result (audio + visemes + emotion cues). */
    @MainThread public fun speak(result: AvatarSpeechResult, options: SpeakOptions = SpeakOptions()): SpeechHandle

    @MainThread public fun pauseSpeaking()
    @MainThread public fun resumeSpeaking()

    /** Stops current and queued speech. State goes through [AvatarState.Stopped] to [AvatarState.Idle]. */
    @MainThread public fun stopSpeaking()

    // ---- Rendering (used by the UI module) ----
    /** On-device renderer state; [RendererState.Idle] when no renderer is configured. */
    public val rendererState: StateFlow<RendererState>

    /**
     * The shared on-device renderer, created and loading on first call. `null` if
     * [AvatarConfig.rendererFactory] isn't set or the manager is destroyed.
     */
    @MainThread public fun obtainRenderer(): AvatarRenderer?

    /** The shared hybrid stream session (created on first call), or `null` if no provider is configured. */
    @MainThread public fun obtainStreamSession(): AvatarStreamSession?

    /** Which avatar should be visible (hybrid mode). Always [AvatarPresentation.OnDevice] without a stream provider. */
    public val presentation: StateFlow<AvatarPresentation>

    /**
     * Called by the UI module: whether the view identified by [token] is on screen (attached,
     * visible, host started). Drives hybrid stream connect/disconnect.
     */
    @MainThread public fun reportViewVisible(token: Any, visible: Boolean)

    /** Pose source the renderer pulls every frame. */
    public val poseSource: AvatarPoseSource

    /**
     * Replaces the computed pose with [pose] (copied each frame) for debugging blendshape and joint
     * mapping. `null` restores normal animation.
     */
    @AvatarDebugApi
    @MainThread public fun setDebugPoseOverride(pose: AvatarPose?)

    /** Current animation, speech and lip-sync timing state for debug panels. Cheap; call at most a few times a second. */
    @AvatarDebugApi
    @MainThread public fun debugSnapshot(): AvatarDebugSnapshot

    // ---- Events ----
    public fun addListener(listener: AvatarEventListener)
    public fun removeListener(listener: AvatarEventListener)

    /** Called by the UI module when the user taps the avatar. */
    @MainThread public fun dispatchClick()

    /** Releases everything. The manager is unusable afterwards; [TalkingAvatar.initialize] creates a new one. */
    @MainThread public fun destroy()
}
