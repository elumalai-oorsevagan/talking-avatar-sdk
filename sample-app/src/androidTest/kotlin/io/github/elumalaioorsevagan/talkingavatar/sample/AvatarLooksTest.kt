package io.github.elumalaioorsevagan.talkingavatar.sample

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runtime avatar switching and appearance parameters through the whole sample stack (manager → floating
 * view → Filament). Saves a strip of the looks to the app's external files dir (looks.png) for review.
 */
@RunWith(AndroidJUnit4::class)
class AvatarLooksTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val manager: AvatarManager get() = checkNotNull(TalkingAvatar.getOrNull())

    @After fun tearDown() {
        onMain { manager.setAvatar(SampleAvatars.presets.first()); manager.setAvatarSize(AvatarSize.Medium, animate = false) }
        awaitModel("TalkingAvatar procedural test head")
    }

    @Test fun presetsAndAppearanceChangeTheRenderedAvatar() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onMain { manager.setAvatarSize(AvatarSize.Expanded, animate = false) }
            awaitModel("TalkingAvatar procedural test head")
            val shots = mutableListOf<Bitmap>()
            shots += settleAndCapture()
            for (preset in SampleAvatars.presets.drop(1)) {
                onMain { manager.setAvatar(preset) }
                awaitModel(if (preset.id == "copper") "TalkingAvatar test head (alt)" else "TalkingAvatar procedural test head")
                assertEquals(preset.appearance, manager.appearance.value)
                shots += settleAndCapture()
            }
            onMain { manager.setAppearance(manager.appearance.value.copy(options = mapOf("hairStyle" to "none"), eyeColor = 0xFF3C8D4F.toInt())) }
            shots += settleAndCapture()
            onMain { manager.setAvatar(SampleAvatars.presets.first()) }
            awaitModel("TalkingAvatar procedural test head")
            val back = settleAndCapture()

            // Each look differs from the default; returning to the default preset restores it.
            for (i in 1 until shots.size) assertTrue("look $i equals the default", diff(shots[0], shots[i]) > 0.02)
            assertTrue("default preset should look like the start (${diff(shots[0], back)})", diff(shots[0], back) < 0.02)
            saveStrip(shots + back)
        }
    }

    private fun awaitModel(name: String) {
        val deadline = SystemClock.uptimeMillis() + 30_000
        while ((manager.rendererState.value as? RendererState.Ready)?.model?.name != name) {
            check(SystemClock.uptimeMillis() < deadline) { "model $name not ready: ${manager.rendererState.value}" }
            SystemClock.sleep(50)
        }
    }

    /** Waits for idle motion to be captured at a comparable moment: freezes nothing, just lets frames settle. */
    private fun settleAndCapture(): Bitmap {
        SystemClock.sleep(900)
        lateinit var b: Bitmap
        onMain {
            val activity = checkNotNull(androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).firstOrNull())
            val tv = findTexture(activity.window.decorView) ?: error("no TextureView")
            b = checkNotNull(tv.bitmap)
        }
        return b
    }

    private fun findTexture(v: View): TextureView? {
        if (v is TextureView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findTexture(v.getChildAt(i))?.let { return it }
        return null
    }

    /** Fraction of clearly different pixels (premultiplied), ignoring the idle head motion's small shifts. */
    private fun diff(a: Bitmap, b: Bitmap): Double {
        val w = minOf(a.width, b.width); val h = minOf(a.height, b.height)
        var changed = 0
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            fun pm(c: Int, al: Int) = c * al / 255
            val d = kotlin.math.abs(pm(Color.red(p), Color.alpha(p)) - pm(Color.red(q), Color.alpha(q))) +
                kotlin.math.abs(pm(Color.green(p), Color.alpha(p)) - pm(Color.green(q), Color.alpha(q))) +
                kotlin.math.abs(pm(Color.blue(p), Color.alpha(p)) - pm(Color.blue(q), Color.alpha(q)))
            if (d > 90) changed++
        }
        return changed.toDouble() / ((w / 2) * (h / 2))
    }

    private fun saveStrip(shots: List<Bitmap>) {
        val w = shots[0].width; val h = shots[0].height
        val strip = Bitmap.createBitmap(w * shots.size, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(strip)
        c.drawColor(0xFFE9ECEF.toInt())
        shots.forEachIndexed { i, s -> c.drawBitmap(s, (i * w).toFloat(), 0f, null) }
        val dir = instrumentation.targetContext.getExternalFilesDir(null) ?: return
        java.io.File(dir, "looks.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
