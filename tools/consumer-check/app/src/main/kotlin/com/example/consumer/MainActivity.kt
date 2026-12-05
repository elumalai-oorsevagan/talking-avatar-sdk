package com.example.consumer

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechOutcome
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeParsers
import io.github.elumalaioorsevagan.talkingavatar.ui.attachTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Self-test of a minified release build: waits for the renderer, plays a gesture and an emotion,
 * speaks a clip with visemes, then logs `CONSUMER_CHECK PASS|FAIL ...` for verify.sh.
 */
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(AvatarDebugApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val label = TextView(this).apply { text = "Host content"; textSize = 20f; setPadding(48, 160, 48, 48) }
        setContentView(label)
        val manager = TalkingAvatar.getOrNull()!!
        val avatar = manager.attachTo(this)
        scope.launch {
            try {
                val ready = withTimeout(30_000) { manager.rendererState.first { it is RendererState.Ready || it is RendererState.Failed } }
                check(ready is RendererState.Ready) { "renderer: $ready" }
                manager.setEmotion(AvatarEmotion.Happy, 0.6f)
                check(manager.playGesture(AvatarGesture.Wave)) { "gesture refused" }
                val wav = assets.open("samples/demo.wav").use { it.readBytes() }
                val visemes = VisemeParsers.parseJson(assets.open("samples/demo.visemes.json").bufferedReader().use { it.readText() }).events
                val outcome = withTimeout(30_000) { manager.speak(AvatarSpeechResult(AvatarAudioSource.Bytes(wav), visemes)).await() }
                check(outcome == SpeechOutcome.Completed) { "speech: $outcome" }
                val snap = manager.debugSnapshot()
                val frames = avatar.renderSurface?.framesRendered ?: 0
                val c = snap.lipClosures
                check(frames > 60) { "only $frames frames" }
                check(c.missed == 0 && c.measured == 8 && c.maxAbsDeltaMs <= 40) { "closures $c" }
                val msg = "CONSUMER_CHECK PASS model=${ready.model.name} clips=${ready.model.gestureClips.keys} frames=$frames closures=$c"
                Log.i(TAG, msg); label.text = msg
            } catch (e: Throwable) {
                Log.e(TAG, "CONSUMER_CHECK FAIL ${e.javaClass.name}: ${e.message}", e)
                label.text = "FAIL: ${e.message}"
            }
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private companion object { const val TAG = "ConsumerCheck" }
}
