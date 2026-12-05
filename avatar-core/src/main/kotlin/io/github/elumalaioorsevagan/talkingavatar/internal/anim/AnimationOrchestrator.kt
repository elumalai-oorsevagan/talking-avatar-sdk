package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.internal.lipsync.LipSyncSource
import io.github.elumalaioorsevagan.talkingavatar.internal.lipsync.LipSyncStage
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import kotlin.random.Random

/**
 * Builds the avatar pose each frame from procedural channels, in a fixed order:
 * Breathing → Emotion → Head → Expression → Eyes → Gesture, then lip sync ([LipSyncStage]) after
 * [finish]. The emotion channel runs early because it scales the state expression and head energy.
 *
 * Channels add onto a pose that starts neutral; weights are clamped to `0..1` at the end. While
 * speaking, expression contributions to the mouth are capped at [SPEAKING_MOUTH_CAP] so that lip
 * sync stays readable.
 *
 * The composed pose is cached per frame time, so several surfaces rendering the same vsync get an
 * identical pose and time advances once. Main thread only; no per-frame allocation.
 *
 * @param reducedMotion polled at most every [REDUCED_MOTION_POLL_SEC] seconds of animation time.
 */
internal class AnimationOrchestrator(
    random: Random,
    private val idleMotionEnabled: Boolean,
    private val reducedMotion: () -> Boolean,
    lipSyncSource: LipSyncSource? = null,
    silenceThresholdDb: Float = -45f,
    amplitudeSensitivity: Float = 1f,
    gestureSource: GestureSource? = null,
) {
    private val ctx = AnimationContext()
    private val breathing = BreathingChannel()
    private val head = HeadMotionChannel(random)
    private val expression = ExpressionChannel()
    private val emotion = EmotionChannel()
    internal val eyes = EyeChannel(random)
    private val gestures = GestureChannel(gestureSource)
    private val channels = arrayOf(breathing, emotion, head, expression, eyes)
    internal val lipSync = LipSyncStage(lipSyncSource, silenceThresholdDb, amplitudeSensitivity)

    private val composed = AvatarPose()

    /** The last composed pose (read-only use: debug snapshot). */
    internal val lastPose: AvatarPose get() = composed
    private var lastFrameNanos = Long.MIN_VALUE
    private var reducedMotionCheckedAt = Double.NEGATIVE_INFINITY
    private var reduced = false

    /** Emotion layer input; set by the manager whenever the emotion changes. */
    fun setEmotion(emotion: AvatarEmotion, intensity: Float) {
        ctx.emotion = emotion
        ctx.emotionIntensity = intensity
    }

    /** Writes the pose for [frameTimeNanos] and [state] into [out]. */
    fun update(frameTimeNanos: Long, state: AvatarState, out: AvatarPose) {
        if (frameTimeNanos != lastFrameNanos) {
            val dt = if (lastFrameNanos == Long.MIN_VALUE || frameTimeNanos < lastFrameNanos) {
                0f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1e9).toFloat().coerceAtMost(MAX_DT_SEC)
            }
            lastFrameNanos = frameTimeNanos
            step(dt, state)
        }
        out.copyFrom(composed)
    }

    /** Advances by [dtSec] seconds; visible for tests. */
    internal fun step(dtSec: Float, state: AvatarState) {
        ctx.dtSec = dtSec
        ctx.timeSec += dtSec
        ctx.state = state
        if (ctx.timeSec - reducedMotionCheckedAt >= REDUCED_MOTION_POLL_SEC) {
            reducedMotionCheckedAt = ctx.timeSec
            reduced = runCatching(reducedMotion).getOrDefault(false)
        }
        ctx.motionScale = if (!idleMotionEnabled || reduced) 0f else 1f
        ctx.breathingScale = if (!idleMotionEnabled) 0f else if (reduced) 0.5f else 1f

        composed.reset()
        gestures.update(ctx)
        for (c in channels) c.apply(ctx, composed)
        gestures.write(ctx, composed)
        finish(composed, ctx.speaking)
        lipSync.apply(dtSec, composed) // last: owns the mouth while audio plays
    }

    internal val timeSec: Double get() = ctx.timeSec

    internal companion object {
        const val MAX_DT_SEC = 0.1f
        const val SPEAKING_MOUTH_CAP = 0.35f
        const val REDUCED_MOTION_POLL_SEC = 2.0

        private val MOUTH_REGION: IntArray = Blendshape.entries
            .filter { it.name.startsWith("Mouth") || it.name.startsWith("Jaw") }
            .map { it.ordinal }
            .toIntArray()

        fun finish(pose: AvatarPose, speaking: Boolean) {
            val w = pose.weights
            for (i in w.indices) w[i] = w[i].coerceIn(0f, 1f)
            if (speaking) for (i in MOUTH_REGION) if (w[i] > SPEAKING_MOUTH_CAP) w[i] = SPEAKING_MOUTH_CAP
        }
    }
}
