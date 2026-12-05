package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.LipSyncMode
import io.github.elumalaioorsevagan.talkingavatar.internal.anim.approach
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape

/** What lip sync needs each frame. Filled by a [LipSyncSource]; reused, no allocation. */
internal class LipSyncFrame {
    /** True while audio is actually being heard (started, not paused, clock valid). */
    var playing: Boolean = false
    var mode: LipSyncMode = LipSyncMode.Off
    /** Audio clock position including the configured offset. */
    var positionMs: Long = -1
    /** Audio clock position as reported by the engine (no offset); used to measure sync. */
    var rawPositionMs: Long = -1
    var timeline: VisemeTimeline? = null
    /** Linear RMS 0..1 at [positionMs], or negative when the engine can't measure it. */
    var level: Float = -1f

    fun clear() {
        playing = false; mode = LipSyncMode.Off; positionMs = -1; rawPositionMs = -1; timeline = null; level = -1f
    }
}

internal fun interface LipSyncSource {
    fun read(frame: LipSyncFrame)
}

/**
 * Final animation stage: drives the mouth from the audio clock (Mode A visemes or Mode B
 * amplitude) and merges it over the expression mouth.
 *
 * - Targets are smoothed per shape: fast attack ([ATTACK_SEC]), slower release ([RELEASE_SEC]),
 *   except into lip closures, which release in [CLOSURE_RELEASE_SEC] so the lips meet on time.
 * - An activity envelope cross-fades ownership of mouth/jaw shapes from the expression to lip sync
 *   when audio starts, and back when it stops or pauses, so there is no pop at either end.
 */
internal class LipSyncStage(
    private val source: LipSyncSource?,
    silenceThresholdDb: Float,
    sensitivity: Float,
) {
    private val frame = LipSyncFrame()
    private val target = FloatArray(Blendshape.entries.size)
    private val mouth = FloatArray(Blendshape.entries.size)
    private val amplitude = AmplitudeFollower(silenceThresholdDb, sensitivity)
    private var activity = 0f

    /** Current lip sync ownership 0..1; exposed for tests. */
    val activityLevel: Float get() = activity

    /** Dominant viseme this frame (Mode A while playing), else null. */
    var currentViseme: io.github.elumalaioorsevagan.talkingavatar.speech.Viseme? = null
        private set

    /** Measures when the rendered lips actually close for each P/B/M (debug panel, sync check). */
    val closures = ClosureMonitor()

    fun apply(dtSec: Float, pose: AvatarPose) {
        frame.clear()
        source?.read(frame)
        val active = frame.playing && frame.mode != LipSyncMode.Off
        var closing = false
        currentViseme = null
        if (active) {
            when (frame.mode) {
                LipSyncMode.Viseme -> closing = frame.timeline?.sample(frame.positionMs, target) ?: run { target.fill(0f); false }
                LipSyncMode.Amplitude, LipSyncMode.Auto -> amplitude.pose(amplitude.openness(frame.level), target)
                LipSyncMode.Off -> target.fill(0f)
            }
        } else {
            target.fill(0f)
            amplitude.openness(-1f) // reset the gate
        }
        activity = approach(activity, if (active) 1f else 0f, dtSec, if (active) ACTIVITY_IN_SEC else ACTIVITY_OUT_SEC)
        if (activity < 1e-3f && !active) {
            mouth.fill(0f)
            return
        }
        val w = pose.weights
        for (i in VisemeShapes.OWNED) {
            val tau = when {
                // Into P/B/M/F/V the lips must *meet* on time: measured on device, the normal attack left
                // rendered closures ~40 ms late against the audio clock.
                closing && target[i] > mouth[i] -> CLOSURE_ATTACK_SEC
                target[i] > mouth[i] -> ATTACK_SEC
                closing -> CLOSURE_RELEASE_SEC // lips must meet on time for P/B/M/F/V to read
                else -> RELEASE_SEC
            }
            mouth[i] = approach(mouth[i], target[i], dtSec, tau)
            // Emotional mouth shapes (smile, frown, dimples) partly survive so a happy avatar still smiles while talking.
            val keep = if (EXPRESSIVE[i]) EXPRESSION_KEEP else 0f
            w[i] = (w[i] * (1f - activity * (1f - keep)) + mouth[i] * activity).coerceIn(0f, 1f)
        }
        val timeline = frame.timeline
        if (active && frame.mode == LipSyncMode.Viseme && timeline != null) {
            currentViseme = timeline.lastDominant
            closures.onFrame(timeline, frame.rawPositionMs, pose)
        }
    }

    internal companion object {
        const val ATTACK_SEC = 0.04f
        const val RELEASE_SEC = 0.08f
        const val CLOSURE_RELEASE_SEC = 0.025f
        const val CLOSURE_ATTACK_SEC = 0.015f
        const val EXPRESSION_KEEP = 0.8f

        /** Indexed by blendshape ordinal: shapes an expression may keep while lip sync owns the mouth. */
        private val EXPRESSIVE = BooleanArray(Blendshape.entries.size).also { a ->
            listOf(
                Blendshape.MouthSmileLeft, Blendshape.MouthSmileRight, Blendshape.MouthFrownLeft,
                Blendshape.MouthFrownRight, Blendshape.MouthDimpleLeft, Blendshape.MouthDimpleRight,
            ).forEach { a[it.ordinal] = true }
        }
        const val ACTIVITY_IN_SEC = 0.06f
        const val ACTIVITY_OUT_SEC = 0.12f
    }
}
