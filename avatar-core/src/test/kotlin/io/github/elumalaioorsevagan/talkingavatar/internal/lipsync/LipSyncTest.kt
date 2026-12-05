package io.github.elumalaioorsevagan.talkingavatar.internal.lipsync

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.LipSyncMode
import io.github.elumalaioorsevagan.talkingavatar.internal.anim.AnimationOrchestrator
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LipSyncTest {
    private val n = Blendshape.entries.size
    private fun jaw(a: FloatArray) = a[Blendshape.JawOpen.ordinal]

    @Test fun `timeline holds visemes and is silent before the first event`() {
        val t = VisemeTimeline(listOf(VisemeEvent(100, Viseme.AA), VisemeEvent(300, Viseme.OU)))
        val out = FloatArray(n)
        t.sample(50, out); assertEquals(0f, out.sum(), 0f)
        t.sample(150, out); assertEquals(0.65f, jaw(out), 1e-4f)
        t.sample(400, out); assertEquals(0.8f, out[Blendshape.MouthPucker.ordinal], 1e-4f) // last holds
    }

    @Test fun `coarticulation blends into the next viseme before its onset`() {
        val t = VisemeTimeline(listOf(VisemeEvent(0, Viseme.AA), VisemeEvent(300, Viseme.OU)))
        val out = FloatArray(n)
        t.sample(300 - VisemeTimeline.COARTICULATION_MS - 1, out)
        assertEquals(0.65f, jaw(out), 1e-4f) // before the window: pure AA
        t.sample(300 - VisemeTimeline.COARTICULATION_MS / 2, out)
        assertEquals((0.65f + 0.2f) / 2, jaw(out), 1e-3f) // halfway: even mix
        assertEquals(0.4f, out[Blendshape.MouthPucker.ordinal], 1e-3f)
        t.sample(300, out); assertEquals(0.2f, jaw(out), 1e-4f)
    }

    @Test fun `closures use a shorter window and short segments blend at most half`() {
        val t = VisemeTimeline(listOf(VisemeEvent(0, Viseme.AA), VisemeEvent(300, Viseme.PP), VisemeEvent(340, Viseme.E)))
        val out = FloatArray(n)
        t.sample(300 - VisemeTimeline.CLOSURE_COARTICULATION_MS - 1, out)
        assertEquals(0.65f, jaw(out), 1e-4f)
        t.sample(315, out) // PP→E segment is 40 ms: window is 20 ms, so 315 is still pure PP
        assertEquals(0.6f, out[Blendshape.MouthPressLeft.ordinal], 1e-4f)
    }

    @Test fun `weights scale the pose and appends keep time order`() {
        val t = VisemeTimeline()
        t.append(VisemeEvent(200, Viseme.AA, 0.5f))
        t.append(VisemeEvent(0, Viseme.SIL))
        t.append(VisemeEvent(-5, Viseme.AA)) // dropped
        assertEquals(2, t.size)
        val out = FloatArray(n)
        t.sample(210, out); assertEquals(0.325f, jaw(out), 1e-4f)
        t.sample(100, out); assertEquals(0f, jaw(out), 1e-4f) // seeking backwards works
    }

    @Test fun `long timelines sample correctly with the cursor and after seeking`() {
        val events = (0 until 2000).map { VisemeEvent(it * 50L, if (it % 2 == 0) Viseme.AA else Viseme.SIL) }
        val t = VisemeTimeline(events)
        for (ms in 0L until 100_000L step 7) assertEquals((ms / 50).toInt(), t.indexAt(ms))
        assertEquals(10, t.indexAt(525))
        assertEquals(1999, t.indexAt(1_000_000))
    }

    @Test fun `closures are flagged so the mouth shuts on time`() {
        val t = VisemeTimeline(listOf(VisemeEvent(0, Viseme.AA), VisemeEvent(300, Viseme.PP), VisemeEvent(500, Viseme.AA)))
        val out = FloatArray(n)
        assertEquals(false, t.sample(100, out))
        assertEquals(true, t.sample(300 - VisemeTimeline.CLOSURE_COARTICULATION_MS / 4, out)) // blend > 50 % into PP
        assertEquals(true, t.sample(400, out))
        val src = FakeSource().apply { timeline = t; playing = true; position = 200 }
        val o = AnimationOrchestrator(Random(1), true, { false }, src)
        o.frames(0.3f, AvatarState.Speaking)
        src.position = 300
        val p = o.frames(0.1f, AvatarState.Speaking) // 100 ms into PP: 0.03 + 0.62·e^(-100/25) ≈ 0.04 (normal release would leave ≈ 0.2)
        assertTrue("jaw=${p[Blendshape.JawOpen]}", p[Blendshape.JawOpen] < 0.08f)
    }

    @Test fun `amplitude follower gate has hysteresis`() {
        val f = AmplitudeFollower(silenceThresholdDb = -45f, sensitivity = 1f)
        val minus44 = 0.0063f // ≈ -44 dBFS: above threshold but below threshold + 3 dB
        assertEquals(0f, f.openness(minus44), 0f) // closed gate needs -42 dB to open
        val minus30 = 0.0316f
        assertTrue(f.openness(minus30) > 0.3f)
        assertTrue(f.openness(minus44) > 0f) // open gate stays open above -45 dB
        assertEquals(0f, f.openness(0.004f), 0f) // ≈ -48 dB closes it
        assertEquals(1f, f.openness(0.5f), 0f) // loud clamps to fully open
        assertEquals(0f, f.openness(-1f), 0f) // unknown
    }

    @Test fun `amplitude sensitivity scales openness`() {
        val a = AmplitudeFollower(-45f, 1f).openness(0.0316f)
        val b = AmplitudeFollower(-45f, 2f).openness(0.0316f)
        assertEquals(minOf(1f, a * 2), b, 1e-4f)
    }

    private class FakeSource : LipSyncSource {
        var playing = false
        var mode = LipSyncMode.Viseme
        var position = 0L
        var timeline: VisemeTimeline? = null
        var level = -1f
        override fun read(frame: LipSyncFrame) {
            frame.playing = playing; frame.mode = mode; frame.positionMs = position
            frame.timeline = timeline; frame.level = level
        }
    }

    private fun AnimationOrchestrator.frames(seconds: Float, state: AvatarState): AvatarPose {
        repeat((seconds * 60).toInt()) { step(1f / 60f, state) }
        return AvatarPose().also { update(Long.MIN_VALUE + 1, state, it) }
    }

    @Test fun `lip sync takes the mouth over from the expression and hands it back`() {
        val src = FakeSource().apply { timeline = VisemeTimeline(listOf(VisemeEvent(0, Viseme.PP))) }
        val o = AnimationOrchestrator(Random(1), true, { false }, src)
        val happy = o.frames(1f, AvatarState.Happy)
        assertTrue(happy[Blendshape.MouthSmileLeft] > 0.6f)

        src.playing = true
        val speaking = o.frames(0.5f, AvatarState.Speaking)
        assertTrue(o.lipSync.activityLevel > 0.99f)
        assertTrue(speaking[Blendshape.MouthPressLeft] > 0.55f)
        // Emotional mouth shapes partly survive (speaking cap 0.35 x keep 0.8), articulation shapes do not.
        assertTrue("smile kept but bounded", speaking[Blendshape.MouthSmileLeft] in 0.05f..0.35f * LipSyncStage.EXPRESSION_KEEP + 1e-3f)

        src.playing = false
        val after = o.frames(1f, AvatarState.Happy)
        assertTrue(o.lipSync.activityLevel < 0.01f)
        assertTrue(after[Blendshape.MouthPressLeft] < 0.01f)
        assertTrue(after[Blendshape.MouthSmileLeft] > 0.6f)
    }

    @Test fun `mouth attack is fast but smoothed, never a jump`() {
        val src = FakeSource().apply { timeline = VisemeTimeline(listOf(VisemeEvent(0, Viseme.SIL), VisemeEvent(500, Viseme.AA))); playing = true }
        val o = AnimationOrchestrator(Random(1), true, { false }, src)
        o.frames(0.5f, AvatarState.Speaking)
        src.position = 500
        val pose = AvatarPose()
        o.step(1f / 60f, AvatarState.Speaking); o.update(Long.MIN_VALUE + 1, AvatarState.Speaking, pose)
        val first = pose[Blendshape.JawOpen]
        assertTrue("first frame jaw=$first", first in 0.1f..0.5f)
        repeat(9) { o.step(1f / 60f, AvatarState.Speaking) }
        o.update(Long.MIN_VALUE + 1, AvatarState.Speaking, pose)
        assertTrue(pose[Blendshape.JawOpen] > 0.6f) // ~150 ms later it's there
    }

    @Test fun `off mode and missing timeline leave the expression mouth alone`() {
        val src = FakeSource().apply { playing = true; mode = LipSyncMode.Off }
        val o = AnimationOrchestrator(Random(1), true, { false }, src)
        val pose = o.frames(1f, AvatarState.Happy)
        assertTrue(pose[Blendshape.MouthSmileLeft] > 0.6f)
        src.mode = LipSyncMode.Viseme // playing, no timeline yet → mouth at rest
        val p2 = o.frames(0.5f, AvatarState.Speaking)
        assertTrue(p2[Blendshape.JawOpen] < 0.01f)
    }
}
