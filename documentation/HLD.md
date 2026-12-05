# TalkingAvatarSDK — High-Level Design (HLD)

Status: **Phase 1 draft, waiting for approval**. Nothing in this document is implemented yet.
Date: 2026-12-05

---

## 1. Goals

The SDK is a reusable Android library (not an app). It lets any host app put a small, animated 3D
human assistant inside its own Activity. The avatar:

1. Floats inside the host Activity (like a FAB). It is **not** a system-wide overlay and needs no `SYSTEM_ALERT_WINDOW`.
2. Resizes freely, with dp presets (56 / 80 / 120 / 220) and custom sizes.
3. Renders with a transparent background, so only the character shows.
4. Moves its mouth in sync with TTS audio, driven by the **audio playback clock**:
   - Mode A: viseme timestamps (accurate).
   - Mode B: audio amplitude (an approximation, clearly labelled as one).
5. Has states (IDLE, LISTENING, THINKING, SPEAKING, HAPPY, CONFUSED, ERROR, STOPPED), emotions and gestures, with smooth blending between them.
6. Works with any TTS provider (pluggable). It doesn't depend on a particular vendor.
7. Can swap its rendering engine: the public API never exposes Filament or Unity types.

## 2. Non-goals (v1)

- Speech-to-text. The host owns the microphone; the SDK only shows the LISTENING state. That keeps
  `RECORD_AUDIO` out of the SDK manifest.
- Generating TTS. The SDK plays audio from a provider or from the host.
- A system-wide overlay over other apps. This could come later as an optional, separate module.
- Producing the avatar 3D model. The model is an **external asset dependency** (see §9).

## 3. Rendering engine decision (summary)

Full analysis is in `TECHNICAL_DECISIONS.md` (TD-01).

**Recommendation: native rendering with Google Filament (glTF 2.0) as the v1 renderer**, behind an
engine-agnostic `AvatarRenderer` interface. Unity-as-a-Library stays a possible future
`avatar-renderer-unity` module, not the default.

Main reasons:

| Concern | Filament (native) | Unity as a Library (UaaL) |
|---|---|---|
| Small view in a host layout (56dp) | Renders into any `TextureView`/`SurfaceView` of any size | Unity documents UaaL as **full-screen rendering only**; partial-screen views are unsupported workarounds |
| Transparent background | Supported (`UiHelper.isOpaque = false` + `TextureView`) | Possible but fragile (camera clear alpha + translucent surface config) |
| Distribution | Plain AARs on Maven Central → normal transitive deps | Exported `unityLibrary` + IL2CPP `.so` + data assets; one Unity runtime per process; conflicts if the host app also embeds Unity |
| Binary size | A few MB per ABI (to be measured in Phase 4) | Typically tens of MB (runtime + IL2CPP + data) |
| Lifecycle | Owned by the SDK; create and destroy engines freely | Runtime can't be fully restarted after `quit()` (it kills the process); `unload()` doesn't free all memory |
| Multiple instances / Activity changes | Easy to move the shared engine between views | One `UnityPlayer` per process, tied to the Activity |
| Facial blendshapes / skinning / clips | glTF morph targets, skins and animations through `gltfio` | Excellent (Animator, Timeline, rich tooling) |
| Authoring tools for animators | Blender/Maya → glTF | Unity Editor (best in class) |
| Licensing | Apache 2.0 | Unity license terms apply to the SDK vendor; must be reviewed |

The one area where Unity is clearly better is authoring and complex animation tooling. That gap is
covered by authoring in Blender/Maya, exporting glTF, and doing procedural animation (blinks,
saccades, breathing, head motion, lip sync) in Kotlin. For a 56–220dp assistant that also fits the
product better.

## 4. System context

