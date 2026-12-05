# TalkingAvatarSDK — Low-Level Design (LLD)

Status: **Approved Phase 1 design.** Phase 2 changed some signatures; see `PHASE_2_REPORT.md` → "Changes from the LLD". Phase 4 added the renderer/stream SPI (`render/`), the hybrid controller and the Filament adaptive throttle; see `PHASE_4_REPORT.md`. Phase 5 implemented §3 as `internal/anim` with a simplified contract: channels add onto a flat `AvatarPose` (angles, not quaternions; no clip layers yet) and `AvatarPose.chestPitch` was added; see `PHASE_5_REPORT.md`. Phase 6 implemented §4–5: lip sync lives in `avatar-core/internal/lipsync` (not in `avatar-audio`), the engine is `AudioTrackPlaybackEngine` (decoder, clock, envelope and focus as separate internal classes; no `PcmRingBuffer`: non-blocking AudioTrack writes instead), and the SPI gained `levelAt`; see `PHASE_6_REPORT.md`. Phase 7 implemented the emotion and gesture parts of §3.3 as `EmotionChannel` and `GestureChannel` in `internal/anim`: emotions add a face and head carriage and scale the state face down to 50 %; gestures are procedural head/face plus an optional glTF clip that the pose requests (`AvatarPose.clipGesture`/`clipTimeSec`) and the renderer plays. Clips are named in the descriptor (`clips`), and the clip length replaces the nominal gesture duration. No clip cross-fade or additive layering (single clip, snap back to rest); see `PHASE_7_REPORT.md`. Phase 8 added the debug hooks of §10: `AvatarManager.debugSnapshot()` / `AvatarDebugSnapshot` (with `LipClosureStats`, measured on rendered frames by an internal `ClosureMonitor`) and `AvatarRenderSurface.stats` / `RenderStats` (default null for other renderers), all `@AvatarDebugApi`; see `PHASE_8_REPORT.md`. Phase 9 (§ distribution) added the `talkingavatar` umbrella and `talkingavatar-bom`, local Maven publishing and a source-level API snapshot (`gradle/api-snapshot.gradle.kts`, not the binary validator); see `PHASE_9_REPORT.md` and `RELEASE.md`. Package root: `io.github.elumalaioorsevagan.talkingavatar` (placeholder).

---

## 1. Public API (`avatar-core`)

### 1.1 Entry point

```kotlin
public object TalkingAvatar {
    /** Idempotent per config; returns the process-wide manager. Keeps only applicationContext. */
    public fun initialize(context: Context, config: AvatarConfig = AvatarConfig()): AvatarManager
    public val isInitialized: Boolean
}
```

Renderer, model and audio implementations are **injected** through the config (service-locator-free,
so they can be tested and swapped):

```kotlin
public data class AvatarConfig(
    val defaultSize: AvatarSize = AvatarSize.Medium,          // dp
    val defaultPosition: AvatarPosition = AvatarPosition.BottomEnd,
    val margins: AvatarMargins = AvatarMargins(16, 16, 16, 16), // dp
    val draggable: Boolean = true,
    val snapToEdges: Boolean = true,
    val enableLipSync: Boolean = true,
    val lipSyncMode: LipSyncMode = LipSyncMode.Auto,          // Auto = visemes if present else amplitude
    val enableGestures: Boolean = true,
    val enableEmotions: Boolean = true,
    val enableIdleMotion: Boolean = true,
    val backgroundBehavior: BackgroundBehavior = BackgroundBehavior.PauseSpeech,
    val maxFrameRate: Int = 60,
    val renderScale: Float = 1.0f,                             // ≤1 reduces GPU cost
    val model: AvatarModelSource = AvatarModelSource.Default,
    val rendererFactory: AvatarRendererFactory? = null,        // null → auto-discover Filament module
    val audioProvider: AvatarAudioProvider? = null,
    val logger: AvatarLogger = AvatarLogger.None,
)
```

### 1.2 Value types

