package io.github.elumalaioorsevagan.talkingavatar

import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.StreamPolicy
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioProvider
import io.github.elumalaioorsevagan.talkingavatar.spi.AvatarPlaybackEngine

/** How lip sync is driven. */
public enum class LipSyncMode {
    /** Visemes when the speech has them, otherwise audio amplitude. */
    Auto,

    /** Viseme timestamps only (no mouth movement if none are provided). */
    Viseme,

    /** Audio amplitude only. Approximate: follows loudness, not phonemes. */
    Amplitude,

    /** No lip movement. */
    Off,
}

/** What happens to speech when the host app goes to the background. */
/**
 * Lip sync tuning.
 * @property offsetMs shifts the mouth relative to the audio clock: positive = mouth later. Use it to
 *   compensate a TTS vendor's timestamp bias. Output latency (including Bluetooth) is already
 *   accounted for by the audio clock on most devices.
 * @property silenceThresholdDb amplitude mode: level (dBFS) below which the mouth stays closed.
 * @property sensitivity amplitude mode: gain on mouth opening.
 */
public data class LipSyncTuning(
    val offsetMs: Int = 0,
    val silenceThresholdDb: Float = -45f,
    val sensitivity: Float = 1f,
) {
    init {
        require(offsetMs in -1_000..1_000) { "offsetMs must be in -1000..1000" }
        require(silenceThresholdDb in -90f..-15f) { "silenceThresholdDb must be in -90..-15" }
        require(sensitivity > 0f && sensitivity <= 10f) { "sensitivity must be in (0, 10]" }
    }
}

public enum class BackgroundBehavior { PauseSpeech, ContinueSpeech, StopSpeech }

/**
 * SDK configuration. Immutable; pass it to [TalkingAvatar.initialize].
 *
 * @property enableIdleMotion procedural idle life: breathing, head motion, gaze wander. Blinking and
 *   state expressions stay on when this is false.
 * @property respectReducedMotion when the system "Remove animations" setting is on (animator duration
 *   scale 0), suppress head motion and gaze wander and halve breathing.
 * @property audioProvider host TTS integration used by [AvatarManager.speak] with text
 * @property playbackEngineFactory audio playback implementation. `null` means none is configured,
 *   and audio speech fails with [AvatarError.AudioPlaybackFailed]. The `avatar-audio` module
 *   (Phase 6) provides the default one.
 * @property model avatar model to load
 * @property rendererFactory on-device renderer (`FilamentRenderer.Factory` from `avatar-renderer-filament`).
 *   `null` shows the 2D placeholder.
 * @property streamProvider hybrid mode: cloud-rendered avatar while expanded. `null` = on-device only.
 */
public data class AvatarConfig(
    val defaultSize: AvatarSize = AvatarSize.Medium,
    val expandedSize: AvatarSize = AvatarSize.Expanded,
    val defaultPosition: AvatarPosition = AvatarPosition.BottomEnd,
    val margins: AvatarMargins = AvatarMargins(),
    val draggable: Boolean = true,
    val snapToEdges: Boolean = true,
    val enableLipSync: Boolean = true,
    val lipSyncMode: LipSyncMode = LipSyncMode.Auto,
    val lipSyncTuning: LipSyncTuning = LipSyncTuning(),
    val enableGestures: Boolean = true,
    val enableEmotions: Boolean = true,
    val enableIdleMotion: Boolean = true,
    val respectReducedMotion: Boolean = true,
    val backgroundBehavior: BackgroundBehavior = BackgroundBehavior.PauseSpeech,
    val reactionHoldMs: Long = 2_000,
    val errorHoldMs: Long = 1_500,
    val maxFrameRate: Int = 60,
    val renderScale: Float = 1f,
    val audioProvider: AvatarAudioProvider? = null,
    val playbackEngineFactory: AvatarPlaybackEngine.Factory? = null,
    val model: AvatarModelSource = AvatarModelSource.Default,
    val appearance: AvatarAppearance = AvatarAppearance.Default,
    val rendererFactory: AvatarRenderer.Factory? = null,
    val streamProvider: AvatarStreamSession.Provider? = null,
    val streamPolicy: StreamPolicy = StreamPolicy(),
    val logger: AvatarLogger = AvatarLogger.None,
) {
    init {
        require(reactionHoldMs >= 0) { "reactionHoldMs must be >= 0" }
        require(errorHoldMs >= 0) { "errorHoldMs must be >= 0" }
        require(maxFrameRate in 1..120) { "maxFrameRate must be in 1..120" }
        require(renderScale > 0f && renderScale <= 1f) { "renderScale must be in (0, 1]" }
    }

    /** Lip-sync mode after applying [enableLipSync]. */
    public val effectiveLipSyncMode: LipSyncMode
        get() = if (enableLipSync) lipSyncMode else LipSyncMode.Off
}