```
┌───────────────────────── Host Android App ─────────────────────────┐
│  Activity / Fragment / Compose screen                              │
│     │ addView(avatarView)          ▲ events (Flow / listener)      │
│     ▼                              │                               │
│  ┌──────────────────── TalkingAvatarSDK ───────────────────────┐   │
│  │  AvatarManager (public API, process-scoped)                 │   │
│  │   ├─ State machine & orchestration                          │   │
│  │   ├─ Animation controllers (face/eyes/brows/head/body/      │   │
│  │   │   gesture/lip-sync) ──► AvatarPose mixer                │   │
│  │   ├─ Audio engine (decode → AudioTrack, clock, amplitude)   │   │
│  │   ├─ Speech pipeline (AvatarAudioProvider / host audio)     │   │
│  │   └─ AvatarRenderer (interface)                             │   │
│  │         └─ FilamentAvatarRenderer  [future: Unity renderer] │   │
│  │  FloatingAvatarView (UI: size, position, drag, expand)      │   │
│  └─────────────────────────────────────────────────────────────┘   │
│         ▲ AvatarAudioProvider impl (host-supplied)                 │
└─────────┼──────────────────────────────────────────────────────────┘
          │ HTTPS / WebSocket (host's own or optional avatar-streaming module)
   ┌──────┴───────┐
   │ TTS backend  │ (Azure / Polly / ElevenLabs / custom) → audio + visemes
   └──────────────┘
```

## 5. Building blocks

### 5.1 Public API layer (`avatar-core`)
- `TalkingAvatar.initialize(context, config)` → `AvatarManager`. Process-scoped, holds only the
  `applicationContext`.
- `AvatarManager`: `createAvatarView(activityContext)`, `setState`, `setEmotion`, `playGesture`,
  `speak(...)`, `pause/resume/stopSpeaking`, `setAvatarSize`, `setPosition`, `expand/collapse`,
  `events: SharedFlow<AvatarEvent>`, `state: StateFlow<AvatarState>`, `addListener(...)`, `destroy()`.
- All public types are plain Kotlin. No Filament, Unity or OkHttp types are exposed.

### 5.2 Orchestration
- **AvatarStateMachine**: valid transitions, priorities, and auto-transitions (for example
  SPEAKING → IDLE when playback completes, STOPPED → IDLE).
- **AnimationOrchestrator**: once per frame (Choreographer), asks every controller for its
  contribution and mixes them into one **`AvatarPose`**: semantic blendshape weights plus bone/joint
  rotations plus active clip weights.

### 5.3 Animation controllers (engine-agnostic, pure Kotlin)
| Controller | Output | Notes |
|---|---|---|
| `FaceExpressionController` | Expression blendshapes (smile, frown, …) | Driven by emotion and state |
| `EyeController` | Blink, gaze, saccades | Random blinks suppressed during certain visemes and expressions |
| `BrowController` | Brow raise/furrow | CONFUSED, THINKING, emphasis while speaking |
| `HeadController` | Head yaw/pitch/roll | Perlin-noise idle motion; nods; tilt while thinking |
| `BodyController` | Breathing (chest/spine), shoulder idle | Procedural |
| `GestureController` | Clip playback with priority and layer masks | Needs gesture clips in the model |
| `LipSyncController` | Mouth blendshapes | Viseme timeline or amplitude follower, sampled at the audio clock |

The mixer combines channels with **per-channel priority and masking** (lip sync owns the mouth
region while speaking; an expression may only add a bounded smile on top). That keeps random idle
animation from clashing with the current state.

### 5.4 Audio engine (`avatar-audio`)
- **Single playback path**: every input (URL, file, byte array, stream, PCM chunks) is decoded to
  16-bit PCM (`MediaExtractor` + `MediaCodec` for compressed formats) and played through **one
  `AudioTrack`**.
  - That gives a sample-accurate **playback clock**: `AudioTrack.getTimestamp()` with a
    `getPlaybackHeadPosition()` fallback.
  - It gives PCM access for amplitude analysis, with no `Visualizer` API and no `RECORD_AUDIO` permission.
- Audio focus (`AudioAttributes.USAGE_ASSISTANT`), ducking, interruptions, becoming-noisy, errors,
  and buffer underrun → BUFFERING events.
- Amplitude envelopes are computed **per PCM frame index** when data is written, then looked up at
  the *played* frame position. The mouth follows what is heard, not what was buffered.