```kotlin
public data class AvatarSize(val widthDp: Int, val heightDp: Int) {
    public companion object {
        public val Small: AvatarSize = AvatarSize(56, 56)
        public val Medium: AvatarSize = AvatarSize(80, 80)
        public val Large: AvatarSize = AvatarSize(120, 120)
        public val Expanded: AvatarSize = AvatarSize(220, 220)
    }
}
public enum class AvatarPosition { TopStart, TopEnd, BottomStart, BottomEnd, Custom }
// Start/End respect RTL. TOP_LEFT etc. are offered as aliases in docs.

public enum class AvatarState { Idle, Listening, Thinking, Speaking, Happy, Confused, Error, Stopped }
public enum class AvatarEmotion { Neutral, Happy, Sad, Surprised, Confused, Concerned, Excited }
public enum class AvatarGesture(public val defaultPriority: Int) {
    Greeting(50), Wave(50), Nod(30), HeadShake(30), Point(40), Shrug(40), ThumbsUp(40), Explain(20)
}
public enum class LipSyncMode { Auto, Viseme, Amplitude, Off }
```

### 1.3 AvatarManager

```kotlin
public interface AvatarManager {
    public val state: StateFlow<AvatarState>
    public val emotion: StateFlow<AvatarEmotion>
    public val playback: StateFlow<PlaybackStatus>   // Idle | Buffering | Playing(posMs, durMs?) | Paused | Error
    public val events: SharedFlow<AvatarEvent>

    public fun createAvatarView(activityContext: Context): FloatingAvatarView
    /** Convenience: adds a view to android.R.id.content of the activity at the configured corner. */
    public fun attachTo(activity: Activity): FloatingAvatarView

    public fun setAvatarSize(widthDp: Int, heightDp: Int, animate: Boolean = true)
    public fun setAvatarSize(size: AvatarSize, animate: Boolean = true)
    public fun setPosition(position: AvatarPosition, margins: AvatarMargins? = null)
    public fun expand(); public fun collapse(); public fun toggleExpanded()

    public fun setState(state: AvatarState)
    public fun setEmotion(emotion: AvatarEmotion, intensity: Float = 1f)
    public fun playGesture(gesture: AvatarGesture, priority: Int = gesture.defaultPriority): Boolean

    /** Uses the configured AvatarAudioProvider. */
    public fun speak(text: String, options: SpeakOptions = SpeakOptions()): SpeechHandle
    /** Host-supplied audio. */
    public fun speak(audio: AvatarAudioSource, visemes: List<VisemeEvent>? = null,
                     options: SpeakOptions = SpeakOptions()): SpeechHandle
    public fun pauseSpeaking(); public fun resumeSpeaking(); public fun stopSpeaking()

    public fun addListener(listener: AvatarEventListener); public fun removeListener(listener: AvatarEventListener)
    public fun destroy()
}

public interface SpeechHandle { public val id: String; public suspend fun await(): SpeechOutcome; public fun cancel() }
public data class SpeakOptions(val interrupt: Boolean = true, val emotion: AvatarEmotion? = null, val queue: Boolean = false)
```

### 1.4 Events

```kotlin
public sealed interface AvatarEvent {
    public data object Initialized : AvatarEvent
    public data class StateChanged(val from: AvatarState, val to: AvatarState) : AvatarEvent
    public data class SpeakingStarted(val speechId: String) : AvatarEvent
    public data class SpeakingCompleted(val speechId: String, val interrupted: Boolean) : AvatarEvent
    public data object ListeningStarted : AvatarEvent
    public data object ListeningStopped : AvatarEvent
    public data object Clicked : AvatarEvent
    public data class Expanded(val expanded: Boolean) : AvatarEvent
    public data class Error(val error: AvatarError) : AvatarEvent
}

/** Java-friendly listener; every method has a default no-op. Called on the main thread. */
public interface AvatarEventListener {
    public fun onAvatarInitialized() {}
    public fun onStateChanged(state: AvatarState) {}
    public fun onSpeakingStarted() {}
    public fun onSpeakingCompleted() {}
    public fun onListeningStarted() {}
    public fun onListeningStopped() {}
    public fun onAvatarClicked() {}
    public fun onError(error: AvatarError) {}
}

public sealed class AvatarError(public val message: String, public val cause: Throwable? = null) {
    public class RendererInitFailed(...) ; public class UnsupportedDevice(...)
    public class ModelNotFound(...) ; public class ModelInvalid(...)
    public class AudioDecodeFailed(...) ; public class AudioPlaybackFailed(...)
    public class AudioFocusLost(...) ; public class ProviderFailed(...)
    public class NetworkError(...) ; public class InvalidVisemeData(...)
}
```

