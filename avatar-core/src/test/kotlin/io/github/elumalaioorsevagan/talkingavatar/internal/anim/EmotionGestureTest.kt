package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.ActiveGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class EmotionGestureTest {

    private val frame = 1f / 60f

    /** Gesture source the tests drive directly. */
    private class FakeGestures : GestureSource {
        var active: ActiveGesture? = null
        var durationSec = 1f
        var hasClip = false
        override fun read(frame: GestureFrame) {
            frame.active = active; frame.durationSec = durationSec; frame.hasClip = hasClip
        }
    }

    // idleMotion=false removes breathing/head noise/gaze wander so emotion and gesture offsets are measured cleanly.
    private fun orchestrator(gestures: GestureSource? = null, idleMotion: Boolean = false) =
        AnimationOrchestrator(Random(5), idleMotion, { false }, gestureSource = gestures)

    private fun AnimationOrchestrator.run(seconds: Float, state: AvatarState = AvatarState.Idle, each: (AvatarPose) -> Unit = {}): AvatarPose {
        val pose = AvatarPose()
        repeat((seconds / frame).toInt()) {
            step(frame, state)
            update(Long.MIN_VALUE + 1, state, pose)
            each(pose)
        }
        return pose
    }

    private fun gesture(g: AvatarGesture) = ActiveGesture(g, priority = 1, startedAtMs = 0)

    // ---- Emotion ----

    @Test fun `emotion face is reached and scales with intensity`() {
        val full = orchestrator().apply { setEmotion(AvatarEmotion.Happy, 1f) }.run(2f)
        val half = orchestrator().apply { setEmotion(AvatarEmotion.Happy, 0.5f) }.run(2f)
        val neutral = orchestrator().run(2f)
        val gainFull = full[Blendshape.CheekSquintLeft] - neutral[Blendshape.CheekSquintLeft]
        val gainHalf = half[Blendshape.CheekSquintLeft] - neutral[Blendshape.CheekSquintLeft]
        assertEquals(0.4f, gainFull, 0.02f)
        assertEquals(0.2f, gainHalf, 0.02f)
    }

    @Test fun `neutral returns to the state baseline smoothly`() {
        val baseline = orchestrator().run(2f)
        val o = orchestrator().apply { setEmotion(AvatarEmotion.Sad, 1f) }
        o.run(2f)
        o.setEmotion(AvatarEmotion.Neutral, 1f)
        var prev: AvatarPose? = null
        val back = o.run(3f) { p ->
            prev?.let { q ->
                assertTrue("head pitch jump", abs(p.headPitch - q.headPitch) < 0.5f)
                assertTrue("gaze jump", abs(p.eyePitch - q.eyePitch) < 0.5f)
                assertTrue("frown jump", abs(p[Blendshape.MouthFrownLeft] - q[Blendshape.MouthFrownLeft]) < 0.05f)
            }
            prev = AvatarPose().also { it.copyFrom(p) }
        }
        for (s in Blendshape.entries) assertEquals(s.name, baseline[s], back[s], 0.01f)
        assertEquals(baseline.headPitch, back.headPitch, 0.05f)
    }

    @Test fun `sad lowers the head and gaze, surprised raises the brows`() {
        val sad = orchestrator().apply { setEmotion(AvatarEmotion.Sad, 1f) }.run(2f)
        assertTrue("pitch=${sad.headPitch}", sad.headPitch < -5f)
        assertTrue("gaze=${sad.eyePitch}", sad.eyePitch < -5f)
        val surprised = orchestrator().apply { setEmotion(AvatarEmotion.Surprised, 1f) }.run(2f)
        assertTrue(surprised[Blendshape.BrowOuterUpLeft] > 0.6f)
        assertTrue(surprised[Blendshape.EyeWideLeft] > 0.55f)
    }

    @Test fun `emotion partly replaces the state expression`() {
        // Idle has a slight resting smile; Sad at full intensity halves the state face.
        val idle = orchestrator().run(2f)
        val sad = orchestrator().apply { setEmotion(AvatarEmotion.Sad, 1f) }.run(2f)
        val stateSmile = idle[Blendshape.MouthSmileLeft]
        assertTrue("idle smile=$stateSmile", stateSmile > 0.05f)
        assertEquals(stateSmile * 0.5f, sad[Blendshape.MouthSmileLeft], 0.01f)
    }

    @Test fun `excited makes idle head motion livelier than sad`() {
        fun range(e: AvatarEmotion): Float {
            val o = orchestrator(idleMotion = true).apply { setEmotion(e, 1f) }
            o.run(2f)
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            o.run(20f) { lo = minOf(lo, it.headYaw); hi = maxOf(hi, it.headYaw) }
            return hi - lo
        }
        val excited = range(AvatarEmotion.Excited)
        val sad = range(AvatarEmotion.Sad)
        assertTrue("excited=$excited sad=$sad", excited > sad * 1.8f)
    }

    // ---- Gestures ----

    @Test fun `envelope starts and ends at zero and is full in the middle`() {
        assertEquals(0f, GestureChannel.envelope(0f, 1f), 0f)
        assertEquals(1f, GestureChannel.envelope(0.5f, 1f), 0f)
        assertEquals(0f, GestureChannel.envelope(1f, 1f), 1e-6f)
        assertEquals(0f, GestureChannel.envelope(1.1f, 1f), 0f)
        // Very short gestures still rise and fall.
        assertTrue(GestureChannel.envelope(0.1f, 0.2f) > 0f)
    }

    @Test fun `nod pitches the head down and returns level`() {
        val src = FakeGestures().apply { active = gesture(AvatarGesture.Nod); durationSec = 1.2f }
        val o = orchestrator(src)
        var minPitch = 0f
        val end = o.run(1.2f) { minPitch = minOf(minPitch, it.headPitch) }
        assertTrue("minPitch=$minPitch", minPitch < -6f)
        assertEquals(0f, end.headPitch, 0.3f)
        assertEquals(0f, end.headYaw, 0.01f)
    }

    @Test fun `head shake swings yaw both ways`() {
        val src = FakeGestures().apply { active = gesture(AvatarGesture.HeadShake); durationSec = 1.4f }
        val o = orchestrator(src)
        var lo = 0f; var hi = 0f
        o.run(1.4f) { lo = minOf(lo, it.headYaw); hi = maxOf(hi, it.headYaw) }
        assertTrue("lo=$lo hi=$hi", lo < -5f && hi > 5f)
    }

    @Test fun `nod suppresses idle head noise while it runs`() {
        val src = FakeGestures()
        val o = orchestrator(src, idleMotion = true)
        o.run(1f)
        src.active = gesture(AvatarGesture.Nod); src.durationSec = 5f
        o.run(0.5f)
        // Head noise amplitude fades towards 15 %; yaw (not driven by Nod) shrinks accordingly.
        var hi = 0f
        o.run(3f) { hi = maxOf(hi, abs(it.headYaw)) }
        assertTrue("yaw=$hi", hi < 1.2f)
    }

    @Test fun `interrupting a gesture cross-fades without a jump`() {
        // The shake's own fastest per-frame motion is the reference: a cross-fade may add to it, a snap would not fit.
        var shakeStep = 0f
        run {
            var last = 0f
            orchestrator(FakeGestures().apply { active = gesture(AvatarGesture.HeadShake); durationSec = 1.4f })
                .run(1.4f) { shakeStep = maxOf(shakeStep, abs(it.headYaw - last)); last = it.headYaw }
        }
        val src = FakeGestures().apply { active = gesture(AvatarGesture.HeadShake); durationSec = 1.4f }
        val o = orchestrator(src)
        o.run(0.35f)
        src.active = gesture(AvatarGesture.Point); src.durationSec = 1.5f
        var prev: AvatarPose? = null
        o.run(1f) { p ->
            prev?.let { q ->
                assertTrue("yaw jump ${q.headYaw}->${p.headYaw} (shake step $shakeStep)", abs(p.headYaw - q.headYaw) < 2f * shakeStep)
                assertTrue("pitch jump", abs(p.headPitch - q.headPitch) < 1.5f)
            }
            prev = AvatarPose().also { it.copyFrom(p) }
        }
        assertTrue("point turns the head", prev!!.headYaw < -10f)
    }

    @Test fun `stopping a gesture fades it out`() {
        val src = FakeGestures().apply { active = gesture(AvatarGesture.Point); durationSec = 3f }
        val o = orchestrator(src)
        val held = o.run(1f)
        assertTrue(held.headYaw < -10f)
        src.active = null
        var prev = held.headYaw
        val after = o.run(0.5f) { assertTrue(abs(it.headYaw - prev) < 1.5f); prev = it.headYaw }
        assertEquals(0f, after.headYaw, 0.01f)
    }

    @Test fun `clip gesture is requested only when the model has a clip`() {
        val src = FakeGestures().apply { active = gesture(AvatarGesture.Wave); durationSec = 2f }
        val noClip = orchestrator(src).run(0.5f)
        assertNull(noClip.clipGesture)

        src.hasClip = true
        val o = orchestrator(src)
        val withClip = o.run(0.5f)
        assertEquals(AvatarGesture.Wave, withClip.clipGesture)
        assertEquals(o.timeSec.toFloat() - frame, withClip.clipTimeSec, 1e-4f) // gesture time starts at its first frame

        src.active = null
        assertNull(o.run(frame).clipGesture)
    }

    @Test fun `every gesture keeps weights in range and ends neutral`() {
        val neutral = orchestrator().run(2f)
        for (g in AvatarGesture.entries) {
            val src = FakeGestures().apply { active = gesture(g); durationSec = 1.5f }
            val o = orchestrator(src)
            o.run(1.5f) { p -> for (s in Blendshape.entries) assertTrue("$g $s", p[s] in 0f..1f) }
            src.active = null
            val end = o.run(1f)
            assertEquals("$g yaw", neutral.headYaw, end.headYaw, 0.05f)
            assertEquals("$g pitch", neutral.headPitch, end.headPitch, 0.05f)
            assertEquals("$g chest", neutral.chestPitch, end.chestPitch, 0.05f)
        }
    }
}