### 5.5 Speech pipeline
- `AvatarAudioProvider` (host implements it): `suspend fun generateSpeech(request): AvatarSpeechResult`.
- `AvatarSpeechResult`: audio source (URL / file / bytes / `InputStream` / streaming `Flow<PcmChunk>`),
  format, sample rate, channels, optional visemes, optional emotion cues, optional duration.
- Or the host calls `speak(audio, visemes)` directly.
- **Viseme adapters** map vendor formats (Azure viseme IDs 0–21, Amazon Polly viseme marks, Oculus
  15-set) to the SDK's canonical viseme set.

### 5.6 Renderer (`avatar-renderer-filament`)
- One Filament `Engine` per SDK instance, created lazily when the first view attaches. Views share
  it; each view gets its own `SwapChain` and `View`.
- `gltfio` loads a GLB model plus an **`AvatarModelDescriptor`** (JSON) that maps semantic names
  (canonical blendshape and joint names) to the model's real morph-target and node names.
- Applies `AvatarPose` every frame: morph weights, joint transforms, and clip sampling with `Animator`.
- Renders to a translucent `TextureView`. Rendering **stops** when the view is invisible,
  detached, or the host is stopped.

### 5.7 UI (`avatar-ui`)
- `FloatingAvatarView` (FrameLayout): hosts the render surface, rounded clipping, optional
  listening/speaking indicator ring, touch handling.
- Controllers: `AvatarLayoutController` (attach into the Activity's content root, z-order),
  `AvatarPositionController` (corners, margins, insets, drag with edge snap),
  `AvatarResizeController` (dp sizes, animated expand/collapse, camera framing per size).

## 6. Key runtime flows

### 6.1 Speak with visemes (Mode A)
1. Host → `avatarManager.speak(text)` (through the provider) or `speak(audioSource, visemes)`.
2. State → THINKING while the provider runs, then the audio engine prepares and decodes.
3. First PCM frames reach `AudioTrack` → `play()` → state SPEAKING → `onSpeakingStarted`.
4. Each display frame: `t = audioClock.positionMs()` (from `AudioTrack.getTimestamp`, corrected for
   output latency) → `VisemeTimeline.sample(t)` → crossfaded mouth weights with coarticulation
   (attack/release smoothing) → pose → render.
5. End of stream drained → `onSpeakingCompleted` → mouth eases to SIL → state IDLE.

### 6.2 Speak with amplitude (Mode B)
Same as 6.1, except step 4 uses `AmplitudeEnvelope.sample(frameIndex)` → noise gate (silence) →
attack/release smoothing → jaw-open plus a little lip shaping. **This is an approximation:** it opens
and closes the mouth with loudness but can't make phoneme-accurate shapes (for example closed lips
on P/B/M).