## 2. State machine

```
            setState(Listening)            provider/audio prepared
   ┌────► IDLE ◄──────────────┐  ┌────────► SPEAKING ──── completed ───┐
   │       │ ▲                │  │             │ pause/resume          │
   │       ▼ │ timeout/done   │  │             ▼                       │
   │   LISTENING ──► THINKING ┴──┘           (paused flag)             │
   │                     │ error                                       │
   │                     ▼                                             │
   │                   ERROR ── auto after errorHoldMs ──► IDLE ◄──────┘
   │ HAPPY / CONFUSED: "reaction" states, hold for N ms then return to previous base state
   └── STOPPED: transient → stops audio, mouth → SIL, then IDLE
```

- **Base states**: Idle, Listening, Thinking, Speaking. **Reaction states**: Happy, Confused, Error
  (timed overlays that return to the base state). **Stopped** is transient.
- Transitions are blended over `transitionMs` (default 250 ms) by crossfading each controller's targets.
- Illegal transitions (for example setState(Speaking) with no audio) are ignored, logged, and reported
  as a warning in debug builds.
- The state machine is pure Kotlin, so it's unit-testable without Android.

## 3. Animation pipeline

### 3.1 Canonical rig vocabulary (engine-agnostic)

- **Blendshapes**: ARKit-52 names are the canonical set (`jawOpen`, `mouthClose`, `mouthFunnel`,
  `mouthPucker`, `mouthSmileLeft`, `eyeBlinkLeft`, `browInnerUp`, …), **plus** optional direct
  viseme shapes (`viseme_PP`, `viseme_FF`, … the Oculus 15 naming) if the model has them.
- **Joints**: `head`, `neck`, `spine`, `chest`, `leftEye`, `rightEye`, `leftUpperArm`, … (humanoid naming).
- `AvatarModelDescriptor` (JSON next to the GLB) maps canonical → actual model names, plus camera
  framing presets and the list of clip names:

```json
{
  "model": "avatar_default.glb",
  "blendshapes": { "jawOpen": "Mouth_Open", "eyeBlinkLeft": "Eye_Blink_L" },
  "visemeMode": "arkit",            // "arkit" (compose from ARKit shapes) | "oculus" (direct viseme shapes)
  "joints": { "head": "mixamorig:Head", "neck": "mixamorig:Neck" },
  "clips": { "idle": "Idle_Breathe", "wave": "Gesture_Wave" },
  "framing": { "small": { "target": "head", "distance": 0.55 }, "expanded": { "target": "chest", "distance": 1.4 } }
}
```

### 3.2 AvatarPose (per frame, preallocated, reused)

```kotlin
internal class AvatarPose(capacity: Int) {
    val morphWeights: FloatArray          // indexed by canonical blendshape id
    val jointRotations: Array<Quat>       // additive local rotations on top of the bind/clip pose
    val clipWeights: FloatArray           // active clip layers
    val clipTimes: FloatArray
}
```

### 3.3 Controller contract & mixing

```kotlin
internal interface AnimationChannel {
    val region: Region                 // MOUTH, EYES, BROWS, FACE, HEAD, BODY, ARMS
    val priority: Int
    fun update(frameTimeNanos: Long, dtSec: Float, ctx: AnimationContext)
    fun write(pose: AvatarPose, weight: Float)
}
```

Mixing order each frame: Body → Head → Face expression → Brows → Eyes → Gesture → **LipSync last**.
Rules:
- **Mouth region**: lip sync owns `jawOpen`/`mouth*` while speaking. Expression contribution to the
  mouth is clamped (for example smile ≤ 0.35) so speech stays readable.
- **Blink** is skipped if `eyeBlink` is already driven by an expression (for example a squint smile)
  and during gaze shifts on the same frame.
- **Gestures** run on an ARMS layer with priority: a new gesture with priority ≥ current interrupts
  it (crossfade 200 ms); a lower one is dropped (`playGesture` returns false) or queued if configured.
  The HEAD layer is shared with Nod/HeadShake gestures, which pause the idle head noise.
