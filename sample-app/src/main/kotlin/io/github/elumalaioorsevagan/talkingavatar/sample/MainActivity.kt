package io.github.elumalaioorsevagan.talkingavatar.sample

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.ui.AvatarViewStyle
import io.github.elumalaioorsevagan.talkingavatar.ui.FloatingAvatarView
import io.github.elumalaioorsevagan.talkingavatar.ui.attachTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * What an integrating app looks like: an ordinary screen of host content with the floating avatar
 * on top, added with one call (`manager.attachTo(this)`). Tap the avatar to expand it; the buttons
 * open the full control screen, toggle the debug panel and play the bundled clip.
 */
class MainActivity : ComponentActivity() {

    private val manager: AvatarManager by lazy { checkNotNull(TalkingAvatar.getOrNull()) { "SampleApp must initialize TalkingAvatar" } }
    private var avatar: FloatingAvatarView? = null
    private var debugPanel: DebugPanel? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(buildContent())
        avatar = manager.attachTo(this, AvatarViewStyle.Bubble)
        if (SampleSettings.debugPanel) showDebugPanel(true)
        scope.launch { manager.events.collect { if (it is AvatarEvent.Clicked) manager.toggleExpanded() } }
    }

    override fun onDestroy() {
        scope.cancel()
        avatar = null
        debugPanel = null
        super.onDestroy()
    }

    private fun showDebugPanel(show: Boolean) {
        SampleSettings.debugPanel = show
        if (show && debugPanel == null) {
            debugPanel = DebugPanel.attach(this, manager) { avatar }
        } else if (!show) {
            debugPanel?.let { (it.parent as? ViewGroup)?.removeView(it) }
            debugPanel = null
        }
    }

    private fun buildContent(): View {
        val root = FrameLayout(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(96))
        }
        val scroll = ScrollView(this).apply { addView(column) }
        root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }
        column.addView(TextView(this).apply {
            text = getString(R.string.host_title)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.host_subtitle)
            setPadding(0, dp(4), 0, dp(8))
        })
        column.addView(buttonRow(
            "Avatar controls" to { startActivity(Intent(this, AvatarDemoActivity::class.java)) },
            "Debug panel" to { showDebugPanel(debugPanel == null) },
        ))
        column.addView(buttonRow(
            "Ask the assistant" to { manager.speak(SampleAudioProvider.PREFIX + "demo") },
            "Stop" to { manager.stopSpeaking() },
        ))
        // Ordinary host content the avatar floats over.
        HOST_ITEMS.forEachIndexed { i, (title, body) -> column.addView(card(i, title, body)) }
        return root
    }

    private fun card(index: Int, title: String, body: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(CARD_COLORS[index % CARD_COLORS.size])
        }
        addView(TextView(context).apply { text = title; textSize = 16f; setTypeface(typeface, Typeface.BOLD) })
        addView(TextView(context).apply { text = body; setPadding(0, dp(4), 0, 0) })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        }
    }

    private companion object {
        val CARD_COLORS = intArrayOf(0xFFE8F0FE.toInt(), 0xFFFCE8E6.toInt(), 0xFFE6F4EA.toInt(), 0xFFFEF7E0.toInt())
        val HOST_ITEMS = listOf(
            "Your order is on its way" to "Estimated delivery tomorrow between 9:00 and 12:00.",
            "Recommended for you" to "Based on your recent activity. Tap to see more items.",
            "Account security" to "Review the devices signed in to your account.",
            "Weekly summary" to "You completed 4 of 5 goals this week.",
            "Help centre" to "Ask the assistant in the corner, or browse the articles below.",
            "Settings" to "Notifications, language, privacy.",
            "Orders" to "See past orders and returns.",
            "Messages" to "No new messages.",
        )
    }
}

/** Process-wide sample preferences (kept simple: not persisted). */
internal object SampleSettings {
    var debugPanel: Boolean = false
}