### 6.3 Activity recreation
The manager survives (process-scoped). The old view detaches → its swap chain is released and the
Activity reference dropped. The new Activity calls `createAvatarView()` → the same engine, model and
state are reused, and speech keeps playing if it was playing (audio isn't tied to the view).

### 6.4 Background / foreground
Host `ON_STOP` (found through `ViewTreeLifecycleOwner`) → rendering paused. Speech behaviour is
configurable: `PAUSE` (default) or `CONTINUE_AUDIO`. `ON_START` → resume.

## 7. Cross-cutting concerns

- **Performance:** render resolution = view px × `renderScale` (capped); 30 fps cap available for
  small sizes; no rendering when invisible; one engine per SDK instance; model loaded once and
  shared; animation math runs on the main thread with no per-frame allocations.
- **Threading:** Filament calls and the animation tick run on the main thread (Filament's
  requirement: one thread per Engine). Decoding and the `AudioTrack` writer run on a dedicated audio
  thread. The provider runs on `Dispatchers.IO`.
- **Error model:** `sealed class AvatarError` (RendererInitFailed, ModelNotFound, ModelInvalid,
  UnsupportedDevice, AudioDecodeFailed, AudioPlaybackFailed, AudioFocusLost, ProviderFailed,
  NetworkError, InvalidVisemeData …), sent as events. The avatar shows the ERROR state where it makes sense.
- **Memory leaks:** the manager holds only `applicationContext`; views are held through
  `WeakReference`; all Flow collectors are scoped to view or manager scopes; `destroy()` cancels
  everything. Leak checks with LeakCanary in the sample app.
- **Device compatibility:** Filament needs OpenGL ES 3.0 (or Vulkan). Check on init → `UnsupportedDevice`
  error plus an optional 2D fallback renderer (§10).

## 8. Distribution (summary)

- Published to Maven as separate artifacts: `avatar-core`, `avatar-audio`, `avatar-ui`,
  `avatar-renderer-filament`, `avatar-model-default` (asset-only), an optional `avatar-streaming`,
  and an umbrella `talkingavatar` artifact plus a BOM.
- Consumer ProGuard/R8 rules ship inside each AAR (`consumer-rules.pro`).
- Explicit API mode and the binary-compatibility validator keep the public surface stable. SemVer.
- Unity limits are in `TECHNICAL_DECISIONS.md` TD-01 and TD-09.

## 9. External dependencies that block a "real" demo

| Dependency | Why it matters | Status |
|---|---|---|
| **Rigged 3D human model (GLB)** with face blendshapes (ARKit-52 or Oculus 15 visemes), eye joints, head/neck joints, and ideally upper-body arms | Without it, there's no 3D avatar, lip sync or gestures to show | **Missing.** No model in the repo |
| **Gesture/idle animation clips** (wave, nod, point, …) baked into the GLB | Needed for hand gestures | **Missing** |
| **TTS backend with viseme output** (Azure Speech or Amazon Polly) or a pre-generated sample clip + viseme JSON | Needed to *demonstrate* Mode A | **Missing.** Waiting on the provider choice |
| Unity project (only if the Unity renderer is ever pursued) | — | None exists; Unity isn't installed |

For an early prototype, an openly licensed head-only test asset with ARKit blendshapes can show
facial animation and lip sync (license to be verified before use). It can't show body or hand gestures.

## 10. Optional 2D fallback renderer

A small `avatar-renderer-canvas` (vector face drawn on `Canvas`) that uses the same `AvatarPose`
stream. Purpose: (a) run and test the full state, audio and lip-sync pipeline before a 3D model
exists, (b) a fallback for devices without GLES 3. It will be documented as a **2D fallback, not
the 3D avatar**.

## 11. Minimum viable prototype (proposed)

Goal: show on the Pixel 7 that a floating, transparent 3D head speaks in sync with real TTS audio
inside a normal Activity.

| In the MVP | Out of the MVP (later phases) |
|---|---|
| `avatar-core` public API, state machine, pose mixer | Hand gestures (need an arm rig + clips) |
| `avatar-audio`: WAV/MP3 decode → AudioTrack, audio clock, viseme timeline (Mode A), amplitude follower (Mode B), pause/resume/stop, focus | WebSocket streaming module |
| `avatar-ui`: FloatingAvatarView, 4 corners + margins, drag + edge snap, dp presets + custom size, animated expand/collapse, circular clip, click | Compose wrapper |
| `avatar-renderer-filament`: transparent TextureView, GLB + descriptor load, morph weights, head/eye joints, framing per size, render pause when invisible | Unity renderer |
| Procedural IDLE / LISTENING / THINKING / SPEAKING + HAPPY / CONFUSED expressions | Full emotion catalogue tuning, body clips |
| Sample app: floating avatar, size buttons, state/emotion buttons, play sample clip (viseme + amplitude), debug panel (state, playback ms, current viseme, fps) | Maven publishing, Dokka site |

MVP acceptance criteria:
1. Avatar renders with no rectangular background over host content at 56, 80, 120 and 220dp.
2. Lip closures on P/B/M visibly line up with the audio (measured offset target: |Δ| ≤ 40 ms against the audio clock, logged in the debug panel).
3. No rendering when the app is in the background (verified via frame counter); no Activity leak after 20 rotations (LeakCanary).
4. Each MVP feature is checked on the physical Pixel 7, not just the emulator.

MVP blockers: a GLB head model with ARKit/viseme blendshapes (TD-07), and a sample clip with real viseme timestamps (TTS provider choice).
