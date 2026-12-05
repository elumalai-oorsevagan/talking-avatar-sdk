package io.github.elumalaioorsevagan.talkingavatar.sample

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.ui.FloatingAvatarView

/**
 * Live debug overlay (LLD §10): state, emotion, gesture, speech and audio clock, current viseme,
 * measured P/B/M closure timing (target |Δ| ≤ 40 ms), and the renderer's fps, frame cost, render
 * resolution, framing and throttle. Refreshes 5× per second only while attached; tap to collapse.
 *
 * Holds the activity's views only while attached (removed with the activity), so it can't leak it.
 */
@OptIn(AvatarDebugApi::class)
class DebugPanel private constructor(
    activity: Activity,
    private val manager: AvatarManager,
    private val avatar: () -> FloatingAvatarView?,
) : TextView(activity) {

    private var collapsed = false
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            postDelayed(this, REFRESH_MS)
        }
    }

    init {
        typeface = Typeface.MONOSPACE
        textSize = 10.5f
        setTextColor(Color.WHITE)
        setBackgroundColor(0xF2101418.toInt()) // nearly opaque: host text must not show through
        setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
        setOnClickListener { collapsed = !collapsed; refresh() }
        contentDescription = "Avatar debug panel"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    /** Text of the last refresh (also used by tests). */
    fun refresh(): String {
        val s = manager.debugSnapshot()
        val r = avatar()?.renderSurface?.stats
        val c = s.lipClosures
        val closureLine = if (c.measured + c.missed == 0) {
            "P/B/M Δ  - (play a clip with visemes)"
        } else {
            val ok = c.missed == 0 && c.maxAbsDeltaMs <= TARGET_MS
            "P/B/M Δ  n=${c.measured} miss=${c.missed} mean=%+.0f max|Δ|=%d last=%s ms %s".format(
                c.meanDeltaMs, c.maxAbsDeltaMs, c.lastDeltaMs?.let { "%+d".format(it) } ?: "-",
                if (ok) "✓≤$TARGET_MS" else "✗>$TARGET_MS",
            )
        }
        val renderLine = r?.let {
            "render   %.0f fps  %.2f ms/frame  %d×%d px  %s  x%d  #%d".format(
                it.fps, it.avgFrameCostMs, it.widthPx, it.heightPx, it.framing ?: "-", it.frameIntervalMultiplier, it.framesRendered,
            )
        } ?: "render   - (no on-device surface)"
        val full = buildString {
            appendLine("state    ${s.state}   emotion ${s.emotion.emotion} %.2f".format(s.emotion.intensity))
            appendLine("gesture  ${s.gesture ?: "-"}${if (s.clipGesture != null) " (clip)" else ""}")
            appendLine("speech   ${s.speechId?.take(8) ?: "-"}  ${s.lipSyncMode ?: "-"}  clock ${if (s.playbackPositionMs >= 0) "${s.playbackPositionMs} ms" else "-"}")
            appendLine("mouth    viseme ${s.currentViseme ?: "-"}  activity %.2f  jaw %.2f".format(s.mouthActivity, s.jawOpen))
            appendLine(closureLine)
            append(renderLine)
        }
        text = if (collapsed) "debug ▸ ${s.state} · ${r?.fps?.let { "%.0f fps".format(it) } ?: "-"}" else full
        return full
    }

    companion object {
        private const val REFRESH_MS = 200L
        const val TARGET_MS = 40L // HLD MVP criterion 2

        /** Adds the panel at the top of [activity]'s content, below the status bar. */
        fun attach(activity: Activity, manager: AvatarManager, avatar: () -> FloatingAvatarView?): DebugPanel {
            val panel = DebugPanel(activity, manager, avatar)
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            content.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            ViewCompat.setOnApplyWindowInsetsListener(panel) { v, insets ->
                (v.layoutParams as FrameLayout.LayoutParams).topMargin = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
                v.requestLayout()
                insets
            }
            panel.requestApplyInsets()
            return panel
        }
    }
}