- Idle motion is state-gated: e.g. random look-aways disabled in Listening (gaze at the user), wider
  gaze wander in Thinking.

### 3.4 Procedural idle details
- Blink: interval drawn uniformly from 2–6 s, sometimes a double blink, 120–180 ms close/open curve.
- Saccades: small gaze jumps every 0.5–2.5 s; amplitude depends on state.
- Head: 1D Perlin noise per axis, ±3° yaw/pitch, ±1.5° roll; amplitude ×0.5 while listening.
- Breathing: sine 0.2–0.3 Hz on chest/spine joint (or a blendshape if present).

## 4. Lip sync

### 4.1 Canonical visemes

```kotlin
public enum class Viseme { SIL, PP, FF, TH, DD, KK, CH, SS, NN, RR, AA, E, IH, OH, OU }
```
A superset of the requested 8 (SIL, PP, FF, TH, AA, EE→E, OH, OO→OU), matching the Oculus 15 set
that most tools support. Unknown viseme strings → `InvalidVisemeData` warning, mapped to SIL.

```kotlin
public data class VisemeEvent(val timeMs: Long, val viseme: Viseme, val weight: Float = 1f)
public object VisemeAdapters {
    public fun fromAzure(ids: List<Pair<Long /*audioOffsetTicks*/, Int>>): List<VisemeEvent>
    public fun fromPolly(jsonLines: String): List<VisemeEvent>
    public fun parse(json: String): List<VisemeEvent>   // [{ "timeMs":120, "viseme":"PP" }]
}
```

### 4.2 Viseme → blendshape map (when `visemeMode = arkit`)
| Viseme | Main ARKit shapes (weights tunable per model) |
|---|---|
| SIL | all mouth ≈ 0, `mouthClose` 0.1 |
| PP | `mouthClose` 0.8, `mouthPressLeft/Right` 0.5, `jawOpen` 0.05 |
| FF | `mouthRollLower` 0.6, `mouthUpperUpLeft/Right` 0.3, `jawOpen` 0.1 |
| TH | `jawOpen` 0.2, `tongueOut` 0.4 (if present) |
| AA | `jawOpen` 0.65, `mouthStretch` 0.2 |
| E | `jawOpen` 0.3, `mouthStretchLeft/Right` 0.5, `mouthSmile` 0.2 |
| OH | `jawOpen` 0.45, `mouthFunnel` 0.6 |
| OU | `jawOpen` 0.2, `mouthPucker` 0.8 |
| others | interpolated variations (DD/NN ≈ light jaw, SS ≈ teeth close + stretch, …) |

The map ships in the descriptor so a model can override it.

### 4.3 VisemeTimeline sampling (Mode A)
- Events sorted, de-duplicated, validated (monotonic, ≥0, ≤ duration + tolerance).
- At audio time `t`: find segment `i` (binary search, cached cursor for monotonic playback) → target
  viseme weights. **Coarticulation**: blend the current and next viseme over a window
  (default 60 ms before the next onset); critical closures (PP, FF) get a shorter attack so lips
  close fully.
- Output smoothing: per-blendshape critically damped spring (attack ≈ 40 ms, release ≈ 80 ms).
- Global `visemeOffsetMs` (default 0, tunable for vendor timestamp bias and Bluetooth latency).

### 4.4 Amplitude follower (Mode B)
- At write time: RMS per 10 ms window → `AmplitudeEnvelope` ring indexed by absolute frame.
- At render time: `rms(playedFrame)` → dBFS → noise gate (`silenceThresholdDb`, default −45 dB, with
  hysteresis) → normalized 0..1 with `sensitivity` gain → attack 30 ms / release 90 ms smoothing →
  `jawOpen = v * 0.7`, plus small `mouthFunnel`/`mouthStretch` variation driven by spectral centroid (optional).
- Documented in the API KDoc as **approximate, not phoneme-accurate**.

## 5. Audio engine (`avatar-audio`)

