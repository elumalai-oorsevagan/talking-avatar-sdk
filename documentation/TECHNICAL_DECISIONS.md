# TalkingAvatarSDK — Technical Decisions

Format: each decision lists context, options, decision, consequences, and anything that must be
verified. Status: **Proposed** (all decisions wait for approval).

---

## TD-01 Rendering engine: Filament (native) vs Unity as a Library

**Context.** We need a small (56–220dp), transparent, 3D human avatar inside arbitrary host
layouts, shipped as an SDK that third parties add with Gradle. It needs facial blendshapes for lip
sync, eye/head joints, and upper-body gesture clips.

**Options.**

1. **Unity as a Library (UaaL).** Export a Unity project as a Gradle `unityLibrary` module and embed
   `UnityPlayer` in the host.
2. **Google Filament + gltfio** (native C++ engine with Java/Kotlin bindings, Apache 2.0).
3. **SceneView** (Kotlin wrapper over Filament). Convenient, but it adds an extra dependency layer
   whose API has changed often between major versions.
4. **Custom OpenGL ES renderer.** Full control, but skinning, morph targets, PBR and glTF loading
   would all have to be built from scratch.
5. **2D (Rive/Lottie/sprite) avatar.** Lightest, but doesn't meet the "3D human-like" requirement.

**Unity as a Library facts that matter for an SDK** (from Unity's UaaL documentation and known
behaviour; to be re-checked against the exact Unity version if this is ever revisited):

- Unity documents UaaL on Android as **full-screen rendering only**. Embedding `UnityPlayer` as a
  small view inside a host layout is an unsupported workaround that may break across Unity versions.
- **Only one Unity runtime instance per process.** If the host app embeds Unity too (games, AR
  features), the two conflict.
- `UnityPlayer.quit()` ends the process. `unload()` keeps part of the memory. The runtime can't be
  cleanly torn down and recreated the way an SDK component should be.
- The output is not a self-contained AAR by default. It's an exported Gradle module (`unityLibrary`)
  containing `unity-classes.jar`, `libunity.so`, `libil2cpp.so`/`libmain.so` and Unity data in
  assets. It *can* be assembled into an AAR, but the host then inherits Unity's ABI set, NDK/minSdk
  constraints, its manifest entries and its total size (typically tens of MB).
- Transparent compositing over host UI needs translucent surface configuration plus a camera clear
  colour with alpha. It's achievable but fragile, and a `SurfaceView` doesn't follow normal view
  z-order or rounded clipping.
- Lifecycle callbacks (`pause`/`resume`/`windowFocusChanged`/`configurationChanged`) must be
  forwarded from the Activity, which couples the SDK to the host's Activity code.
- Licensing: shipping the Unity runtime inside a commercial SDK falls under Unity's license terms
  for the SDK vendor. This needs legal review.
- Unity's strengths: best-in-class animation tooling (Animator, Timeline, retargeting), mature
  facial tooling, and artist-friendly workflows.

**Decision (proposed): Option 2, Filament + gltfio**, behind `AvatarRenderer`. Keep the interface
able to support a later `avatar-renderer-unity` (for example a full-screen "immersive assistant"
mode, where Unity's full-screen limit doesn't matter).

**Consequences.**
- Procedural animation (blinks, gaze, head, breathing, lip sync, expression blending) lives in
  Kotlin. Authored clips (gestures, idle body) come from glTF animations made in Blender/Maya/Mixamo.
- Filament has no state-machine animator, so we write a small layered clip player with crossfades
  (`Animator.applyCrossFade`) and priorities.
- Model quality depends entirely on the GLB asset (TD-07).
- **Verify in Phase 4:** AAR size per ABI, cold init time on the Pixel 7, frame time at 220dp, morph
  target count limits for the chosen model, transparency over host views, and behaviour inside
  scrolling layouts.

## TD-02 Surface type: TextureView (default) vs SurfaceView

