# TalkingAvatarSDK — Project Structure

Status: **Phase 1 proposal, kept for reference.** The built layout (Phase 9) differs:
- There's no `build-logic/`. Shared publishing, signing and binary API check (BCV) config are in the
  root `build.gradle.kts`.
- Speech types, viseme parsing and lip sync live in `avatar-core` (`speech/`, `internal/lipsync`), not
  `avatar-audio`. `avatar-audio` holds only the AudioTrack engine.
- Animation is in `avatar-core/internal/anim`, and the renderer and model types are in `render/`.
- There's no `avatar-streaming` and no default-model asset module, because no product model exists.
- The build adds `talkingavatar/` (umbrella), `talkingavatar-bom/`, `<module>/api/*.api`,
  `tools/testhead`, `tools/samples`, `tools/consumer-check`, `react-native/` (npm wrapper), `.github/workflows/`, `docs-site/`, `LICENSE`/`NOTICE` and `CHANGELOG.md`.

## 1. Repository layout (proposed)

```
TalkingAvatarSDK/
├── settings.gradle.kts
├── build.gradle.kts                    # root: plugin versions only
├── gradle/libs.versions.toml           # version catalog (single source of versions)
├── gradle/wrapper/                     # pinned Gradle wrapper
├── build-logic/                        # convention plugins (shared Android-library config,
│   └── convention/                     #   explicitApi, publishing, lint, API validation)
│
├── avatar-core/                        # PUBLIC API + orchestration (no engine deps)
│   └── src/main/kotlin/io/github/elumalaioorsevagan/talkingavatar/
│       ├── TalkingAvatar.kt            # entry point
│       ├── AvatarManager.kt            # interface + internal DefaultAvatarManager
│       ├── AvatarConfig.kt, AvatarSize.kt, AvatarPosition.kt
│       ├── AvatarState.kt, AvatarEmotion.kt, AvatarGesture.kt
│       ├── AvatarEvent.kt, AvatarEventListener.kt, AvatarError.kt
│       ├── state/        AvatarStateMachine.kt
│       ├── animation/    AnimationOrchestrator.kt, AvatarPose.kt, PoseMixer.kt,
│       │                 FaceExpressionController.kt, EyeController.kt, BrowController.kt,
│       │                 HeadController.kt, BodyController.kt, GestureController.kt,
│       │                 LipSyncController.kt, Noise.kt, Springs.kt
│       ├── renderer/     AvatarRenderer.kt, AvatarRendererFactory.kt, RendererCapabilities.kt
│       └── model/        AvatarModelSource.kt, AvatarModelDescriptor.kt (+ JSON parser)
│
├── avatar-audio/                       # playback engine, clock, visemes, provider SPI
│   └── src/main/kotlin/io/github/elumalaioorsevagan/talkingavatar/audio/
│       ├── AvatarAudioProvider.kt, AvatarSpeechResult.kt, AvatarAudioSource.kt
│       ├── Viseme.kt, VisemeEvent.kt, VisemeAdapters.kt, VisemeTimeline.kt
│       ├── AvatarAudioPlayer.kt, AudioClock.kt, AudioDecoder.kt, PcmRingBuffer.kt
│       ├── AmplitudeAnalyzer.kt, AudioFocusController.kt
│       └── AudioSyncController.kt, SpeechSession.kt
│
├── avatar-ui/                          # View-system UI
│   └── src/main/kotlin/io/github/elumalaioorsevagan/talkingavatar/ui/
│       ├── FloatingAvatarView.kt
│       ├── AvatarLayoutController.kt, AvatarPositionController.kt, AvatarResizeController.kt
│       └── IndicatorRing.kt, AvatarShape.kt
│
├── avatar-renderer-filament/           # v1 3D renderer (Filament + gltfio)
│   └── src/main/kotlin/io/github/elumalaioorsevagan/talkingavatar/renderer/filament/
│       ├── FilamentAvatarRenderer.kt, FilamentRendererFactory.kt
│       ├── FilamentSurface.kt (TextureView + UiHelper), FilamentModelLoader.kt
│       ├── MorphTargetBinder.kt, JointBinder.kt, ClipPlayer.kt, CameraRig.kt, Lighting.kt
│       └── DeviceCapabilityCheck.kt
│
├── avatar-renderer-canvas/             # OPTIONAL 2D fallback renderer (dev/test + low-end)
│
├── avatar-model-default/               # asset-only AAR: default GLB + descriptor + IBL
│   └── src/main/assets/talkingavatar/default/
│       ├── avatar.glb                  # ⚠ EXTERNAL DEPENDENCY — not available yet
│       ├── avatar.descriptor.json
│       └── ibl/…ktx
│
├── avatar-streaming/                   # OPTIONAL: WebSocket speech provider (OkHttp)
│
├── talkingavatar/                      # umbrella artifact: api(core, audio, ui, renderer-filament)
├── talkingavatar-bom/                  # java-platform BOM aligning all artifact versions
│
├── sample-app/                         # demo + debug panel (not published)
│   └── src/main/kotlin/io/github/elumalaioorsevagan/talkingavatar/sample/
│       ├── MainActivity.kt             # floating avatar on a "host app" style home screen
│       ├── AvatarDemoActivity.kt       # controls: size, emotions, gestures, speak, expand
│       ├── DebugPanel.kt               # state, playback ms, viseme, fps, gesture
│       └── SampleAudioProvider.kt      # bundled clip + viseme JSON / vendor TTS adapter
│   └── src/main/assets/samples/        # sample WAVs + viseme JSON
│
├── unity/                              # FUTURE / only if TD-01 is revisited: Unity project
│                                       #   + avatar-renderer-unity bridge module
└── documentation/
    ├── HLD.md, LLD.md, PROJECT_STRUCTURE.md, TECHNICAL_DECISIONS.md   (Phase 1)
    ├── SDK_INTEGRATION.md, API_REFERENCE.md (hand-written; HTML from javadoc jars) (Phase 9)
    ├── MODEL_AUTHORING.md              # how to prepare a custom GLB + descriptor
    └── CHANGELOG.md, RELEASE.md
```

