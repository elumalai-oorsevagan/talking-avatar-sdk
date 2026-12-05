package io.github.elumalaioorsevagan.talkingavatar.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/** What the engine should do when another app or the system takes the audio output. */
internal interface AudioInterruptionListener {
    fun onPauseRequested()
    fun onResumeAllowed()
    fun onDuck(ducked: Boolean)
    fun onFocusLost()
    fun onBecomingNoisy()
}

/**
 * Transient audio focus for one utterance (`GAIN_TRANSIENT_MAY_DUCK`) plus the
 * "audio becoming noisy" broadcast (headphones unplugged). Callbacks arrive on the main thread.
 */
internal class AudioFocusController(
    context: Context,
    private val attributes: AudioAttributes,
    private val listener: AudioInterruptionListener,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var request: AudioFocusRequest? = null
    private var held = false
    private var noisyRegistered = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> { listener.onDuck(false); listener.onResumeAllowed() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> listener.onDuck(true)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> listener.onPauseRequested()
            AudioManager.AUDIOFOCUS_LOSS -> listener.onFocusLost()
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) listener.onBecomingNoisy()
        }
    }

    /** @return true if playback may start. */
    fun acquire(): Boolean {
        if (!held) {
            val granted = if (Build.VERSION.SDK_INT >= 26) {
                val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(focusListener, mainHandler)
                    .setWillPauseWhenDucked(false)
                    .build()
                request = r
                audioManager.requestAudioFocus(r)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
            held = granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        if (held && !noisyRegistered) {
            ContextCompat.registerReceiver(
                appContext, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyRegistered = true
        }
        return held
    }

    fun release() {
        if (noisyRegistered) {
            try { appContext.unregisterReceiver(noisyReceiver) } catch (_: IllegalArgumentException) {}
            noisyRegistered = false
        }
        if (!held) return
        held = false
        if (Build.VERSION.SDK_INT >= 26) {
            request?.let { audioManager.abandonAudioFocusRequest(it) }
            request = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }
}