- `TextureView` composites inside the view hierarchy. It supports alpha, `clipToOutline` (circle),
  animations/transforms, and correct z-order with host views, dialogs and snackbars. It costs one
  extra GPU composition, which is negligible at ≤220dp.
- `SurfaceView` is more efficient for big full-screen content. But transparency needs
  `setZOrderOnTop(true)` (it then draws over *everything* in the window, including host dialogs)
  or `setZOrderMediaOverlay`, and it can't be rounded-clipped or animated smoothly.
- **Decision:** `TextureView` + Filament `UiHelper.isOpaque = false`. SurfaceView only as an opt-in
  for a future full-screen mode.

## TD-03 In-app floating component, no overlay permission

- The floating view is a normal `View` added to the Activity's content root (`android.R.id.content`)
  or to any `ViewGroup` the host chooses. It needs no `SYSTEM_ALERT_WINDOW`.
- Z-order: last child of the content root plus elevation. Dialogs, bottom sheets and popups (which
  are separate windows) correctly appear above it.
- A system-wide overlay (other apps) is out of scope and would be a separate opt-in module.

## TD-04 Audio: single PCM → AudioTrack path

- **Options:** MediaPlayer, Media3/ExoPlayer, AudioTrack, Oboe/AAudio (native).
- MediaPlayer/ExoPlayer clocks are coarse (`currentPosition`), and amplitude would need the
  `Visualizer` API (needs `RECORD_AUDIO`) or a custom audio processor.
- **Decision:** decode everything to PCM16 (`MediaCodec`/`MediaExtractor`; direct WAV parsing) and
  play through our own `AudioTrack` in stream mode.
  - Sample-accurate clock via `AudioTrack.getTimestamp()`.
  - Direct PCM access for amplitude lip sync.
  - Native fit for streaming PCM from WebSockets.
  - Zero extra dependencies.
- Oboe is unnecessary: lip sync needs an *accurate* clock, not ultra-low latency. Output latency is
  measured, not minimised.
- Bluetooth output adds 100–300 ms. `getTimestamp()` mostly accounts for it, and a configurable
  `visemeOffsetMs` covers the rest.

## TD-05 Lip-sync data model

- Canonical viseme set = Oculus 15 (`SIL PP FF TH DD KK CH SS NN RR AA E IH OH OU`). It's a superset
  of the requested 8 and the de facto interchange set.
- Canonical blendshapes = ARKit 52 names. Visemes are **composed** from ARKit shapes through a
  tunable table, or mapped 1:1 when the model has native `viseme_*` shapes.
- Vendor adapters:
  - Azure Speech: 22 viseme IDs with audio offsets (also optional 3D blendshape frames).
  - Amazon Polly: viseme speech marks.
  - Google Cloud TTS: **no visemes** (SSML mark timepoints only) → amplitude mode, or approximate
    text-to-phoneme.
  - ElevenLabs: character/word alignment, **not visemes** → approximate grapheme-to-viseme
    conversion (lower accuracy, documented).
- Sync is always against the audio clock, never against `delay()` or wall-clock timers.

## TD-06 Animation architecture: procedural + clips, mixed into an engine-agnostic pose

- Controllers produce region-scoped contributions. A deterministic mixer resolves priorities
  (lip sync owns the mouth; gestures own the arms; idle noise yields to gestures and states).
- **Why:** prevents random animations from clashing with state, keeps all behaviour unit-testable
  on the JVM, and lets a future Unity renderer consume the same pose (or replace it with Unity's
  Animator, if preferred).
- `AvatarPose` stays an internal/restricted type until a second renderer validates it.

## TD-07 Avatar model (external dependency)

Requirements for the default model:
- glTF 2.0 binary (GLB), Draco/meshopt optional (support to be verified in gltfio).
- Face: ARKit-52 blendshapes (minimum: jawOpen, mouthClose, mouthFunnel, mouthPucker,
  mouthSmile L/R, mouthStretch L/R, mouthPress L/R, mouthRollLower, eyeBlink L/R, browInnerUp,
  browDown L/R, browOuterUp L/R) **or** Oculus viseme shapes plus blink/brow shapes.
