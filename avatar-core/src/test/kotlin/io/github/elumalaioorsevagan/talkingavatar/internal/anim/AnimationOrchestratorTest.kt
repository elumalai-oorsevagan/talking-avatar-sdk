package io.github.elumalaioorsevagan.talkingavatar.internal.anim

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class AnimationOrchestratorTest {

    private fun orchestrator(seed: Int = 7, idleMotion: Boolean = true, reduced: () -> Boolean = { false }) =
        AnimationOrchestrator(Random(seed), idleMotion, reduced)

    private val frame = 1f / 60f

    /** Runs [seconds] at 60 fps and calls [each] with the composed pose of every frame. */
    private fun AnimationOrchestrator.run(seconds: Float, state: AvatarState, dt: Float = frame, each: (AvatarPose) -> Unit = {}) {
        val pose = AvatarPose()
        val frames = (seconds / dt).toInt()
        repeat(frames) {
            step(dt, state)
            update(Long.MIN_VALUE + 1, state, pose) // cached frame: copies the composed pose only
            each(pose)
        }
    }

    private fun AnimationOrchestrator.pose(): AvatarPose = AvatarPose().also { update(Long.MIN_VALUE + 1, AvatarState.Idle, it) }

    @Test fun `blink curve closes fully and opens again`() {
        assertEquals(0f, EyeChannel.blinkCurve(0f), 0f)
        assertEquals(1f, EyeChannel.blinkCurve(0.4f), 0f)
        assertEquals(0f, EyeChannel.blinkCurve(1f), 0f)
        var prev = 0f
        for (i in 1..35) { val v = EyeChannel.blinkCurve(i / 100f); assertTrue(v >= prev); prev = v }
    }

    @Test fun `idle blinks at a natural rate and every blink closes the eyes`() {
        val o = orchestrator()
        var blinks = 0
        var wasOpen = true
        var maxClosure = 0f
        o.run(120f, AvatarState.Idle) { p ->
            val w = p[Blendshape.EyeBlinkLeft]
            assertEquals(w, p[Blendshape.EyeBlinkRight], 0f)
            if (wasOpen && w > 0f) blinks++
            wasOpen = w == 0f
            maxClosure = maxOf(maxClosure, w)
        }
        // 2–6 s interval plus ~15 % double blinks → roughly 20–70 blinks in 2 minutes.
        assertTrue("blinks=$blinks", blinks in 20..70)
        assertTrue("maxClosure=$maxClosure", maxClosure > 0.9f)
    }

    @Test fun `same seed gives the same animation`() {
        val a = orchestrator(seed = 3); val b = orchestrator(seed = 3)
        repeat(600) { a.step(frame, AvatarState.Thinking); b.step(frame, AvatarState.Thinking) }
        val pa = a.pose(); val pb = b.pose()
        assertArrayEquals(pa.weights, pb.weights, 0f)
        assertEquals(pa.headYaw, pb.headYaw, 0f)
        assertEquals(pa.eyeYaw, pb.eyeYaw, 0f)
    }

    @Test fun `expression cross-fade is frame-rate independent`() {
        val slow = orchestrator(); val fast = orchestrator()
        slow.run(0.5f, AvatarState.Happy, dt = 1f / 30f)
        fast.run(0.5f, AvatarState.Happy, dt = 1f / 120f)
        val s = slow.pose()[Blendshape.MouthSmileLeft]
        val f = fast.pose()[Blendshape.MouthSmileLeft]
        assertTrue("smile=$s", s > 0.6f)
        assertEquals(s, f, 0.01f)
    }

    @Test fun `state changes are smooth - no per-frame jumps`() {
        val o = orchestrator()
        o.run(2f, AvatarState.Idle)
        var prev = o.pose()
        val cur = AvatarPose()
        for (state in listOf(AvatarState.Thinking, AvatarState.Confused, AvatarState.Happy, AvatarState.Listening, AvatarState.Idle)) {
            repeat(90) {
                o.step(frame, state)
                o.update(Long.MIN_VALUE + 1, state, cur)
                assertTrue("headYaw jump in $state", abs(cur.headYaw - prev.headYaw) < 1.0f)
                assertTrue("headRoll jump in $state", abs(cur.headRoll - prev.headRoll) < 1.0f)
                assertTrue("smile jump in $state", abs(cur[Blendshape.MouthSmileLeft] - prev[Blendshape.MouthSmileLeft]) < 0.15f)
                prev = AvatarPose().also { it.copyFrom(cur) }
            }
        }
    }

    @Test fun `thinking looks up and aside, listening holds eye contact`() {
        val thinking = orchestrator()
        thinking.run(1.5f, AvatarState.Thinking)
        var eyeYaw = 0f; var eyePitch = 0f; var headYaw = 0f; var n = 0
        thinking.run(5f, AvatarState.Thinking) { eyeYaw += it.eyeYaw; eyePitch += it.eyePitch; headYaw += it.headYaw + it.neckYaw; n++ }
        assertTrue("eyeYaw=${eyeYaw / n}", eyeYaw / n > 8f)
        assertTrue("eyePitch=${eyePitch / n}", eyePitch / n > 5f)
        assertTrue("headYaw=${headYaw / n}", headYaw / n > 4f)

        val listening = orchestrator()
        var maxEye = 0f
        listening.run(1.5f, AvatarState.Listening)
        listening.run(10f, AvatarState.Listening) { maxEye = maxOf(maxEye, abs(it.eyeYaw)) }
        assertTrue("listening eyeYaw=$maxEye", maxEye < 2f)
    }

    @Test fun `reaction faces reach their expressions`() {
        val o = orchestrator()
        o.run(1f, AvatarState.Confused)
        val c = o.pose()
        assertTrue(c[Blendshape.BrowInnerUp] > 0.4f && c[Blendshape.BrowOuterUpRight] > 0.4f)
        o.run(1f, AvatarState.Error)
        val e = o.pose()
        assertTrue(e[Blendshape.MouthFrownLeft] > 0.4f && e[Blendshape.BrowInnerUp] > 0.5f)
        o.run(1.5f, AvatarState.Idle)
        assertTrue(o.pose()[Blendshape.MouthFrownLeft] < 0.02f)
    }

    @Test fun `speaking caps expression on the mouth only`() {
        val pose = AvatarPose()
        pose[Blendshape.JawOpen] = 0.9f; pose[Blendshape.MouthSmileLeft] = 0.8f; pose[Blendshape.BrowInnerUp] = 0.9f
        AnimationOrchestrator.finish(pose, speaking = true)
        assertEquals(AnimationOrchestrator.SPEAKING_MOUTH_CAP, pose[Blendshape.JawOpen], 0f)
        assertEquals(AnimationOrchestrator.SPEAKING_MOUTH_CAP, pose[Blendshape.MouthSmileLeft], 0f)
        assertEquals(0.9f, pose[Blendshape.BrowInnerUp], 0f)
        pose[Blendshape.JawOpen] = 0.9f
        AnimationOrchestrator.finish(pose, speaking = false)
        assertEquals(0.9f, pose[Blendshape.JawOpen], 0f)
    }

    @Test fun `disabling idle motion stops wander and breathing but keeps blinks`() {
        val o = orchestrator(idleMotion = false)
        var blinks = 0; var wasOpen = true
        o.run(30f, AvatarState.Idle) { p ->
            assertEquals(0f, p.headYaw, 1e-4f)
            assertEquals(0f, p.headRoll, 1e-4f)
            assertEquals(0f, p.eyeYaw, 1e-4f)
            assertEquals(0f, p.chestPitch, 1e-4f)
            val w = p[Blendshape.EyeBlinkLeft]
            if (wasOpen && w > 0f) blinks++
            wasOpen = w == 0f
        }
        assertTrue(blinks >= 5)
    }

    @Test fun `reduced motion is polled and halves breathing`() {
        var reduced = false
        var polls = 0
        val o = orchestrator { polls++; reduced }
        var maxChest = 0f
        o.run(10f, AvatarState.Idle) { maxChest = maxOf(maxChest, abs(it.chestPitch)) }
        assertTrue("polls=$polls", polls in 4..7) // every 2 s of animation time
        reduced = true
        o.run(6f, AvatarState.Idle)
        var maxChestReduced = 0f; var maxYaw = 0f
        o.run(10f, AvatarState.Idle) { maxChestReduced = maxOf(maxChestReduced, abs(it.chestPitch)); maxYaw = maxOf(maxYaw, abs(it.headYaw)) }
        assertTrue("chest $maxChestReduced vs $maxChest", maxChestReduced < maxChest * 0.65f)
        assertTrue("headYaw=$maxYaw", maxYaw < 0.1f)
    }

    @Test fun `breathing moves the chest continuously`() {
        val o = orchestrator()
        var min = 0f; var max = 0f
        o.run(1f, AvatarState.Idle)
        o.run(8f, AvatarState.Idle) { min = minOf(min, it.chestPitch); max = maxOf(max, it.chestPitch) }
        assertTrue("range=${max - min}", max - min > 1.0f && max - min < 2.5f)
    }

    @Test fun `same frame time is computed once and dt is clamped`() {
        val o = orchestrator()
        val p1 = AvatarPose(); val p2 = AvatarPose()
        o.update(1_000_000_000L, AvatarState.Idle, p1)
        o.update(1_016_666_667L, AvatarState.Idle, p1)
        val t = o.timeSec
        o.update(1_016_666_667L, AvatarState.Idle, p2) // second surface, same vsync
        assertEquals(t, o.timeSec, 0.0)
        assertArrayEquals(p1.weights, p2.weights, 0f)
        o.update(9_000_000_000L, AvatarState.Idle, p1) // long pause
        assertEquals(t + AnimationOrchestrator.MAX_DT_SEC, o.timeSec, 1e-6)
        o.update(5_000_000_000L, AvatarState.Idle, p1) // time went backwards (new surface clock)
        assertEquals(t + AnimationOrchestrator.MAX_DT_SEC, o.timeSec, 1e-6)
    }

    @Test fun `weights always stay within 0 to 1`() {
        val o = orchestrator()
        for (s in AvatarState.entries) o.run(3f, s) { p -> p.weights.forEach { assertTrue(it in 0f..1f) } }
    }

    @Test fun `noise is smooth and bounded`() {
        val n = SmoothNoise(Random(1))
        var prev = n.sample(0.0)
        var x = 0.0
        repeat(10_000) {
            x += 0.01
            val v = n.sample(x)
            assertTrue(v in -1.01f..1.01f)
            assertTrue(abs(v - prev) < 0.1f)
            prev = v
        }
    }
}
