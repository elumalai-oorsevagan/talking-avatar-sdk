package io.github.elumalaioorsevagan.talkingavatar.reactnative

import android.util.Base64
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.UiThreadUtil
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import io.github.elumalaioorsevagan.talkingavatar.AvatarConfig
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarEmotion
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.AvatarLogger
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarMargins
import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition
import io.github.elumalaioorsevagan.talkingavatar.AvatarSize
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.LipSyncTuning
import io.github.elumalaioorsevagan.talkingavatar.TalkingAvatar
import io.github.elumalaioorsevagan.talkingavatar.audio.AudioTrackPlaybackEngine
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import io.github.elumalaioorsevagan.talkingavatar.renderer.filament.FilamentRenderer
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioProvider
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarAudioSource
import io.github.elumalaioorsevagan.talkingavatar.speech.AvatarSpeechResult
import io.github.elumalaioorsevagan.talkingavatar.speech.EmotionCue
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeakOptions
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechHandle
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechOutcome
import io.github.elumalaioorsevagan.talkingavatar.speech.SpeechRequest
import io.github.elumalaioorsevagan.talkingavatar.speech.Viseme
import io.github.elumalaioorsevagan.talkingavatar.speech.VisemeEvent
import io.github.elumalaioorsevagan.talkingavatar.ui.AvatarViewStyle
import io.github.elumalaioorsevagan.talkingavatar.ui.attachTo
import io.github.elumalaioorsevagan.talkingavatar.ui.detachFrom
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bridges TalkingAvatarSDK to JavaScript (module name "TalkingAvatar"). Events go to JS as
 * "TalkingAvatarEvent" ({ type, ... }); text-to-speech requests for a JS provider go as
 * "TalkingAvatarSpeechRequest" and are answered with resolveSpeechRequest / rejectSpeechRequest.
 */