- Skeleton: humanoid with head, neck, spine/chest, eyes (joints or look blendshapes), and arms/hands
  for gestures.
- Clips: idle breathing (optional, can be procedural), wave/greeting, nod, point, shrug, thumbs-up,
  "explain" hand motion.
- Budget: ≤ ~30k triangles, ≤ 2 materials for the face/body, textures ≤ 1024² (KTX2/Basis if
  supported), file ≤ ~8 MB.
- **License that allows redistribution inside a commercial SDK.**

Sources to evaluate (licenses must be checked; none chosen yet): a commissioned artist model
(cleanest rights), Reallusion Character Creator exports (check redistribution terms), VRoid/VRM
characters converted to glTF (stylised), and openly licensed test heads with ARKit shapes (head-only,
prototype use only). **No model is in the repository, so the 3D demo is blocked on this.**

Product note: at 56–80dp only the head and shoulders are readable. Hand gestures are only meaningful
in the Expanded size (220dp) with a chest-up framing. Camera framing switches per size.

## TD-08 Public API style

- Kotlin-first, Java-friendly: `StateFlow`/`SharedFlow` plus a listener interface with default
  methods (`-Xjvm-default=all`).
- Explicit API mode; no engine types in public signatures; sealed errors; immutable config data
  classes.
- Main-thread contract for UI and control methods (annotated `@MainThread`); `speak` is
  non-blocking and returns a `SpeechHandle`.
- No DI framework dependency (no Hilt/Koin in the SDK).

## TD-09 Distribution

- Maven publishing (`maven-publish` + signing) of each module plus the BOM. Target: Maven Central or
  a private repository (to decide).
- Filament comes in as a normal transitive Maven dependency (`com.google.android.filament:*`).
  We don't repackage native libs.
- Consumer R8 rules in each AAR: keep the renderer factory class used by reflection, keep
  Filament/gltfio JNI entry points (Filament ships its own rules, to be verified).
- Model assets in a separate asset-only AAR. Large custom models can be loaded from a file/URL at
  runtime (`AvatarModelSource.File/Url`) to keep the APK small.
- SemVer. `apiCheck` gate in CI. CHANGELOG. The minimum host requirements (minSdk 24, GLES 3.0,
  Java 17 toolchain to build) are documented.
- **Status after Phase 9:** `maven-publish` for the four libraries, the `talkingavatar` umbrella and
  the BOM, to a local repository (`build/repo`) with sources jars. Not done: signing, javadoc jar
  (needs Dokka), licence/url/scm/developers in the POM, and a remote target; see `RELEASE.md`.
  Filament's own consumer rules were verified sufficient with an R8-minified consumer
  (`tools/consumer-check`), so the SDK ships no Filament keep rules and no reflection is used (the
  renderer is passed as a factory instance). There's no separate model-asset AAR yet (no product
  model), and models load from `Asset` or `LocalFile` (no `Url` source).
- **Status at 0.1.0 (release):** the signing plugin is in place (in-memory key, optional). Javadoc jars are generated with AGP's bundled Dokka. The POM carries licence (Apache-2.0), url, scm, developers and issues. Targets: GitHub Packages, plus a public Maven repository on GitHub Pages, from a tag-driven GitHub Actions workflow. Maven Central is deferred. `apiCheck` uses the JetBrains binary-compatibility-validator on compiled classes.
- **If a Unity renderer is ever added:** it must be a separate artifact. The host must accept Unity's
  ABI, size, single-runtime and lifecycle constraints (TD-01). It can't coexist with another Unity
  runtime in the host app, and it may need host-side Gradle changes (NDK settings, `unityLibrary`
  streaming assets, manifest merges). It can't be presented as a drop-in AAR with zero host changes.

