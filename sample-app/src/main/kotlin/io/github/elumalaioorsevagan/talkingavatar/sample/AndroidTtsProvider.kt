package io.github.elumalaioorsevagan.talkingavatar.sample

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioProvider
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Sample [AvatarAudioProvider] using the device's built-in TextToSpeech engine. Android TTS gives
 * audio but **no viseme timings**, so the SDK uses amplitude lip sync (Mode B, approximate) for it.
 * A production app would call a cloud TTS that returns visemes (Azure, Polly, …) and pass them in
 * [AvatarSpeechResult.visemes] for Mode A.
 */
class AndroidTtsProvider(context: Context) : AvatarAudioProvider {
    private val appContext = context.applicationContext
    private val ready = CompletableDeferred<TextToSpeech>()
    private val pending = mutableMapOf<String, (Throwable?) -> Unit>()

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) ready.complete(tts) else ready.completeExceptionally(IllegalStateException("TextToSpeech init failed ($status)"))
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) { take(utteranceId)?.invoke(null) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) { take(utteranceId)?.invoke(IllegalStateException("TTS synthesis failed")) }
            override fun onError(utteranceId: String, errorCode: Int) {
                take(utteranceId)?.invoke(IllegalStateException("TTS synthesis failed ($errorCode)"))
            }
        })
    }

    private fun take(id: String) = synchronized(pending) { pending.remove(id) }

    override suspend fun generateSpeech(request: SpeechRequest): AvatarSpeechResult {
        val engine = ready.await()
        engine.language = request.locale ?: Locale.getDefault()
        val id = UUID.randomUUID().toString()
        val file = File(appContext.cacheDir, "tts-$id.wav")
        suspendCancellableCoroutine { cont ->
            synchronized(pending) {
                pending[id] = { error -> if (error == null) cont.resume(Unit) else cont.resumeWithException(error) }
            }
            cont.invokeOnCancellation { take(id); engine.stop() }
            val result = engine.synthesizeToFile(request.text, null, file, id)
            if (result != TextToSpeech.SUCCESS) take(id)?.invoke(IllegalStateException("synthesizeToFile rejected the request"))
        }
        file.deleteOnExit()
        return AvatarSpeechResult(audio = AvatarAudioSource.LocalFile(file))
    }

    fun shutdown() = tts.shutdown()
}