class TalkingAvatarModule(private val reactContext: ReactApplicationContext) : ReactContextBaseJavaModule(reactContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var manager: AvatarManager? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<AvatarSpeechResult>>()
    private val requestIds = AtomicInteger()
    private var providerTimeoutMs = 60_000L
    private var observers: List<Job> = emptyList()

    override fun getName(): String = NAME

    // ---- Lifecycle ----

    @ReactMethod
    fun initialize(options: ReadableMap, promise: Promise) = onMain(promise) {
        active = this
        TalkingAvatar.getOrNull()?.let { existing ->
            // Already initialized (for example after a JS reload): keep it, re-attach event delivery here.
            manager = existing
            observe(existing)
            promise.resolve(null)
            return@onMain
        }
        val model = options.str("model") ?: throw IllegalArgumentException("options.model (asset path of the .avatar.json descriptor) is required")
        providerTimeoutMs = options.long("providerTimeoutMs") ?: providerTimeoutMs
        val config = AvatarConfig(
            defaultSize = options.map("size")?.let(::size) ?: AvatarSize.Medium,
            expandedSize = options.map("expandedSize")?.let(::size) ?: AvatarSize.Expanded,
            defaultPosition = options.str("position")?.let(::position) ?: AvatarPosition.BottomEnd,
            margins = options.int("marginDp")?.let { AvatarMargins.all(it) } ?: AvatarMargins(),
            draggable = options.bool("draggable") ?: true,
            snapToEdges = options.bool("snapToEdges") ?: true,
            enableGestures = options.bool("enableGestures") ?: true,
            enableEmotions = options.bool("enableEmotions") ?: true,
            enableIdleMotion = options.bool("enableIdleMotion") ?: true,
            lipSyncTuning = LipSyncTuning(offsetMs = options.int("lipSyncOffsetMs") ?: 0),
            maxFrameRate = options.int("maxFrameRate") ?: 60,
            model = modelSource(model),
            appearance = options.map("appearance")?.let(::appearance) ?: AvatarAppearance.Default,
            rendererFactory = FilamentRenderer.Factory(maxFrameRate = options.int("maxFrameRate") ?: 60),
            playbackEngineFactory = AudioTrackPlaybackEngine.Factory(),
            audioProvider = if (options.bool("useJsAudioProvider") == true) JsAudioProvider else null,
            logger = if (options.bool("debugLogging") == true) AvatarLogger.Logcat else AvatarLogger.None,
        )
        val m = TalkingAvatar.initialize(reactContext.applicationContext, config)
        manager = m
        observe(m)
        promise.resolve(null)
    }

    @ReactMethod
    fun destroy(promise: Promise) = onMain(promise) {
        manager?.destroy()
        manager = null
        pending.values.forEach { it.cancel() }
        pending.clear()
        promise.resolve(null)
    }

    override fun invalidate() {
        if (active === this) active = null
        pending.values.forEach { it.cancel() }
        pending.clear()
        scope.cancel()
        super.invalidate()
    }

    // ---- View ----

    @ReactMethod
    fun show(options: ReadableMap?, promise: Promise) = onMain(promise) {
        val activity = reactContext.currentActivity ?: throw IllegalStateException("No current Activity")
        val style = if (options?.str("style") == "bubble") AvatarViewStyle.Bubble else AvatarViewStyle.Transparent
        requireManager().attachTo(activity, style)
        promise.resolve(null)
    }

    @ReactMethod
    fun hide(promise: Promise) = onMain(promise) {
        val activity = reactContext.currentActivity
        val content = activity?.findViewById<android.view.ViewGroup>(android.R.id.content)
        if (content != null) requireManager().detachFrom(content)
        promise.resolve(null)
    }

    @ReactMethod fun setSize(widthDp: Double, heightDp: Double, promise: Promise) = onMain(promise) { requireManager().setAvatarSize(widthDp.toInt(), heightDp.toInt()); promise.resolve(null) }
    @ReactMethod fun setPosition(corner: String, marginDp: Double, promise: Promise) = onMain(promise) {
        requireManager().setPosition(position(corner), if (marginDp >= 0) AvatarMargins.all(marginDp.toInt()) else null); promise.resolve(null)
    }
    @ReactMethod fun setDraggable(draggable: Boolean, promise: Promise) = onMain(promise) { requireManager().setDraggable(draggable); promise.resolve(null) }
    @ReactMethod fun expand(promise: Promise) = onMain(promise) { requireManager().expand(); promise.resolve(null) }
    @ReactMethod fun collapse(promise: Promise) = onMain(promise) { requireManager().collapse(); promise.resolve(null) }

    // ---- Avatar and appearance ----

    /** Switches avatar at runtime. Resolves with the new model's name once it's showing. */
    @ReactMethod
    fun setAvatar(model: String, appearance: ReadableMap?, promise: Promise) = onMain(promise) {
        val m = requireManager()
        val target = modelSource(model)
        val renderingYet = m.rendererState.value !is RendererState.Idle
        m.setAvatar(target, appearance?.let(::appearance) ?: AvatarAppearance.Default)
        if (!renderingYet) {
            promise.resolve(null) // nothing shown yet: the model loads when show() attaches the view
            return@onMain
        }
        scope.launch {
            val outcome = m.events.first { it is AvatarEvent.AvatarChanged || it is AvatarEvent.Error }
            when (outcome) {
                is AvatarEvent.AvatarChanged -> promise.resolve(outcome.model.name)
                is AvatarEvent.Error -> promise.reject(outcome.error.code(), outcome.error.message, outcome.error.cause)
                else -> Unit
            }
        }
    }

    @ReactMethod
    fun setAppearance(appearance: ReadableMap, promise: Promise) = onMain(promise) {
        requireManager().setAppearance(appearance(appearance)); promise.resolve(null)
    }

    /** What the loaded model can change: { colors: string[], shapes: string[], options: { group: string[] } }. */
    @ReactMethod
    fun getAppearanceSlots(promise: Promise) = onMain(promise) {
        val info = (requireManager().rendererState.value as? RendererState.Ready)?.model
        val slots = info?.appearance
        promise.resolve(Arguments.createMap().apply {
            putString("model", info?.name)
            putArray("colors", Arguments.fromList(slots?.colors?.keys?.sorted().orEmpty()))
            putArray("shapes", Arguments.fromList(slots?.shapes?.keys?.sorted().orEmpty()))
            putMap("options", Arguments.createMap().also { o ->
                slots?.options?.forEach { (g, opt) -> o.putArray(g, Arguments.fromList(opt.variants.keys.sorted())) }
            })
        })
    }

    // ---- Behaviour ----

    @ReactMethod fun setState(state: String, promise: Promise) = onMain(promise) { requireManager().setState(enumOf<AvatarState>(state)); promise.resolve(null) }
    @ReactMethod fun setEmotion(emotion: String, intensity: Double, promise: Promise) = onMain(promise) {
        requireManager().setEmotion(enumOf<AvatarEmotion>(emotion), intensity.toFloat()); promise.resolve(null)
    }
    @ReactMethod fun playGesture(gesture: String, priority: Double, promise: Promise) = onMain(promise) {
        val g = enumOf<AvatarGesture>(gesture)
        promise.resolve(requireManager().playGesture(g, if (priority < 0) g.defaultPriority else priority.toInt()))
    }
    @ReactMethod fun stopGesture(promise: Promise) = onMain(promise) { requireManager().stopGesture(); promise.resolve(null) }

    // ---- Speech ----

    /** Speaks [text] through the configured provider (a JS provider when useJsAudioProvider is set). */
    @ReactMethod
    fun speak(text: String, options: ReadableMap?, promise: Promise) = onMain(promise) {
        settle(requireManager().speak(text, speakOptions(options)), promise)
    }

    /** Plays audio the app already has, with optional visemes (precise lip sync) and timed emotions. */
    @ReactMethod
    fun speakAudio(speech: ReadableMap, options: ReadableMap?, promise: Promise) = onMain(promise) {
        settle(requireManager().speak(speechResult(speech), speakOptions(options)), promise)
    }

    @ReactMethod fun pauseSpeaking(promise: Promise) = onMain(promise) { requireManager().pauseSpeaking(); promise.resolve(null) }
    @ReactMethod fun resumeSpeaking(promise: Promise) = onMain(promise) { requireManager().resumeSpeaking(); promise.resolve(null) }
    @ReactMethod fun stopSpeaking(promise: Promise) = onMain(promise) { requireManager().stopSpeaking(); promise.resolve(null) }

    /** Answer to a "TalkingAvatarSpeechRequest" event. */
    @ReactMethod
    fun resolveSpeechRequest(requestId: String, speech: ReadableMap) {
        val deferred = pending.remove(requestId) ?: return
        try {
            deferred.complete(speechResult(speech))
        } catch (e: Exception) {
            deferred.completeExceptionally(e)
        }
    }

    @ReactMethod
    fun rejectSpeechRequest(requestId: String, message: String) {
        pending.remove(requestId)?.completeExceptionally(IllegalStateException(message))
    }

    // Required by NativeEventEmitter.
    @ReactMethod fun addListener(eventName: String) {}
    @ReactMethod fun removeListeners(count: Double) {}

    // ---- Internals ----

    /** Process-wide provider (the manager outlives JS reloads); it forwards to the current module. */
    private object JsAudioProvider : AvatarAudioProvider {
        override suspend fun generateSpeech(request: SpeechRequest): AvatarSpeechResult =
            (active ?: throw IllegalStateException("React Native module not active")).requestSpeech(request)
    }

    private suspend fun requestSpeech(request: SpeechRequest): AvatarSpeechResult {
        run {
            val id = "req-${requestIds.incrementAndGet()}"
            val deferred = CompletableDeferred<AvatarSpeechResult>()
            pending[id] = deferred
            emit(SPEECH_REQUEST_EVENT, Arguments.createMap().apply {
                putString("requestId", id)
                putString("text", request.text)
                request.emotion?.let { putString("emotion", it.name.lowercase(Locale.ROOT)) }
                request.locale?.let { putString("locale", it.toLanguageTag()) }
            })
            return try {
                withTimeout(providerTimeoutMs) { deferred.await() }
            } finally {
                pending.remove(id)
            }
        }
    }

    private fun observe(m: AvatarManager) {
        observers.forEach { it.cancel() }
        observers = listOf(scope.launch {
            m.events.collect { e ->
                val map = Arguments.createMap()
                when (e) {
                    is AvatarEvent.Initialized -> map.putString("type", "initialized")
                    is AvatarEvent.StateChanged -> { map.putString("type", "stateChanged"); map.putString("from", e.from.js()); map.putString("state", e.to.js()) }
                    is AvatarEvent.EmotionChanged -> { map.putString("type", "emotionChanged"); map.putString("emotion", e.emotion.emotion.js()); map.putDouble("intensity", e.emotion.intensity.toDouble()) }
                    is AvatarEvent.SpeakingStarted -> { map.putString("type", "speakingStarted"); map.putString("speechId", e.speechId) }
                    is AvatarEvent.SpeakingCompleted -> { map.putString("type", "speakingCompleted"); map.putString("speechId", e.speechId); map.putBoolean("interrupted", e.interrupted) }
                    is AvatarEvent.ListeningStarted -> map.putString("type", "listeningStarted")
                    is AvatarEvent.ListeningStopped -> map.putString("type", "listeningStopped")
                    is AvatarEvent.GestureStarted -> { map.putString("type", "gestureStarted"); map.putString("gesture", e.gesture.js()) }
                    is AvatarEvent.GestureEnded -> { map.putString("type", "gestureEnded"); map.putString("gesture", e.gesture.js()); map.putBoolean("interrupted", e.interrupted) }
                    is AvatarEvent.Clicked -> map.putString("type", "clicked")
                    is AvatarEvent.ExpandedChanged -> { map.putString("type", "expandedChanged"); map.putBoolean("expanded", e.expanded) }
                    is AvatarEvent.Error -> { map.putString("type", "error"); putError(map, e.error) }
                    is AvatarEvent.AvatarChanged -> { map.putString("type", "avatarChanged"); map.putString("model", e.model.name) }
                }
                emit(EVENT, map)
            }
        }, scope.launch {
            m.rendererState.collect { s ->
                val map = Arguments.createMap().apply { putString("type", "rendererState") }
                when (s) {
                    is RendererState.Idle -> map.putString("state", "idle")
                    is RendererState.Loading -> map.putString("state", "loading")
                    is RendererState.Ready -> {
                        map.putString("state", "ready")
                        map.putString("model", s.model.name)
                        map.putArray("gestureClips", Arguments.fromList(s.model.gestureClips.keys.map { it.js() }))
                    }
                    is RendererState.Failed -> { map.putString("state", "failed"); putError(map, s.error) }
                }
                emit(EVENT, map)
            }
        })
    }

    private fun settle(handle: SpeechHandle, promise: Promise) {
        scope.launch {
            when (val outcome = handle.await()) {
                SpeechOutcome.Completed -> promise.resolve("completed")
                SpeechOutcome.Interrupted -> promise.resolve("interrupted")
                is SpeechOutcome.Failed -> promise.reject(outcome.error.code(), outcome.error.message, outcome.error.cause)
            }
        }
    }

    private fun speechResult(speech: ReadableMap): AvatarSpeechResult {
        val audio = speech.map("audio") ?: throw IllegalArgumentException("speech.audio is required")
        val source = when {
            audio.str("uri") != null -> {
                val uri = audio.str("uri")!!
                if (uri.startsWith("file://")) AvatarAudioSource.LocalFile(File(uri.removePrefix("file://")))
                else AvatarAudioSource.Url(uri, audio.map("headers")?.toHashMap()?.mapValues { it.value.toString() } ?: emptyMap())
            }
            audio.str("path") != null -> AvatarAudioSource.LocalFile(File(audio.str("path")!!))
            audio.str("base64") != null -> AvatarAudioSource.Bytes(Base64.decode(audio.str("base64"), Base64.DEFAULT))
            else -> throw IllegalArgumentException("speech.audio needs uri, path or base64")
        }
        val visemes = speech.array("visemes")?.let { arr ->
            List(arr.size()) { i ->
                val v = arr.getMap(i) ?: throw IllegalArgumentException("visemes[$i] must be an object")
                VisemeEvent(
                    timeMs = v.long("timeMs") ?: throw IllegalArgumentException("visemes[$i].timeMs is required"),
                    viseme = Viseme.fromName(v.str("viseme") ?: "SIL") ?: Viseme.SIL,
                    weight = (v.double("weight") ?: 1.0).toFloat(),
                )
            }
        }
        val emotions = speech.array("emotions")?.let { arr ->
            List(arr.size()) { i ->
                val c = arr.getMap(i) ?: throw IllegalArgumentException("emotions[$i] must be an object")
                EmotionCue(c.long("timeMs") ?: 0L, enumOf(c.str("emotion") ?: "neutral"), (c.double("intensity") ?: 1.0).toFloat())
            }
        }
        return AvatarSpeechResult(audio = source, visemes = visemes, emotions = emotions)
    }

    private fun modelSource(model: String): AvatarModelSource =
        if (model.startsWith("/")) AvatarModelSource.LocalFile(File(model)) else AvatarModelSource.Asset(model)

    /** JS appearance → SDK. Colours are "#RRGGBB" / "#AARRGGBB" strings or ARGB numbers. */
    private fun appearance(map: ReadableMap): AvatarAppearance {
        fun color(v: com.facebook.react.bridge.Dynamic?): Int? = when {
            v == null || v.isNull -> null
            v.type == com.facebook.react.bridge.ReadableType.String -> android.graphics.Color.parseColor(v.asString())
            else -> v.asDouble().toLong().toInt()
        }
        fun dyn(k: String) = if (map.hasKey(k)) map.getDynamic(k) else null
        val colors = map.map("colors")?.let { c ->
            val it = c.keySetIterator(); val out = HashMap<String, Int>()
            while (it.hasNextKey()) { val k = it.nextKey(); color(c.getDynamic(k))?.let { v -> out[k] = v } }
            out
        }.orEmpty()
        val shapes = map.map("shapes")?.toHashMap()?.mapValues { (it.value as Number).toFloat() }.orEmpty()
        val options = map.map("options")?.toHashMap()?.mapValues { it.value.toString() }.orEmpty()
        return AvatarAppearance(
            skinColor = color(dyn("skinColor")), hairColor = color(dyn("hairColor")),
            eyeColor = color(dyn("eyeColor")), outfitColor = color(dyn("outfitColor")),
            colors = colors, shapes = shapes, options = options,
        )
    }

    private fun speakOptions(options: ReadableMap?) = SpeakOptions(
        interrupt = options?.bool("interrupt") ?: true,
        emotion = options?.str("emotion")?.let { enumOf<AvatarEmotion>(it) },
    )

    private fun size(map: ReadableMap) = AvatarSize(map.int("widthDp") ?: 96, map.int("heightDp") ?: map.int("widthDp") ?: 96)

    private fun position(corner: String): AvatarPosition = when (corner.lowercase(Locale.ROOT)) {
        "topstart", "top-start", "top-left" -> AvatarPosition.TopStart
        "topend", "top-end", "top-right" -> AvatarPosition.TopEnd
        "bottomstart", "bottom-start", "bottom-left" -> AvatarPosition.BottomStart
        "bottomend", "bottom-end", "bottom-right" -> AvatarPosition.BottomEnd
        else -> throw IllegalArgumentException("Unknown position '$corner'")
    }

    private fun requireManager(): AvatarManager =
        manager?.takeUnless { it.isDestroyed } ?: throw IllegalStateException("Call TalkingAvatar.initialize() first")

    private fun emit(event: String, map: WritableMap) {
        if (!reactContext.hasActiveReactInstance()) return
        reactContext.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java).emit(event, map)
    }

    private fun putError(map: WritableMap, error: AvatarError) {
        map.putString("code", error.code())
        map.putString("message", error.message)
    }

    /** Runs [block] on the main thread; any exception rejects [promise]. */
    /** Runs [block] on the main thread; any exception rejects [promise]. Returns Unit: async @ReactMethods must be void. */
    private fun onMain(promise: Promise, block: () -> Unit) {
        UiThreadUtil.runOnUiThread {
            try {
                block()
            } catch (e: Exception) {
                promise.reject("E_TALKING_AVATAR", e.message, e)
            }
        }
    }

    companion object {
        const val NAME = "TalkingAvatar"
        @Volatile private var active: TalkingAvatarModule? = null
        private const val EVENT = "TalkingAvatarEvent"
        private const val SPEECH_REQUEST_EVENT = "TalkingAvatarSpeechRequest"

        private fun Enum<*>.js(): String = name.replaceFirstChar { it.lowercase(Locale.ROOT) }
        private fun AvatarError.code(): String = "E_" + this::class.java.simpleName.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase(Locale.ROOT)

        private inline fun <reified T : Enum<T>> enumOf(name: String): T =
            enumValues<T>().firstOrNull { it.name.equals(name.replace("-", "").replace("_", ""), ignoreCase = true) }
                ?: throw IllegalArgumentException("Unknown ${T::class.java.simpleName} '$name'")

        private fun ReadableMap.str(k: String) = if (hasKey(k) && !isNull(k)) getString(k) else null
        private fun ReadableMap.bool(k: String) = if (hasKey(k) && !isNull(k)) getBoolean(k) else null
        private fun ReadableMap.double(k: String) = if (hasKey(k) && !isNull(k)) getDouble(k) else null
        private fun ReadableMap.int(k: String) = double(k)?.toInt()
        private fun ReadableMap.long(k: String) = double(k)?.toLong()
        private fun ReadableMap.map(k: String) = if (hasKey(k) && !isNull(k)) getMap(k) else null
        private fun ReadableMap.array(k: String): ReadableArray? = if (hasKey(k) && !isNull(k)) getArray(k) else null
    }
}
