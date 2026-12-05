# Integrating TalkingAvatarSDK

This guide covers adding the SDK to a host app. Version: **0.1.0**. Releases are published to a public Maven
repository on GitHub Pages (and to GitHub Packages); see `RELEASE.md`. For React Native, see
`react-native/README.md`.

> **What you get today:** a floating avatar view, an on-device Filament renderer, an AudioTrack playback
> engine, lip sync (visemes or amplitude), states, emotions and gestures.
> **What you must bring:** an avatar model (GLB + descriptor; **no product model ships**,
> `AvatarModelSource.Default` throws), and a TTS provider if you want `speak(text)`.
> There's no cloud TTS provider and no photoreal stream client in the SDK.

## 1. Requirements

| | |
|---|---|
| minSdk | 24 |
| Host compileSdk | **36 or higher, required**: the AARs declare `minCompileSdk=36`, and AGP refuses lower |
| Build toolchain | JDK 17; built and verified with AGP 9.3.1 / Gradle 9.5 / Kotlin 2.2 |
| GPU | OpenGL ES 3.0, checked at runtime. There's no `<uses-feature>`, so Play doesn't filter devices. On a device without GLES 3 the renderer state becomes `Failed(UnsupportedDevice)`. |
| Permissions | **None requested by the SDK.** If you play `AvatarAudioSource.Url`, your app needs `INTERNET`. No `RECORD_AUDIO` (speech-to-text is the host's job), no `SYSTEM_ALERT_WINDOW` (the avatar is an in-app view). |
| ABIs | Whatever Filament ships: arm64-v8a, armeabi-v7a, x86, x86_64. |

## 2. Add the dependency

In the host `settings.gradle.kts`, add the SDK repository:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()   // Filament and kotlinx-coroutines come from here
        maven("https://elumalai-oorsevagan.github.io/talking-avatar-sdk/maven")
    }
}
```

To use a local build instead, run `./gradlew publishAllPublicationsToLocalRepository` in this project and
point a `maven { url = uri("/path/to/TalkingAvatarSDK/build/repo") }` entry at it.

**Option A: everything (recommended).** The `talkingavatar` umbrella brings core, UI, audio and the
Filament renderer. The BOM keeps their versions aligned:

```kotlin
dependencies {
    implementation(platform("io.github.elumalai-oorsevagan:talkingavatar-bom:0.1.0"))
    implementation("io.github.elumalai-oorsevagan:talkingavatar")
}
```

**Option B: pick modules.** For example, bring your own renderer or audio engine through the SPIs:

```kotlin
dependencies {
    implementation(platform("io.github.elumalai-oorsevagan:talkingavatar-bom:0.1.0"))
    implementation("io.github.elumalai-oorsevagan:avatar-core")               // API, state machine, lip sync, animation
    implementation("io.github.elumalai-oorsevagan:avatar-ui")                 // FloatingAvatarView, attachTo()
    implementation("io.github.elumalai-oorsevagan:avatar-audio")              // AudioTrackPlaybackEngine
    implementation("io.github.elumalai-oorsevagan:avatar-renderer-filament")  // FilamentRenderer (pulls Filament 1.75.1)
}
```

Kotlin package: `io.github.elumalaioorsevagan.talkingavatar` (subpackages `speech`, `render`, `ui`, `spi`, …).

## 3. Add an avatar model

Put a GLB and its descriptor in your assets, for example `assets/avatars/me/me.glb` and
`assets/avatars/me/me.avatar.json`. The descriptor format and the rules a model must follow are in
`MODEL_AUTHORING.md`. To try the pipeline without a model, copy the project's test head from
`sample-app/src/main/assets/avatars/testhead/` (a procedural stand-in, not a product avatar).

You can also load a model downloaded at runtime: `AvatarModelSource.LocalFile(File(...))` pointing at the
descriptor. The GLB path in it is resolved next to the descriptor.

## 4. Initialize once

`TalkingAvatar.initialize` creates the single, process-scoped `AvatarManager`. Call it in
`Application.onCreate`:

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TalkingAvatar.initialize(this, AvatarConfig(
            model = AvatarModelSource.Asset("avatars/me/me.avatar.json"),
            rendererFactory = FilamentRenderer.Factory(),
            playbackEngineFactory = AudioTrackPlaybackEngine.Factory(),
            audioProvider = MyTtsProvider(),          // optional; needed only for speak(text)
            logger = if (BuildConfig.DEBUG) AvatarLogger.Logcat else AvatarLogger.None,
        ))
    }
}
```

Later, `TalkingAvatar.getOrNull()` returns the manager (null before init or after `destroy()`).
Calling `initialize` again returns the existing manager.

## 5. Show the avatar