```kotlin
public sealed interface AvatarAudioSource {
    public data class Url(val url: String, val headers: Map<String, String> = emptyMap()) : AvatarAudioSource
    public data class File(val file: java.io.File) : AvatarAudioSource
    public data class Bytes(val data: ByteArray, val format: AudioFormatHint) : AvatarAudioSource
    public data class Stream(val open: () -> InputStream, val format: AudioFormatHint) : AvatarAudioSource
    public data class Pcm(val chunks: Flow<ByteArray>, val sampleRate: Int, val channels: Int = 1) : AvatarAudioSource
}
public enum class AudioEncoding { PCM_16, WAV, MP3, AAC, OGG_OPUS, AUTO }

public interface AvatarAudioProvider {
    public suspend fun generateSpeech(request: SpeechRequest): AvatarSpeechResult
}
public data class SpeechRequest(val text: String, val emotion: AvatarEmotion? = null, val locale: Locale? = null)
public data class AvatarSpeechResult(
    val audio: AvatarAudioSource,
    val visemes: List<VisemeEvent>? = null,        // or a Flow for streaming visemes:
    val visemeStream: Flow<VisemeEvent>? = null,
    val emotions: List<EmotionCue>? = null,        // (timeMs, emotion, intensity)
    val durationMs: Long? = null,
)
```

Internal components:

| Class | Responsibility |
|---|---|
| `AudioDecoder` | `MediaExtractor` + `MediaCodec` → PCM16 chunks; WAV parsed directly; resampling not needed (AudioTrack handles the rate) |
| `PcmRingBuffer` | Bounded buffer between the decoder/network and the writer; signals underrun |
| `AvatarAudioPlayer` | Owns `AudioTrack` (MODE_STREAM, `USAGE_ASSISTANT`, `PERFORMANCE_MODE_LOW_LATENCY` when available); writer thread; pause/resume/stop/flush |
| `AudioClock` | `positionMs()`: `AudioTrack.getTimestamp()` (framePosition + nanoTime extrapolated to now), falls back to `playbackHeadPosition`; handles 32-bit wrap; monotonic |
| `AmplitudeAnalyzer` | RMS envelope per frame index |
| `AudioFocusController` | Request/abandon focus, ducking, `ACTION_AUDIO_BECOMING_NOISY` |
| `AudioSyncController` | Joins clock + timeline/envelope; exposes `mouthTargetsAt(nowNanos)` to `LipSyncController` |
| `SpeechSession` | One utterance: provider call → decode → play → completion; cancellation-safe; emits PlaybackStatus |

Completion is detected when all frames are written **and** the played frame position ≥ total frames
(not when `write()` returns), so the last syllable isn't cut off.

## 6. Renderer abstraction

```kotlin
public interface AvatarRendererFactory { public fun create(context: Context, config: RendererConfig): AvatarRenderer }

public interface AvatarRenderer {
    public val capabilities: RendererCapabilities          // blendshape ids supported, joints, clips, maxMorphTargets
    public suspend fun loadModel(source: AvatarModelSource): ModelInfo   // throws ModelNotFound/ModelInvalid
    public fun createSurface(context: Context): AvatarSurface             // a View (TextureView-based)
    public fun bind(surface: AvatarSurface); public fun unbind(surface: AvatarSurface)
    public fun setFraming(preset: FramingPreset, animate: Boolean)
    public fun render(pose: AvatarPose, frameTimeNanos: Long)              // main thread
    public fun pause(); public fun resume(); public fun release()
}
```
`AvatarPose` is marked `@RestrictTo(LIBRARY_GROUP)` and stays out of the stable public API until the
Unity or other renderers prove the abstraction.

### 6.1 Filament implementation notes
- `Engine.create()` (GLES backend by default; Vulkan optional later), `Renderer`, `Scene`, `View`
  with `BlendMode.TRANSLUCENT`, `clearOptions.clear = true` with transparent clear color.
- `UiHelper(ContextErrorPolicy.DONT_CHECK).apply { isOpaque = false }` attached to a `TextureView`.
- `AssetLoader` + `ResourceLoader` (gltfio) → `FilamentAsset`/`FilamentInstance`; `Animator` for
  clips (`applyAnimation`, `applyCrossFade`, `updateBoneMatrices`).
- Morph weights: `RenderableManager.setMorphWeights(renderable, FloatArray, offset)` per mesh that
  has the target; mapping table built once at load.
- Joint overrides: `TransformManager.setTransform` on joint entities after the clip pose is applied.
- Lighting: IBL (small prefiltered KTX in the model module) + one directional light; tone mapping
  `ACES_LEGACY` or `FILMIC`; MSAA 4x at small sizes (cheap at 56–220dp).