## TD-10 Permissions

- SDK manifest: `INTERNET` **only** in `avatar-streaming` (and only if URL audio sources are used).
  No `RECORD_AUDIO` (STT belongs to the host) and no `SYSTEM_ALERT_WINDOW`.

---

## Open questions for the product owner

1. Approve **Filament native renderer** as v1 (Unity deferred)?
2. **Avatar model:** do you have a model, an artist, or a budget for a licensed or commissioned GLB
   that meets TD-07? A realistic or a stylised look?
3. **TTS provider** for the demo: Azure Speech or Amazon Polly (real visemes), or another provider
   (amplitude fallback / approximate visemes)? Can you provide test credentials, or should the
   sample use a pre-generated clip plus viseme JSON?
4. **minSdk 24** acceptable?
5. ~~Maven group ID / package name and publishing target~~ **Decided:** `io.github.elumalai-oorsevagan` /
   `io.github.elumalaioorsevagan.talkingavatar`, Apache-2.0, GitHub Packages and Pages, npm for React Native.
6. Is a **Jetpack Compose** wrapper (`AvatarComposable`) needed in v1, or Views only?
7. Build the **2D canvas fallback renderer** (so the full pipeline can be demonstrated before the
   3D model arrives)?

---

## TD-11 Reference product analysis: mimicminds.com (added 2026-12-05, Phase 3)

The product owner named www.mimicminds.com as the reference. Observed on the live site:

- **Collapsed:** a circular **static photo** of the avatar (≈56px) with a white ring and shadow,
  bottom-right. It's not a live render while collapsed.
- **Expanded:** a dark chat card (≈300×470) with a "CHAT · LIVE" header, settings and close
  buttons, a **photoreal full-body digital human**, and a message input. The page also asks for
  microphone access for voice.
- **Rendering technology:** the widget embeds `share.streampixel.io`, which is **Unreal Engine Pixel
  Streaming over WebRTC**. The avatar is rendered on a cloud GPU and delivered as live video. Lip
  sync, facial animation and lighting all happen server-side.
- **Startup time:** about **40 seconds** from tap to a visible avatar ("Connecting to server…",
  "Preparing materials, lighting and the rendered character…").

**Impact on TD-01.** Photoreal MetaHuman-class quality like the reference comes from **cloud
rendering**. On-device Filament with a glTF model can look good, but it won't match that fidelity
on a phone GPU. The options are:

| | A. On-device 3D (Filament, current plan) | B. Cloud-streamed (WebRTC video, like the reference) | C. Hybrid |
|---|---|---|---|
| Visual fidelity | Good stylised/semi-real; limited by phone GPU and model | Photoreal (Unreal MetaHuman) | Photoreal when expanded |
| Start time | < 1 s after the model loads | Tens of seconds (reference ≈ 40 s) unless servers are pre-warmed | Instant bubble; stream warms up on expand |
| Works offline / bad network | Yes | No | Bubble yes, stream no |
| Running cost | None per session | GPU server per active session | GPU only while expanded |
| Lip-sync owner | SDK (audio clock + visemes, Phases 5–7) | Server (Unreal / Audio2Face); the SDK only plays the stream | Server when expanded |
| Transparent background over host UI | Yes | Hard (video is opaque; needs alpha/chroma-key) | Bubble yes; panel opaque like the reference |
| SDK size | Filament ≈ a few MB + model | WebRTC library (~10 MB per ABI) | Both |
| Backend needed | Only TTS | Unreal project + pixel-streaming infrastructure (StreamPixel or self-hosted) + TTS/LLM | Both |

The `AvatarRenderer` abstraction and the floating UI from Phase 3 support all three. A streaming
renderer would be an `avatar-renderer-stream` module that provides a video view via `setRenderView`.

**Decision needed from the product owner before Phase 4** (see the Phase 3 report).
