package io.github.elumalaioorsevagan.talkingavatar.sample

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.speech.PlaybackStatus
import io.github.elumalaioorsevagan.talkingavatar.ui.AvatarViewStyle
import io.github.elumalaioorsevagan.talkingavatar.ui.FloatingAvatarView
import io.github.elumalaioorsevagan.talkingavatar.ui.attachTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Every SDK control in one screen: size, position, drag, expand, style, state, emotion (with
 * intensity), gestures, speech (device TTS, bundled clip with visemes and emotion cues), pause /
 * resume / stop, and pose sliders. The debug panel is shown at the top.
 *
 * The avatar is the procedural TEST head from tools/testhead, not the product avatar.
 */
class AvatarDemoActivity : ComponentActivity() {

    private val manager: AvatarManager by lazy { checkNotNull(TalkingAvatar.getOrNull()) { "SampleApp must initialize TalkingAvatar" } }
    private val samples: SampleAudioProvider by lazy { (application as SampleApp).samples }
    private var avatar: FloatingAvatarView? = null
    private lateinit var status: TextView
    private lateinit var log: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val debugPose = AvatarPose()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(buildContent())
        avatar = manager.attachTo(this, AvatarViewStyle.Bubble)
        DebugPanel.attach(this, manager) { avatar }

        listOf(manager.layout, manager.state, manager.rendererState, manager.playback, manager.currentSpeech, manager.emotion, manager.activeGesture)
            .forEach { flow -> scope.launch { flow.collect { updateStatus() } } }
        scope.launch {
            manager.events.collect { e ->
                if (e is AvatarEvent.Clicked) manager.toggleExpanded()
                log.text = "${e.javaClass.simpleName}  ${describe(e)}\n${log.text}".take(1200)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        avatar = null
        super.onDestroy()
    }

    private fun describe(e: AvatarEvent): String = when (e) {
        is AvatarEvent.StateChanged -> "${e.from} → ${e.to}"
        is AvatarEvent.ExpandedChanged -> "expanded=${e.expanded}"
        is AvatarEvent.Error -> e.error.message
        else -> ""
    }

    private fun describe(p: PlaybackStatus): String = when (p) {
        is PlaybackStatus.Playing -> "playing ${p.positionMs}/${p.durationMs ?: "?"} ms"
        is PlaybackStatus.Paused -> "paused ${p.positionMs} ms"
        is PlaybackStatus.Buffering -> "buffering ${p.positionMs} ms"
        else -> p.javaClass.simpleName.lowercase()
    }

    private fun updateStatus() {
        val l = manager.layout.value
        val r = when (val rs = manager.rendererState.value) {
            is RendererState.Ready -> "ready: ${rs.model.supportedBlendshapes.size} shapes, ${rs.model.supportedJoints.size} joints, " +
                "clips: ${rs.model.gestureClips.keys.joinToString().ifEmpty { "none" }}"
            is RendererState.Failed -> "FAILED: ${rs.error.message}"
            else -> rs.javaClass.simpleName
        }
        status.text = "size=${l.size.widthDp}×${l.size.heightDp}dp expanded=${l.expanded} drag=${l.draggable} ${l.position}\n" +
            "renderer=$r\nplayback=${describe(manager.playback.value)}"
    }

    private fun buildContent(): View {
        val root = FrameLayout(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(150), dp(16), dp(16)) // room for the debug panel
        }
        val scroll = ScrollView(this).apply { addView(column) }
        root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        column.addView(TextView(this).apply {
            text = getString(R.string.demo_title)
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
        })
        status = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; setPadding(0, dp(4), 0, 0) }
        column.addView(status)

        column.addView(section("Size"))
        column.addView(buttonRow(
            "S 56" to { manager.setAvatarSize(AvatarSize.Small) },
            "M 80" to { manager.setAvatarSize(AvatarSize.Medium) },
            "L 120" to { manager.setAvatarSize(AvatarSize.Large) },
            "XL 220" to { manager.setAvatarSize(AvatarSize.Expanded) },
            "Custom" to { manager.setAvatarSize(150, 190) }, // 150×190 dp
        ))
        column.addView(section("Position and behaviour"))
        column.addView(buttonRow(
            "↖" to { manager.setPosition(AvatarPosition.TopStart) },
            "↗" to { manager.setPosition(AvatarPosition.TopEnd) },
            "↙" to { manager.setPosition(AvatarPosition.BottomStart) },
            "↘" to { manager.setPosition(AvatarPosition.BottomEnd) },
        ))
        column.addView(buttonRow(
            "Expand/Collapse" to { manager.toggleExpanded() },
            "Drag on/off" to { manager.setDraggable(!manager.layout.value.draggable) },
        ))
        column.addView(buttonRow(
            "Bubble style" to { avatar?.style = AvatarViewStyle.Bubble },
            "Transparent" to { avatar?.style = AvatarViewStyle.Transparent },
        ))

