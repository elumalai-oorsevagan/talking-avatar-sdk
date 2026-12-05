# TalkingAvatarSDK

An Android SDK that adds a floating, talking 3D avatar to any app, with lip sync to your TTS. It also ships a React Native wrapper.

[![CI](https://github.com/elumalai-oorsevagan/talking-avatar-sdk/actions/workflows/ci.yml/badge.svg)](https://github.com/elumalai-oorsevagan/talking-avatar-sdk/actions/workflows/ci.yml)
Licence: Apache-2.0 · Version 0.1.0 · minSdk 24, compileSdk 36 · Kotlin 2.2

**What it does:**
- **Floating avatar:** dp sizes, corner placement, drag and snap, expand/collapse, transparent or bubble style, and a state ring.
- **On-device rendering:** a Filament/gltfio 3D renderer with morph targets, joints, glTF gesture clips and head/bust framing.
- **Lip sync:** follows viseme timings from your TTS (Azure, Polly or generic JSON). Without timings it follows loudness, which is approximate.
- **Emotions and gestures:** 7 emotions with intensity and timed cues, and 8 gestures (procedural, plus body clips when the model has them).
- **Changeable avatars:**
  - `setAvatar(...)` switches the avatar model at runtime.
  - `setAppearance(...)` changes skin, hair, eye and outfit colours, any named colour slot, face-shape sliders and variant options such as hairstyle.
- **React Native:** the `react-native-talking-avatar` package (Android only, RN ≥ 0.81).

**What it doesn't include:**
- **A product avatar.** The bundled avatar is a procedural **test head** for development. Realistic digital-human avatars (like the photoreal ones on mimicminds.com) are 3D *assets*: you make them in a character tool or have an artist build them, export to glTF/GLB, and describe them in a `.avatar.json`. Check each tool's licence for redistribution. See `documentation/MODEL_AUTHORING.md`.
- **A cloud TTS provider.** You plug in your own `AvatarAudioProvider`.
- **A photoreal stream client.** The plumbing interfaces exist, but no implementation ships.

## Install

Every release is published to a public Maven repository on GitHub Pages:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        maven("https://elumalai-oorsevagan.github.io/talking-avatar-sdk/maven")
    }
}
// app/build.gradle.kts
dependencies {
    implementation(platform("io.github.elumalai-oorsevagan:talkingavatar-bom:0.1.0"))
    implementation("io.github.elumalai-oorsevagan:talkingavatar")
}
```

React Native:

```bash
npm install react-native-talking-avatar
```

Then see `react-native/README.md`.

## Quick start

```kotlin
// Application.onCreate
TalkingAvatar.initialize(this, AvatarConfig(
    rendererFactory = FilamentRenderer.Factory(),
    model = AvatarModelSource.Asset("avatars/me/me.avatar.json"),
    appearance = AvatarAppearance(hairColor = 0xFF2B1B10.toInt()),
    playbackEngineFactory = AudioTrackPlaybackEngine.Factory(),
    audioProvider = myTtsProvider,                            // your AvatarAudioProvider
))

// Activity
val manager = TalkingAvatar.getOrNull()!!
manager.attachTo(this)
manager.speak("Hello!")
manager.setEmotion(AvatarEmotion.Happy, intensity = 0.7f)
manager.playGesture(AvatarGesture.Wave)

// Change the avatar at runtime
manager.setAvatar(AvatarModelSource.Asset("avatars/alex/alex.avatar.json"))
manager.setAppearance(AvatarAppearance(
    skinColor = 0xFFC68642.toInt(),
    eyeColor = 0xFF3A7D44.toInt(),
    shapes = mapOf("faceWidth" to 0.4f),
    options = mapOf("hairStyle" to "bun"),
))
```

Which colours, shapes and options a model offers is declared in the `"appearance"` section of its descriptor. `ModelInfo.appearance` lists them once the model has loaded.

## Docs

- Start with `documentation/SDK_INTEGRATION.md`.
- Reference: `API_REFERENCE.md`, `MODEL_AUTHORING.md`, `RELEASE.md`, `CHANGELOG.md`.
- Design: `HLD.md`, `LLD.md`, `PROJECT_STRUCTURE.md`, `TECHNICAL_DECISIONS.md`.
- HTML API docs for each release are at `https://elumalai-oorsevagan.github.io/talking-avatar-sdk/docs/<version>/<module>/`.

## Modules

| Module | Contents |
|---|---|
| `avatar-core` | Public API, state machine, speech orchestration, viseme parsing, animation, emotions, gestures, lip sync, appearance |
| `avatar-audio` | AudioTrack engine: MediaCodec decoding, timestamp clock, RMS envelope, audio focus |
| `avatar-ui` | Floating view and `attachTo` |
| `avatar-renderer-filament` | Filament renderer: morphs, joints, clips, framing, appearance, runtime model switch |
| `talkingavatar` / `talkingavatar-bom` | Umbrella artifact (all four libraries) and version BOM |
| `react-native/` | npm package `react-native-talking-avatar` |
| `sample-app` | Demo app: host-style screen, controls, avatar presets and appearance, debug panel |

## Development

| Task | Command |
|---|---|
| Build: assemble, unit tests, lint, binary API check | `./gradlew build` |
| Publish locally to `build/repo` | `./gradlew publishAllPublicationsToLocalRepository` |
| Accept a public API change | `./gradlew apiDump` |
| Packaging check on a device | `tools/consumer-check/verify.sh` |
| Regenerate the test heads | `python3 tools/testhead/generate_test_head.py <dir>` |

Device tests need an unlocked device, and the audio and sample tests make sound:

```bash
./gradlew :avatar-ui:connectedDebugAndroidTest :avatar-renderer-filament:connectedDebugAndroidTest :avatar-audio:connectedDebugAndroidTest :sample-app:connectedDebugAndroidTest
```

To release, push a tag such as `v0.1.0`. `.github/workflows/release.yml` then builds the SDK and publishes:
- GitHub Packages
- GitHub Pages (the Maven repository and API docs)
- a GitHub Release
- npm, if the `NPM_TOKEN` secret is set

Details are in `documentation/RELEASE.md`.

## Licence

Apache License 2.0; see `LICENSE` and `NOTICE`. Filament is Apache-2.0 (Google).
