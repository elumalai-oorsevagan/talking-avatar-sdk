package io.github.elumalaioorsevagan.talkingavatar

import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme

/**
 * What the avatar is doing right now, for debug panels and diagnostics ([AvatarManager.debugSnapshot]).
 *
 * @property playbackPositionMs audio clock of the current utterance, or -1
 * @property currentViseme dominant viseme this frame in Mode A while audio plays, else null
 * @property mouthActivity how much lip sync currently owns the mouth (0..1)
 * @property clipGesture gesture whose glTF clip the last composed pose requested
 * @property lipClosures timing of rendered P/B/M closures for the latest utterance with visemes
 */
@AvatarDebugApi
public data class AvatarDebugSnapshot(
    val state: AvatarState,
    val emotion: EmotionState,
    val gesture: AvatarGesture?,
    val clipGesture: AvatarGesture?,
    val speechId: String?,
    val lipSyncMode: LipSyncMode?,
    val playbackPositionMs: Long,
    val currentViseme: Viseme?,
    val mouthActivity: Float,
    val jawOpen: Float,
    val lipClosures: LipClosureStats,
)

/**
 * Lip-closure timing measured on the rendered pose against the playback clock: for each P/B/M
 * viseme at time T, Δ = clock time when the lips were first drawn closed − T (positive = late).
 * Frame-resolution (≈ 11–17 ms) and relative to the platform's audio timestamp, not acoustic.
 */
@AvatarDebugApi
public data class LipClosureStats(
    val measured: Int,
    val missed: Int,
    val meanDeltaMs: Float,
    val maxAbsDeltaMs: Long,
    val lastDeltaMs: Long?,
)
