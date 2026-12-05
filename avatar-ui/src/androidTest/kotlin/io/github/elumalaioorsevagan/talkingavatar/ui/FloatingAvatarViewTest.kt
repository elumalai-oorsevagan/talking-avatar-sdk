package io.github.elumalaioorsevagan.talkingavatar.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarEventListener
import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class FloatingAvatarViewTest {

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val density = instr.targetContext.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).roundToInt()

    @After fun tearDown() {
        instr.runOnMainSync { TalkingAvatar.getOrNull()?.destroy() }
    }

    private fun settle(ms: Long = 450) {
        instr.waitForIdleSync()
        SystemClock.sleep(ms)
        instr.waitForIdleSync()
    }

    /** Visual top-left of the avatar inside its parent. */
    private fun FloatingAvatarView.pos(): Pair<Int, Int> = (left + translationX).roundToInt() to (top + translationY).roundToInt()

    private fun assertNear(expected: Int, actual: Int, msg: String) =
        assertTrue("$msg: expected $expected, was $actual", abs(expected - actual) <= 2)

    @Test fun defaultSizeAndBottomEndCorner() {
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            settle()
            sc.onActivity { a ->
                val v = a.avatar
                val parent = v.parent as ViewGroup
                assertEquals(dp(80), v.width)
                assertEquals(dp(80), v.height)
                val (x, y) = v.pos()
                assertNear(parent.width - dp(16) - dp(80), x, "x")
                assertNear(parent.height - dp(16) - dp(80), y, "y")
            }
        }
    }

    @Test fun customSizeTopStartAndExpandCollapse() {
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            settle()
            sc.onActivity { it.avatar.manager.setAvatarSize(120, 140, animate = false); it.avatar.manager.setPosition(AvatarPosition.TopStart, animate = false) }
            settle()
            sc.onActivity { a ->
                assertEquals(dp(120), a.avatar.width)
                assertEquals(dp(140), a.avatar.height)
                assertEquals(dp(16) to dp(16), a.avatar.pos())
                a.avatar.manager.expand()
            }
            settle()
            sc.onActivity { a ->
                assertEquals(dp(220), a.avatar.width)
                assertEquals(dp(16) to dp(16), a.avatar.pos())
                a.avatar.manager.collapse()
            }
            settle()
            sc.onActivity { assertEquals(dp(120), it.avatar.width) }
        }
    }

    @Test fun dragSnapsToNearestSideAndPersistsPosition() {
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            settle()
            var startX = 0f
            var startY = 0f
            sc.onActivity { a ->
                val loc = IntArray(2).also(a.avatar::getLocationOnScreen)
                startX = loc[0] + a.avatar.width / 2f
                startY = loc[1] + a.avatar.height / 2f
            }
            // Drag left by 60% of the parent width and up by 300px: it should snap to the start side.
            var parentW = 0
            sc.onActivity { parentW = (it.avatar.parent as ViewGroup).width }
            val t0 = SystemClock.uptimeMillis()
            val events = buildList {
                add(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, startX, startY, 0))
                for (i in 1..10) {
                    add(MotionEvent.obtain(t0, t0 + i * 16, MotionEvent.ACTION_MOVE, startX - parentW * 0.06f * i, startY - 30f * i, 0))
                }
                add(MotionEvent.obtain(t0, t0 + 200, MotionEvent.ACTION_UP, startX - parentW * 0.6f, startY - 300f, 0))
            }
            events.forEach { instr.sendPointerSync(it) }
            settle()
            sc.onActivity { a ->
                val (x, _) = a.avatar.pos()
                assertNear(dp(16), x, "snapped x")
                val p = a.avatar.manager.layout.value.position
                assertTrue("position should be Absolute, was $p", p is AvatarPosition.Absolute)
            }
            // Recreate: the dragged position survives.
            var before: Pair<Int, Int>? = null
            sc.onActivity { before = it.avatar.pos() }
            sc.recreate()
            settle()
            sc.onActivity { assertEquals(before, it.avatar.pos()) }
        }
    }

    @Test fun tapDispatchesClick() {
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            settle()
            var clicks = 0
            var x = 0f
            var y = 0f
            sc.onActivity { a ->
                a.avatar.manager.addListener(object : AvatarEventListener { override fun onAvatarClicked() { clicks++ } })
                val loc = IntArray(2).also(a.avatar::getLocationOnScreen)
                x = loc[0] + a.avatar.width / 2f
                y = loc[1] + a.avatar.height / 2f
            }
            val t = SystemClock.uptimeMillis()
            instr.sendPointerSync(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
            instr.sendPointerSync(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0))
            instr.waitForIdleSync()
            assertEquals(1, clicks)
        }
    }

    @Test fun attachToIsIdempotent() {
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            sc.onActivity { a -> assertSame(a.avatar, a.avatar.manager.attachTo(a)) }
        }
    }

    @Test fun renderActiveFollowsLifecycle() {
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            settle()
            sc.onActivity { assertTrue(it.avatar.renderActive.value) }
            sc.moveToState(Lifecycle.State.CREATED)
            instr.waitForIdleSync()
            sc.onActivity { assertFalse(it.avatar.renderActive.value) }
            sc.moveToState(Lifecycle.State.RESUMED)
            settle(100)
            sc.onActivity { assertTrue(it.avatar.renderActive.value) }
        }
    }

    @Test fun activityIsNotLeakedAfterClose() {
        var ref: WeakReference<TestHostActivity>? = null
        ActivityScenario.launch(TestHostActivity::class.java).use { sc ->
            settle(100)
            sc.onActivity { a -> ref = WeakReference(a); a.avatar.manager.setAvatarSize(AvatarSize.Large) }
        }
        // The manager stays alive (process-scoped) but must not keep the Activity.
        repeat(10) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            SystemClock.sleep(100)
            if (ref!!.get() == null) return@repeat
        }
        assertNull("Activity leaked", ref!!.get())
        assertTrue(TalkingAvatar.isInitialized)
    }
}
