package io.github.elumalaioorsevagan.talkingavatar.sample

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.ui.AvatarViewStyle
import io.github.elumalaioorsevagan.talkingavatar.ui.FloatingAvatarView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference

/**
 * The HLD §11 MVP acceptance criteria, checked on a real device with the real sample app
 * (Filament renderer, AudioTrack engine, process-scoped manager):
 *  1. transparent at 56/80/120/220 dp (no rectangle over host content)
 *  2. P/B/M closures within 40 ms of the audio clock (measured on rendered frames)
 *  3. no rendering while the app is in the background
 *  4. no Activity leak after 20 recreations (configuration changes)
 * The device must be unlocked. Test 2 is audible.
 */
@OptIn(AvatarDebugApi::class)
@RunWith(AndroidJUnit4::class)
class SampleAcceptanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val manager: AvatarManager get() = checkNotNull(TalkingAvatar.getOrNull())
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun tearDown() {
        onMain { manager.stopSpeaking(); manager.setAvatarSize(AvatarSize.Medium, animate = false) }
        scenario?.close()
        SampleSettings.debugPanel = false
    }

    @Test fun avatarIsTransparentAtEverySize() {
        val s = launch()
        val view = avatarView(s)
        onMain { view.style = AvatarViewStyle.Transparent }
        for (size in listOf(AvatarSize.Small, AvatarSize.Medium, AvatarSize.Large, AvatarSize.Expanded)) {
            onMain { manager.setAvatarSize(size, animate = false) }
            val surface = checkNotNull(view.renderSurface)
            awaitFrames(surface.framesRendered + 6) { surface.framesRendered }
            val bmp = capture(surface.view as TextureView)
            val w = bmp.width; val h = bmp.height
            val expectedPx = (size.widthDp * instrumentation.targetContext.resources.displayMetrics.density).toInt()
            assertEquals("render size at ${size.widthDp}dp", expectedPx.toFloat(), w.toFloat(), 2f)
            // Top corners are outside the avatar at every framing (bust framing shows shoulders at the bottom).
            for ((x, y) in listOf(1 to 1, w - 2 to 1)) {
                val a = Color.alpha(bmp.getPixel(x, y))
                assertTrue("${size.widthDp}dp corner ($x,$y) alpha=$a", a < 8)
            }
            val transparent = fraction(bmp) { Color.alpha(it) < 8 }
            assertTrue("${size.widthDp}dp: only ${"%.0f".format(transparent * 100)}% transparent", transparent > 0.15)
            val centre = Color.alpha(bmp.getPixel(w / 2, h / 2))
            assertTrue("${size.widthDp}dp centre alpha=$centre (avatar must be drawn)", centre > 200)
            assertTrue("no view background behind the render surface", view.background == null)
        }
    }

    @Test fun lipClosuresAreWithin40msOfTheAudioClock() {
        val s = launch()
        val view = avatarView(s)
        val surface = checkNotNull(view.renderSurface)
        awaitFrames(surface.framesRendered + 10) { surface.framesRendered }
        lateinit var handle: io.github.elumalaioorsevagan.talkingavatar.speech.SpeechHandle
        onMain { handle = manager.speak(SampleAudioProvider.PREFIX + "demo") }
        val outcome = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(20_000) { handle.await() } }
        assertEquals(io.github.elumalaioorsevagan.talkingavatar.speech.SpeechOutcome.Completed, outcome)
        lateinit var snap: io.github.elumalaioorsevagan.talkingavatar.AvatarDebugSnapshot
        onMain { snap = manager.debugSnapshot() }
        val c = snap.lipClosures
        android.util.Log.i("SampleAcceptance", "P/B/M closures: $c, render ${surface.stats}")
        assertEquals("closures measured (bundled clip has 8)", 8, c.measured)
        assertEquals("missed closures", 0, c.missed)
        assertTrue("max |Δ| = ${c.maxAbsDeltaMs} ms, mean ${c.meanDeltaMs} ms", c.maxAbsDeltaMs <= 40)
    }

    @Test fun noRenderingInTheBackground() {
        val s = launch()
        val surface = checkNotNull(avatarView(s).renderSurface)
        awaitFrames(surface.framesRendered + 10) { surface.framesRendered }
        s.moveToState(Lifecycle.State.CREATED) // stopped, as when the user leaves the app
        SystemClock.sleep(400)
        val frozen = surface.framesRendered
        SystemClock.sleep(1_000)
        assertEquals("frames rendered while stopped", frozen, surface.framesRendered)
        s.moveToState(Lifecycle.State.RESUMED)
        awaitFrames(frozen + 10) { surface.framesRendered }
    }

    @Test fun noActivityLeakAfter20Recreations() {
        SampleSettings.debugPanel = true // include the debug panel and its refresh loop
        val s = launch()
        val refs = mutableListOf<WeakReference<Activity>>()
        repeat(20) {
            s.onActivity { refs += WeakReference(it) }
            s.recreate()
        }
        var current: Activity? = null
        s.onActivity { current = it }
        val deadline = SystemClock.elapsedRealtime() + 15_000
        // Count without holding: a list of the survivors would itself keep them reachable across gc().
        fun aliveCount() = refs.count { r -> r.get().let { it != null && it !== current } }
        var alive: Int
        do {
            Runtime.getRuntime().gc()
            System.runFinalization()
            @Suppress("UNUSED_VARIABLE") val pressure = ByteArray(4 * 1024 * 1024)
            SystemClock.sleep(100)
            alive = aliveCount()
        } while (alive > 0 && SystemClock.elapsedRealtime() < deadline)
        assertEquals("destroyed activities still reachable (of 20)", 0, alive)
        current = null
    }

    // --- helpers ---

    private fun launch(): ActivityScenario<MainActivity> {
        val s = ActivityScenario.launch(MainActivity::class.java)
        scenario = s
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (manager.rendererState.value !is RendererState.Ready) {
            if (manager.rendererState.value is RendererState.Failed) fail("renderer failed: ${manager.rendererState.value}")
            if (SystemClock.elapsedRealtime() > deadline) fail("renderer not ready")
            SystemClock.sleep(50)
        }
        return s
    }

    private fun avatarView(s: ActivityScenario<MainActivity>): FloatingAvatarView {
        var found: FloatingAvatarView? = null
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (found?.renderSurface == null) {
            s.onActivity { found = find(it.window.decorView) }
            if (SystemClock.elapsedRealtime() > deadline) fail("no avatar surface")
            SystemClock.sleep(50)
        }
        return found!!
    }

    private fun find(v: View): FloatingAvatarView? = when (v) {
        is FloatingAvatarView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
        else -> null
    }

    private fun awaitFrames(target: Long, frames: () -> Long) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (frames() < target) {
            if (SystemClock.elapsedRealtime() > deadline) fail("frames stuck at ${frames()} (wanted $target)")
            SystemClock.sleep(20)
        }
    }

    private fun capture(v: TextureView): Bitmap {
        lateinit var b: Bitmap
        onMain { b = checkNotNull(v.bitmap) }
        return b
    }

    private fun fraction(b: Bitmap, test: (Int) -> Boolean): Double {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return px.count(test).toDouble() / px.size
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