- Frame loop: `Choreographer.FrameCallback` only while (bound ∧ visible ∧ resumed); frame rate cap
  by skipping callbacks.
- Rounded presentation: `FloatingAvatarView.clipToOutline` with a circular/rounded `ViewOutlineProvider`
  (TextureView respects parent clipping since it composites in the view hierarchy).

## 7. UI module

```kotlin
public class FloatingAvatarView internal constructor(...) : FrameLayout(...) {
    public fun setAvatarSize(widthDp: Int, heightDp: Int, animate: Boolean = true)
    public fun setPosition(position: AvatarPosition, margins: AvatarMargins? = null)
    public fun setDraggable(enabled: Boolean)
    public fun setShape(shape: AvatarShape)          // Circle | RoundedRect(radiusDp) | None
    public fun setIndicatorStyle(style: IndicatorStyle?)
    public var onAvatarClick: (() -> Unit)?
}
```

- `AvatarLayoutController`: when attached via `attachTo(activity)`, inserts into
  `android.R.id.content` as the last child (top z-order within the app), sets `elevation`
  (default 6dp, configurable), applies `WindowInsets` (system bars, IME) to margins.
- `AvatarPositionController`: computes gravity and offsets per corner; drag with `ViewDragHelper`-like
  touch slop logic; on release, animates to the nearest horizontal edge (if `snapToEdges`); persists
  the last position in memory (survives Activity recreation via the manager).
- `AvatarResizeController`: animates `layoutParams` width/height with a `ValueAnimator` (dp → px);
  tells the renderer to switch framing (head-only ≤ 120dp, head+shoulders/chest at expanded) and to
  resize the swap chain at the end of the animation (avoids reallocating the swap chain every frame;
  scales the TextureView during the animation instead).
- Click versus drag decided by touch slop; long-press is an optional event.
- Accessibility: `contentDescription`, a click action, and a "speaking" state announcement (optional).

## 8. Lifecycle & threading

| Event | Behaviour |
|---|---|
| `initialize` | Validates config, creates manager scope (`SupervisorJob + Main.immediate`). No GPU work yet |
| First view attached | Device check (GLES 3) → create Engine → load model (async, IO for file read, main for Filament objects) → `Initialized` event |
| View detached | Unbind surface, stop frame loop if no other bound views; drop view reference |
| Last view gone for `engineIdleReleaseMs` (default 30 s) | Optional: release GPU resources (model reloads on next attach) |
| Host ON_STOP / ON_START | Pause/resume rendering; audio per `BackgroundBehavior` |
| Audio focus loss (transient) | Pause speech; on regain resume. Permanent loss → stop + `AudioFocusLost` |
| `destroy()` | Cancel scope, stop audio, release AudioTrack, release renderer (Engine, assets), clear listeners; manager unusable afterwards; `initialize` can create a new one |

Threads: **main** (API, state machine, animation tick, Filament), **avatar-audio** (decode + AudioTrack
writes, a single dedicated thread), **IO dispatcher** (provider calls, file/network reads).

## 9. Optional streaming module (`avatar-streaming`)

`WebSocketSpeechProvider` (OkHttp) implementing `AvatarAudioProvider` with a small documented wire
protocol: binary frames = PCM16 chunks; text frames = JSON `{type:"viseme",timeMs,viseme}`,
`{type:"emotion",...}`, `{type:"end"}`. Audio starts once `prebufferMs` (default 150 ms) is
buffered. Network drop → `NetworkError`, play out what's buffered, then stop. A separate module so
the core doesn't depend on OkHttp.

## 10. Testing strategy

- **JVM unit tests**: state machine, viseme parsing/adapters, timeline sampling, coarticulation,
  amplitude gate, gesture priority arbitration, pose mixer, size/position math.
- **Robolectric**: FloatingAvatarView layout/drag math, manager lifecycle without GPU.
- **Instrumented (device)**: AudioTrack clock accuracy (play a known tone with clicks at known
  offsets, compare clock), Filament init/teardown loops (leak test), Activity recreation.
- **Sample app debug panel**: state, playback position, current viseme, active gesture, fps, frame
  time, render resolution.