```kotlin
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        val manager = TalkingAvatar.getOrNull() ?: return
        val view = manager.attachTo(this)            // floats over the activity's content
        view.onAvatarClick = { manager.toggleExpanded() }
    }
}
```

- `attachTo(activity)` adds the view to the activity's content root; `attachTo(container)` to any
  `ViewGroup`; `createAvatarView(context)` gives you the view to place yourself.
- The view follows the activity lifecycle: it stops rendering when stopped or invisible, and detaches
  with the activity. You don't need to call anything in `onDestroy`.
- The same manager (state, speech, emotion) carries across activities. Attach in each one.
- Style: `AvatarViewStyle.Transparent` (default, no background) or `AvatarViewStyle.Bubble`, or your own
  `AvatarViewStyle(shape, backgroundColor, border…, indicator)`.

Layout control (all `@MainThread`):

```kotlin
manager.setAvatarSize(AvatarSize.Large)            // or setAvatarSize(96, 96); clamped to MIN_DP..MAX_DP
manager.setPosition(AvatarPosition.BottomStart, AvatarMargins.all(24))
manager.setDraggable(true)
manager.expand(); manager.collapse()
```

## 6. Make it speak

There are three entry points. Each returns a `SpeechHandle` immediately (non-blocking):

```kotlin
// a) Text, through your AvatarAudioProvider
val handle = manager.speak("Your order has shipped.")

// b) Audio you already have, with optional visemes (Mode A lip sync)
manager.speak(AvatarAudioSource.Url("https://…/reply.mp3"), visemes = visemeEvents)
manager.speak(AvatarAudioSource.Bytes(wavBytes))   // no visemes → amplitude lip sync (Mode B)

// c) A full result: audio + visemes + timed emotion cues
manager.speak(AvatarSpeechResult(audio, visemes = visemes, emotions = listOf(EmotionCue(800, AvatarEmotion.Happy))))

lifecycleScope.launch {
    when (val outcome = handle.await()) {
        SpeechOutcome.Completed -> …
        SpeechOutcome.Interrupted -> …
        is SpeechOutcome.Failed -> log(outcome.error)
    }
}
```

`SpeakOptions(interrupt = true)` (default) stops the current utterance. Use `pauseSpeaking()`,
`resumeSpeaking()` and `stopSpeaking()` for control.

**Lip sync quality.** With viseme timings (Mode A), P/B/M closures were measured within 40 ms of the audio
clock on a Pixel 7 (`PHASE_8_REPORT.md`). Without them (Mode B), the mouth follows loudness: it moves in
time but doesn't form specific phonemes. `LipSyncTuning.offsetMs` shifts lip sync against audio if your
output path has extra latency.

### Writing a TTS provider

```kotlin
class MyTtsProvider(private val api: MyTtsApi) : AvatarAudioProvider {
    override suspend fun generateSpeech(request: SpeechRequest): AvatarSpeechResult {
        val r = api.synthesize(request.text, request.locale)          // your backend
        return AvatarSpeechResult(
            audio = AvatarAudioSource.Bytes(r.audio),
            visemes = VisemeParsers.fromAzure(r.visemes).events,      // or fromPollySpeechMarks / parseJson
        )
    }
}
```

`generateSpeech` runs on a coroutine; throwing makes the speech fail with `AvatarError.ProviderFailed`.
Audio formats: WAV, MP3, AAC/M4A, Ogg/Opus (anything `MediaCodec` decodes), or raw PCM through
`AvatarAudioSource.PcmStream`. A streamed viseme `Flow` is supported through
`AvatarSpeechResult.visemeStream`.

## 7. States, emotions, gestures

```kotlin
manager.setState(AvatarState.Listening)            // Idle, Listening, Thinking, Speaking, Happy, Confused, Error, Stopped
manager.setEmotion(AvatarEmotion.Happy, intensity = 0.6f)
manager.playGesture(AvatarGesture.Nod)             // false if a higher-priority gesture is running
```

`Speaking` is driven by speech; you normally set Listening and Thinking around your own speech-to-text
and backend calls. Reactions (Happy, Confused, Error) return to the base state after `reactionHoldMs` /
`errorHoldMs`.

## 7a. Change the avatar and its look

Switch models at runtime: the current avatar keeps rendering until the new one has loaded. If the new one
fails, the current one stays and an `AvatarEvent.Error` arrives. On success you get
`AvatarEvent.AvatarChanged(modelInfo)`.

```kotlin
manager.setAvatar(AvatarModelSource.Asset("avatars/alex/alex.avatar.json"))
manager.setAvatar(AvatarPreset("alex-red", "Alex (red hair)", alexModel,
    AvatarAppearance(hairColor = 0xFFB0442A.toInt())))      // a model and a look in one call
```

Change the look immediately, without reloading:

```kotlin
manager.setAppearance(AvatarAppearance(
    skinColor = 0xFFC68642.toInt(),
    hairColor = 0xFF2B1B10.toInt(),
    eyeColor = 0xFF3A7D44.toInt(),
    outfitColor = 0xFF1E3A5F.toInt(),
    colors = mapOf("lips" to 0xFFB5534F.toInt()),          // any slot the descriptor declares
    shapes = mapOf("faceWidth" to 0.4f),                     // 0..1 sliders
    options = mapOf("hairStyle" to "bun"),                   // variant groups
))
manager.setAppearance(AvatarAppearance.Default)              // back to the model as authored
```

- **What a model supports:** the descriptor's `"appearance"` section declares it (`MODEL_AUTHORING.md`).
  Once the model is loaded, `(manager.rendererState.value as? RendererState.Ready)?.model?.appearance`
  lists the slots.
- **Unknown parameters:** ignored and logged.
- **Current values:** `manager.avatarModel` and `manager.appearance` are `StateFlow`s holding them.
- **Startup look:** set `AvatarConfig.appearance`.

## 8. Observe

```kotlin
lifecycleScope.launch { manager.state.collect { … } }
lifecycleScope.launch { manager.events.collect { e -> if (e is AvatarEvent.Error) report(e.error) } }
// or Java-friendly:
manager.addListener(object : AvatarEventListener { override fun onAvatarClicked() { … } })
```

Errors don't throw from control methods. They arrive as `AvatarEvent.Error` / `onError` (and as
`SpeechOutcome.Failed`), typed by `AvatarError` subclass.

## 9. Configuration reference

All fields of `AvatarConfig` have defaults:

| Field | Default | Meaning |
|---|---|---|
| `defaultSize` / `expandedSize` | Medium / Expanded | Collapsed and expanded size in dp |
| `defaultPosition`, `margins` | BottomEnd, 16 dp | Initial corner and margins |
| `draggable`, `snapToEdges` | true, true | Drag and snap to the nearest side |
| `enableLipSync`, `lipSyncMode` | true, Auto | Auto = visemes when given, else amplitude |
| `lipSyncTuning` | offset 0, −45 dB, ×1 | Offset, silence gate and amplitude sensitivity |
| `enableGestures`, `enableEmotions`, `enableIdleMotion` | true | Feature switches |
| `respectReducedMotion` | true | Reduces idle motion when the system animation scale is 0 |
| `backgroundBehavior` | PauseSpeech | What speech does when the app goes to the background |
| `reactionHoldMs`, `errorHoldMs` | 2000, 1500 | How long reaction states hold |
| `maxFrameRate`, `renderScale` | 60, 1.0 | Render cap and resolution scale |
| `audioProvider` | null | Your TTS (`speak(text)` fails without it) |
| `playbackEngineFactory` | null | `AudioTrackPlaybackEngine.Factory()`; speech fails without an engine |
| `model` | Default | **Set this**: Default throws, no model is bundled |
| `appearance` | Default | Initial colours, shapes and options (`setAppearance` changes them later) |
| `rendererFactory` | null | `FilamentRenderer.Factory()`; without one, the view shows no avatar |
| `streamProvider`, `streamPolicy` | null | Photoreal stream plumbing; **no stream client ships** |
| `logger` | None | `AvatarLogger.Logcat` or your own |

## 10. R8 / ProGuard

Nothing to add. The SDK modules need no keep rules, and Filament/gltfio ship their own consumer rules for
their JNI classes. This was verified with an R8-minified release app (`tools/consumer-check`, see
`RELEASE.md`): it rendered, played speech and measured lip closures with full minification and resource
shrinking.

## 11. Size

Measured on the minified consumer-check APK (universal, all ABIs): **24.3 MB**. Of that, native
libraries are 23.6 MB. Per ABI, arm64 is about 6 MB (filament-jni 3.15 MB + gltfio-jni 2.84 MB). The SDK's
own code after R8 is part of a 410 KB `classes.dex`. With Android App Bundles, a device downloads one ABI,
so expect roughly **6–7 MB** added per install, plus your model.

## 12. Lifecycle and threading

- Control methods are `@MainThread`. Flows can be collected anywhere.
- `manager.destroy()` releases the renderer, the audio engine and the views. After that,
  `TalkingAvatar.getOrNull()` is null and `initialize` can create a new manager. Most apps never call it.
- Rendering runs only while a view is attached, visible and started. Audio follows `backgroundBehavior`.

## 13. Debug hooks

Opt in with `@OptIn(AvatarDebugApi::class)`. These may change without a major version:
`manager.debugSnapshot()` (state, speech clock, current viseme, measured lip-closure timing) and
`view.renderSurface?.stats` (fps, frame cost, render size, framing, throttle). The sample app's
`DebugPanel.kt` shows how to display them.