        column.addView(section("Avatar (runtime switch + appearance parameters)"))
        fun look(change: (AvatarAppearance) -> AvatarAppearance) = manager.setAppearance(change(manager.appearance.value))
        column.addView(buttonRow(*SampleAvatars.presets.map { p -> p.name to { manager.setAvatar(p) } }.toTypedArray()))
        column.addView(buttonRow(
            "Skin light" to { look { it.copy(skinColor = 0xFFF1C27D.toInt()) } },
            "Skin tan" to { look { it.copy(skinColor = 0xFFC68642.toInt()) } },
            "Skin deep" to { look { it.copy(skinColor = 0xFF5C3A21.toInt()) } },
        ))
        column.addView(buttonRow(
            "Hair black" to { look { it.copy(hairColor = 0xFF161012.toInt()) } },
            "Hair silver" to { look { it.copy(hairColor = 0xFFD8D8DC.toInt()) } },
            "Hair copper" to { look { it.copy(hairColor = 0xFFC2521F.toInt()) } },
        ))
        column.addView(buttonRow(
            "Eyes green" to { look { it.copy(eyeColor = 0xFF3C8D4F.toInt()) } },
            "Shirt red" to { look { it.copy(outfitColor = 0xFFD9472B.toInt()) } },
            "Shirt blue" to { look { it.copy(outfitColor = 0xFF1E7FE0.toInt()) } },
        ))
        column.addView(buttonRow(
            "Hair short" to { look { it.copy(options = it.options + ("hairStyle" to "short")) } },
            "Hair bun" to { look { it.copy(options = it.options + ("hairStyle" to "bun")) } },
            "No hair" to { look { it.copy(options = it.options + ("hairStyle" to "none")) } },
        ))
        column.addView(buttonRow(
            "Face narrow" to { look { it.copy(shapes = it.shapes + ("faceWidth" to 0f)) } },
            "Face wide" to { look { it.copy(shapes = it.shapes + ("faceWidth" to 1f)) } },
            "Reset look" to { manager.setAppearance(AvatarAppearance.Default) },
        ))

        column.addView(section("State"))
        column.addView(buttonRow(
            "Idle" to { manager.setState(AvatarState.Idle) },
            "Listen" to { manager.setState(AvatarState.Listening) },
            "Think" to { manager.setState(AvatarState.Thinking) },
        ))
        column.addView(buttonRow(
            "Happy" to { manager.setState(AvatarState.Happy) },
            "Confused" to { manager.setState(AvatarState.Confused) },
            "Error" to { manager.setState(AvatarState.Error) },
        ))

        column.addView(section("Emotion"))
        val intensity = valueSlider("intensity", 0.8f)
        column.addView(intensity.first)
        fun emo(e: AvatarEmotion) = e.name to { manager.setEmotion(e, intensity.second()) }
        column.addView(buttonRow(emo(AvatarEmotion.Neutral), emo(AvatarEmotion.Happy), emo(AvatarEmotion.Sad), emo(AvatarEmotion.Surprised)))
        column.addView(buttonRow(emo(AvatarEmotion.Confused), emo(AvatarEmotion.Concerned), emo(AvatarEmotion.Excited)))

        column.addView(section("Gestures (Wave/Greeting use the test head's arm clip)"))
        fun ges(g: AvatarGesture) = g.name to { manager.playGesture(g); Unit }
        column.addView(buttonRow(ges(AvatarGesture.Wave), ges(AvatarGesture.Greeting), ges(AvatarGesture.Nod), ges(AvatarGesture.HeadShake)))
        column.addView(buttonRow(ges(AvatarGesture.Point), ges(AvatarGesture.Shrug), ges(AvatarGesture.ThumbsUp), ges(AvatarGesture.Explain)))
        column.addView(buttonRow("Stop gesture" to { manager.stopGesture() }))

        column.addView(section("Speech"))
        val input = EditText(this).apply {
            setText(getString(R.string.demo_tts_text))
            textSize = 14f
        }
        column.addView(input)
        column.addView(buttonRow(
            "Speak (device TTS)" to { manager.speak(input.text.toString()) },
            "Bundled clip" to { manager.speak(samples.loadBundled("demo", withEmotions = false)) },
        ))
        column.addView(buttonRow("Bundled clip + emotion cues (via provider)" to { manager.speak(SampleAudioProvider.PREFIX + "demo") }))
        column.addView(buttonRow(
            "Pause" to { manager.pauseSpeaking() },
            "Resume" to { manager.resumeSpeaking() },
            "Stop" to { manager.stopSpeaking() },
        ))

        column.addView(section("Pose debug (moving a slider overrides the animation)"))
        listOf(
            Blendshape.JawOpen, Blendshape.MouthSmileLeft, Blendshape.MouthFunnel, Blendshape.MouthPucker,
            Blendshape.EyeBlinkLeft, Blendshape.BrowInnerUp,
        ).forEach { shape -> column.addView(poseSlider(shape.arkitName, 0f, 1f) { debugPose[shape] = it }) }
        column.addView(poseSlider("headYaw", -30f, 30f) { debugPose.headYaw = it })
        column.addView(poseSlider("headPitch", -20f, 20f) { debugPose.headPitch = it })
        column.addView(buttonRow("Resume animation" to { clearDebugPose() }))

        column.addView(section("Events"))
        log = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(Color.DKGRAY) }
        column.addView(log)
        return root
    }

    private val sliders = mutableListOf<Pair<SeekBar, Int>>()

    private fun poseSlider(label: String, min: Float, max: Float, set: (Float) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        box.addView(TextView(this).apply { text = label; textSize = 11f; typeface = Typeface.MONOSPACE }, LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT))
        val zero = ((0f - min) / (max - min) * 100).toInt()
        val bar = SeekBar(this).apply {
            this.max = 100
            progress = zero
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    set(min + (max - min) * p / 100f)
                    @OptIn(AvatarDebugApi::class) manager.setDebugPoseOverride(debugPose)
                }
                override fun onStartTrackingTouch(sb: SeekBar) = Unit
                override fun onStopTrackingTouch(sb: SeekBar) = Unit
            })
        }
        sliders += bar to zero
        box.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return box
    }

    private fun clearDebugPose() {
        debugPose.reset()
        sliders.forEach { (bar, zero) -> bar.progress = zero }
        @OptIn(AvatarDebugApi::class) manager.setDebugPoseOverride(null)
    }
}
