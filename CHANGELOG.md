# Changelog

All notable changes to TalkingAvatarSDK. Format based on Keep a Changelog; versions follow SemVer
(`0.x` may break between minor versions). `@AvatarDebugApi` declarations may change in any release.

## [Unreleased]

## [0.1.0] — 2026-12-05

First public release: Maven (GitHub Pages and GitHub Packages), GitHub Release, and npm
(`react-native-talking-avatar`). Licensed under Apache-2.0.

### Added
- **Core (`avatar-core`):**
  - `TalkingAvatar.initialize` and a process-scoped `AvatarManager`, configured with `AvatarConfig`.
  - State machine: Idle, Listening, Thinking, Speaking, plus Happy/Confused/Error reactions with hold
    timers, and Stopped.
  - Speech: `speak(text)` through a host `AvatarAudioProvider`; `speak(audio, visemes)`; and
    `speak(AvatarSpeechResult)` with timed `EmotionCue`s. Each returns a `SpeechHandle` and supports
    interrupt, pause, resume and stop.
  - Viseme parsers: generic JSON, Azure viseme IDs and Polly speech marks. A streamed viseme `Flow` is
    supported.
  - Lip sync driven by the audio clock: Mode A uses visemes, with P/B/M closures measured within 40 ms
    on a Pixel 7. Mode B follows amplitude and is approximate.
  - Procedural animation: breathing, blinks, head motion, gaze, state expressions, reduced-motion
    support.
  - 7 emotions with intensity and cross-fades.
  - 8 gestures with priorities and procedural head and face parts, plus glTF body clips mapped in the
    model descriptor.
  - Avatar model descriptor (`AvatarModelDescriptor`): ARKit blendshapes, joints, gesture clips,
    head/bust framing.
  - SPIs: `AvatarRenderer`, `AvatarPlaybackEngine`, `AvatarStreamSession`.
  - Debug API (`@AvatarDebugApi`): `debugSnapshot()` with measured lip-closure timing, and
    `RenderStats`.
- **UI (`avatar-ui`):**
  - `FloatingAvatarView`, added with `attachTo(activity)`.
  - Sizing in dp, corner positions, drag and snap, expand/collapse.
  - System insets, Transparent and Bubble styles, a state ring.
  - Lifecycle-aware rendering.
- **Audio (`avatar-audio`):**
  - `AudioTrackPlaybackEngine`: MediaCodec decoding (WAV/MP3/AAC/Opus) and PCM streams.
  - Timestamp-based clock, RMS envelope, audio focus.
- **Renderer (`avatar-renderer-filament`):**
  - Filament 1.75.1 and gltfio on a transparent `TextureView`.
  - Morph targets and joint overrides; glTF gesture clips.
  - Framing by size, adaptive frame throttling.
- **Dynamic avatars:**
  - `AvatarManager.setAvatar(model, appearance)` and `setAvatar(AvatarPreset)` switch models at runtime. The current avatar keeps rendering until the new one loads, and stays if the new one fails. Success emits `AvatarEvent.AvatarChanged`.
  - `AvatarManager.setAppearance(AvatarAppearance)` changes the look live:
    - skin, hair, eye and outfit colours, plus any named colour slot
    - face-shape sliders (morph weights)
    - variant options such as hairstyle (node visibility)
  - Descriptor `"appearance"` section (colours → materials, shapes → morph targets, options → nodes). `ModelInfo.appearance` lists the slots.
  - `AvatarConfig.appearance`; `avatarModel` and `appearance` StateFlows.
  - The test head gains appearance slots and an alt descriptor. The sample app gains preset and appearance controls.
- **React Native wrapper** (`react-native-talking-avatar`, Android only, RN ≥ 0.81):
  - typed TypeScript API with a JS TTS provider bridge
  - events
  - `setAvatar`, `setAppearance`, `getAppearanceSlots`
- **Packaging:**
  - `talkingavatar` umbrella artifact and `talkingavatar-bom`.
  - Sources and javadoc (HTML) jars.
  - Full POM metadata (licence, url, scm, developers, issues).
  - Optional GPG signing.
  - Binary API validation with the JetBrains binary-compatibility-validator (`apiDump` / `apiCheck`).
  - An R8-minified consumer check (`tools/consumer-check`).
  - GitHub Actions CI and a tag-driven release workflow (GitHub Packages, Pages Maven repo + API docs, Release, npm).
- **Identity:** group `io.github.elumalai-oorsevagan`, package `io.github.elumalaioorsevagan.talkingavatar`, Apache-2.0 `LICENSE`/`NOTICE`.
- **Sample app:** host-style screen, full controls screen, debug panel, bundled synthetic clip with visemes
  and emotion cues.
- **Docs:** `SDK_INTEGRATION.md`, `API_REFERENCE.md`, `MODEL_AUTHORING.md`, `RELEASE.md`, HLD/LLD and
  phase reports.

### Known limitations
- No product avatar model ships (`AvatarModelSource.Default` throws). The test head is a procedural stand-in.
- No cloud TTS provider and no photoreal stream client (the stream SPI and plumbing only).
- Not on Maven Central yet (needs a Sonatype account and signing secrets). Use the GitHub Pages repository.
- React Native: Android only.
- On the test head, the "bun" hairstyle variant is hard to see from the front.