## 2. Changes from the original proposal and why

| Original | Proposed | Reason |
|---|---|---|
| `avatar-renderer` (one module) | renderer **interface** in `avatar-core` + `avatar-renderer-filament` impl (+ optional canvas/unity) | The engine is swappable without changing the API; hosts only pull the engine they use |
| `avatar-models` with loader | Loader in the renderer, descriptor in core, **assets in `avatar-model-default`** | Hosts using a custom model don't ship the default GLB's MBs |
| Controllers in `avatar-renderer` | Controllers in `avatar-core/animation` | Animation logic is engine-agnostic, unit-testable, and reused by any renderer |
| — | `avatar-streaming` | WebSocket support without forcing OkHttp on every consumer |
| — | `talkingavatar` umbrella + BOM | One-line integration for most apps, fine-grained deps for advanced ones |
| — | `build-logic` convention plugins | Same compile/publish/lint config across 7+ library modules |

## 3. Module dependency graph

```
sample-app ──► talkingavatar (umbrella)
                 ├─ api ► avatar-ui ──────────► avatar-core
                 ├─ api ► avatar-audio ───────► avatar-core
                 ├─ api ► avatar-renderer-filament ─► avatar-core, filament-android, gltfio-android
                 └─ runtimeOnly ► avatar-model-default (assets only)
avatar-streaming ─► avatar-audio, okhttp
avatar-core ─► kotlinx-coroutines-android, androidx.core, androidx.lifecycle-runtime (no engine deps)
```

`avatar-core` must never depend on a renderer module. The manager finds the Filament renderer through
the `rendererFactory` config, or by reflection on a well-known factory class name if the module is on
the classpath (documented, with an R8 keep rule).

## 4. Build baseline (to be verified by compiling in Phase 2)

| Item | Proposal | Notes |
|---|---|---|
| JDK | 17 (installed) | |
| Gradle | Wrapper, pinned to a version compatible with the chosen AGP | Gradle 9.3.1 installed globally |
| AGP | Latest stable already in the local cache (8.13.x or 9.x), confirmed in Phase 2 | Several AGP versions are cached locally |
| Kotlin | 2.2.x compiler; `apiVersion`/`languageVersion` set lower for consumer compatibility | |
| compileSdk / targetSdk | 36 | API 36/37 platforms installed |
| minSdk | **24** (proposed) | Filament & AudioTrack timestamp APIs available; covers >97% of devices. Confirm |
| ABIs | arm64-v8a, armeabi-v7a, x86_64 (emulator) | Filament ships all three |
| Kotlin explicit API mode | on for all library modules | |
| API dump check | binary-compatibility-validator (`apiCheck` in CI) | |
| Test devices | Pixel 7 (API 36, physical, connected) + Pixel_7_Pro_API_35 emulator | Emulator GLES is fine for functional tests, not for perf numbers |
