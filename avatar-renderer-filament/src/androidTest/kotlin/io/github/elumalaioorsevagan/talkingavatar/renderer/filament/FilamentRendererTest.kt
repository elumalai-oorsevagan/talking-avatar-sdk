package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.TextureView
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarLogger
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarJoint
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderSurface
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Exercises the real Filament renderer with the project-owned procedural test head:
 * load → Ready, frames rendered, transparent background, morphs and head joint change pixels,
 * release without crashing. Generous timeouts because software-GPU emulators are very slow.
 */
@RunWith(AndroidJUnit4::class)
class FilamentRendererTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var scenario: ActivityScenario<RendererHostActivity>
    private var renderer: AvatarRenderer? = null
    private var surface: AvatarRenderSurface? = null

    /** Pose the test drives; copied into the renderer's pose every frame. */
    private val testPose = AvatarPose()

    @Before
    fun setUp() {
        scenario = ActivityScenario.launch(RendererHostActivity::class.java)
    }

    @After
    fun tearDown() {
        onMain {
            surface?.release()
            renderer?.release()
        }
        scenario.close()
    }

    @Test
    fun loadsTestHeadAndReportsCapabilities() {
        val r = createRenderer(TEST_HEAD)
        val ready = awaitReady(r)
        assertEquals("TalkingAvatar procedural test head", ready.model.name)
        assertEquals(18, ready.model.supportedBlendshapes.size)
        assertTrue(Blendshape.JawOpen in ready.model.supportedBlendshapes)
        assertTrue(Blendshape.EyeBlinkLeft in ready.model.supportedBlendshapes)
        assertTrue(AvatarJoint.Head in ready.model.supportedJoints)
        // Descriptor maps wave and greeting to the GLB's 2.4 s "Wave" animation.
        assertEquals(mapOf(AvatarGesture.Wave to 2400L, AvatarGesture.Greeting to 2400L), ready.model.gestureClips)
    }

    @Test
    fun gestureClipMovesTheArmAndReturnsToRest() {
        val r = createRenderer(TEST_HEAD)
        awaitReady(r)
        val s = attachSurface(r, BUST_DP) // bust framing: arm and hand are in view
        awaitFrames(s, 3)
        val neutral = capture(s)

        synchronized(testPose) { testPose.clipGesture = AvatarGesture.Wave; testPose.clipTimeSec = 1.0f }
        val waving = captureAfterFrames(s)
        assertTrue((s as FilamentSurface).clipActive)
        val d = diffFraction(neutral, waving)
        // The raised hand is on the avatar's right (viewer's left) half of the frame.
        val left = diffFraction(neutral, waving, xFrom = 0, xTo = waving.width / 2)
        val right = diffFraction(neutral, waving, xFrom = waving.width / 2, xTo = waving.width)

        synchronized(testPose) { testPose.clipTimeSec = 1.3f }
        val later = captureAfterFrames(s)
        val swing = diffFraction(waving, later)

        synchronized(testPose) { testPose.clipGesture = null }
        val back = captureAfterFrames(s)
        assertTrue(!s.clipActive)
        val rest = diffFraction(neutral, back)
        if (d < 0.02 || rest >= 0.003 || swing <= 0.003) { save("clip_neutral", neutral); save("clip_wave", waving); save("clip_later", later); save("clip_back", back) }
        assertTrue("wave clip changed too few pixels ($d)", d > 0.02)
        assertTrue("arm should rise on the viewer's left (left=$left right=$right)", left > 4 * right)
        assertTrue("clip time should move the forearm ($swing)", swing > 0.003)
        assertTrue("after the clip the model must be back at rest (diff=$rest)", rest < 0.003)
    }

    @Test
    fun missingModelFailsWithModelNotFound() {
        val r = createRenderer(AvatarModelSource.Asset("avatars/does-not-exist.avatar.json"))
        val state = awaitTerminal(r)
        assertTrue("expected Failed, got $state", state is RendererState.Failed)
        assertTrue((state as RendererState.Failed).error is AvatarError.ModelNotFound)
    }

    @Test
    fun rendersTransparentBackgroundAndReactsToPose() {
        val r = createRenderer(TEST_HEAD)
        awaitReady(r)
        val s = attachSurface(r)
        awaitFrames(s, 3)

        val neutral = capture(s)
        // Corner of a head-framed view is outside the head: must be fully transparent.
        assertTrue("corner alpha=${Color.alpha(neutral.getPixel(2, 2))}", Color.alpha(neutral.getPixel(2, 2)) < 8)
        // Centre is the face: must be opaque.
        assertTrue(Color.alpha(neutral.getPixel(neutral.width / 2, neutral.height / 2)) > 200)

        synchronized(testPose) { testPose[Blendshape.JawOpen] = 1f }
        val jaw = captureAfterFrames(s)
        assertTrue("jawOpen changed too few pixels", diffFraction(neutral, jaw) > 0.003)

        synchronized(testPose) { testPose.reset(); testPose.headYaw = 30f }
        val yaw = captureAfterFrames(s)
        assertTrue("head yaw changed too few pixels", diffFraction(neutral, yaw) > 0.02)

        synchronized(testPose) { testPose.reset() }
        val back = captureAfterFrames(s)
        val d = diffFraction(neutral, back)
        if (d >= 0.003) { save("neutral", neutral); save("jaw", jaw); save("yaw", yaw); save("back", back) }
        assertTrue("reset should return to neutral (diff=$d)", d < 0.003)
    }

    @OptIn(io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi::class)
    @Test
    fun reportsRenderStats() {
        val r = createRenderer(TEST_HEAD)
        awaitReady(r)
        val s = attachSurface(r)
        awaitFrames(s, 45) // > 1 s at the test's 30 fps cap
        val st = checkNotNull(s.stats)
        val px = (SIZE_DP * context.resources.displayMetrics.density).toInt()
        assertEquals(px, st.widthPx)
        assertEquals(px, st.heightPx)
        assertEquals("head", st.framing)
        assertEquals(1, st.frameIntervalMultiplier)
        assertTrue("fps=${st.fps} (cap 30)", st.fps in 24f..31f)
        assertTrue("cost=${st.avgFrameCostMs}", st.avgFrameCostMs > 0f && st.avgFrameCostMs < 16f)
        onMain { s.setActive(false) }
        SystemClock.sleep(1_200)
        assertEquals("fps after stopping", 0f, checkNotNull(s.stats).fps)
    }

    @Test
    fun inactiveSurfaceStopsRenderingAndReleaseIsIdempotent() {
        val r = createRenderer(TEST_HEAD)
        awaitReady(r)
        val s = attachSurface(r)
        awaitFrames(s, 2)
        onMain { s.setActive(false) }
        SystemClock.sleep(300)
        val frozen = s.framesRendered
        SystemClock.sleep(700)
        assertEquals(frozen, s.framesRendered)
        onMain {
            s.release(); s.release()
            r.release(); r.release()
        }
        surface = null; renderer = null
    }

    @Test
    fun appearanceChangesColoursShapesAndOptionsAndRestores() {
        val r = createRenderer(TEST_HEAD)
        val ready = awaitReady(r)
        assertEquals(setOf("skin", "hair", "eyes", "outfit", "lips"), ready.model.appearance.colors.keys)
        assertEquals(setOf("faceWidth"), ready.model.appearance.shapes.keys)
        assertEquals(setOf("short", "bun", "none"), ready.model.appearance.options.getValue("hairStyle").variants.keys)
        val s = attachSurface(r)
        awaitFrames(s, 3)
        val neutral = capture(s)
        val cx = neutral.width / 2; val cy = (neutral.height * 0.62).toInt() // cheek/nose area: skin

        onMain { r.setAppearance(AvatarAppearance(skinColor = 0xFF20C040.toInt())) }
        val green = captureAfterFrames(s)
        val p = green.getPixel(cx, cy)
        val skinDiff = diffFraction(neutral, green)
        onMain { r.setAppearance(AvatarAppearance(options = mapOf("hairStyle" to "none"))) }
        val bald = captureAfterFrames(s)
        val hairDiff = diffFraction(neutral, bald)
        onMain { r.setAppearance(AvatarAppearance(shapes = mapOf("faceWidth" to 1f))) }
        val wide = captureAfterFrames(s)
        val wideDiff = diffFraction(neutral, wide)
        onMain { r.setAppearance(AvatarAppearance.Default) }
        val back = captureAfterFrames(s)
        val rest = diffFraction(neutral, back)
        if (rest >= 0.003 || hairDiff < 0.008) { save("look_neutral", neutral); save("look_green", green); save("look_bald", bald); save("look_wide", wide); save("look_back", back) }
        assertTrue("skin should turn green: ${Integer.toHexString(p)}", Color.green(p) > Color.red(p) + 40)
        assertTrue("skin colour changed too few pixels ($skinDiff)", skinDiff > 0.1)
        assertTrue("hairStyle=none should remove the hair ($hairDiff)", hairDiff > 0.008)
        assertTrue("faceWidth should widen the face ($wideDiff)", wideDiff > 0.005)
        assertTrue("default appearance must restore the authored look (diff=$rest)", rest < 0.003)
    }

    @Test
    fun switchModelInPlaceAndKeepsCurrentModelOnFailure() {
        val r = createRenderer(TEST_HEAD)
        awaitReady(r)
        val s = attachSurface(r)
        awaitFrames(s, 3)
        val results = java.util.concurrent.LinkedBlockingQueue<Any>()
        onMain { assertTrue(r.switchModel(TEST_HEAD_ALT) { results.put(it ?: "ok") }) }
        assertEquals("ok", results.poll(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS))
        assertEquals("TalkingAvatar test head (alt)", (r.state.value as RendererState.Ready).model.name)
        awaitFrames(s, s.framesRendered + 5) // the surface renders the new model
        val alt = capture(s)
        assertTrue(Color.alpha(alt.getPixel(alt.width / 2, alt.height / 2)) > 200)

        onMain { assertTrue(r.switchModel(AvatarModelSource.Asset("avatars/nope.avatar.json")) { results.put(it ?: "ok") }) }
        val error = results.poll(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertTrue("expected ModelNotFound, got $error", error is AvatarError.ModelNotFound)
        assertEquals("TalkingAvatar test head (alt)", (r.state.value as RendererState.Ready).model.name)
        val before = s.framesRendered
        awaitFrames(s, before + 5)
        assertTrue("current model must keep rendering", diffFraction(alt, capture(s)) < 0.003)
    }

    // --- helpers ---

    private fun createRenderer(model: AvatarModelSource): AvatarRenderer {
        lateinit var r: AvatarRenderer
        onMain {
            r = FilamentRenderer.Factory(maxFrameRate = 30).create(context, model, AvatarLogger.Logcat)
            r.load()
        }
        renderer = r
        return r
    }

    private fun attachSurface(r: AvatarRenderer, sizeDp: Int = SIZE_DP): AvatarRenderSurface {
        lateinit var s: AvatarRenderSurface
        scenario.onActivity { a ->
            s = r.createSurface(a) { _, pose -> synchronized(testPose) { pose.copyFrom(testPose) } }
            s.setViewSizeDp(sizeDp, sizeDp)
            val px = (sizeDp * a.resources.displayMetrics.density).toInt()
            a.root.addView(s.view, FrameLayout.LayoutParams(px, px))
            s.setActive(true)
        }
        surface = s
        return s
    }

    private fun awaitReady(r: AvatarRenderer): RendererState.Ready {
        val state = awaitTerminal(r)
        if (state !is RendererState.Ready) fail("renderer not ready: $state")
        return state as RendererState.Ready
    }

    private fun awaitTerminal(r: AvatarRenderer): RendererState {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            val st = r.state.value
            if (st is RendererState.Ready || st is RendererState.Failed) return st
            SystemClock.sleep(50)
        }
        fail("renderer stuck in ${r.state.value}")
        error("unreachable")
    }

    private fun awaitFrames(s: AvatarRenderSurface, count: Long) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (s.framesRendered < count) {
            if (SystemClock.uptimeMillis() > deadline) fail("only ${s.framesRendered} frames rendered")
            SystemClock.sleep(50)
        }
    }

    /** Waits for a few new frames so a pose change is on screen, then captures. */
    private fun captureAfterFrames(s: AvatarRenderSurface): Bitmap {
        awaitFrames(s, s.framesRendered + 4)
        return capture(s)
    }

    private fun capture(s: AvatarRenderSurface): Bitmap {
        lateinit var b: Bitmap
        onMain { b = checkNotNull((s.view as TextureView).bitmap) { "TextureView has no content" } }
        return b
    }

    /**
     * Fraction of pixels whose premultiplied RGBA differs noticeably. Premultiplied, because
     * [Bitmap.getPixel] un-premultiplies and near-transparent edge/dither pixels would otherwise
     * produce huge, meaningless RGB differences.
     */
    private fun diffFraction(a: Bitmap, b: Bitmap, xFrom: Int = 0, xTo: Int = a.width): Double {
        val w = a.width; val h = a.height
        val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }
        val pb = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        var changed = 0
        for (y in 0 until h) for (x in xFrom until xTo) {
            val i = y * w + x
            if (premulDistance(pa[i], pb[i]) > 48) changed++
        }
        return changed.toDouble() / ((xTo - xFrom) * h)
    }

    private fun premulDistance(p: Int, q: Int): Int {
        val ap = Color.alpha(p); val aq = Color.alpha(q)
        fun pm(c: Int, al: Int) = c * al / 255
        return abs(pm(Color.red(p), ap) - pm(Color.red(q), aq)) +
            abs(pm(Color.green(p), ap) - pm(Color.green(q), aq)) +
            abs(pm(Color.blue(p), ap) - pm(Color.blue(q), aq)) + abs(ap - aq)
    }

    private fun save(name: String, b: Bitmap) {
        val dir = context.getExternalFilesDir(null) ?: return
        java.io.File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private companion object {
        val TEST_HEAD = AvatarModelSource.Asset("avatars/testhead/testhead.avatar.json")
        val TEST_HEAD_ALT = AvatarModelSource.Asset("avatars/testhead/testhead-alt.avatar.json")
        const val SIZE_DP = 120
        const val BUST_DP = 220
        const val TIMEOUT_MS = 60_000L
    }
}
