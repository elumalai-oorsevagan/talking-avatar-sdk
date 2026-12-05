# Phase 2 Report — SDK core module and public API

Date: 2026-12-05 · Status: **complete** (built and unit-tested on the JVM)

## Build setup

| Item | Value |
|---|---|
| Gradle wrapper | 9.5.0 (AGP 9.3 needs it; the global Gradle 9.3.1 is too old) |
| AGP | 9.3.1, using AGP 9's built-in Kotlin support (no separate `kotlin-android` plugin) |
| compileSdk / minSdk | 36 / 24 |
| JVM target | 17 |
| Kotlin | explicit API mode on (every public declaration has a visibility modifier and return type) |
| Dependencies of `avatar-core` | `kotlinx-coroutines-android` (api), `androidx.annotation` |
| Manifest permissions | none |

Commands:

```bash
./gradlew :avatar-core:assembleRelease
```

```bash
./gradlew :avatar-core:testDebugUnitTest
```

```bash
./gradlew :avatar-core:lintRelease
```

Results: release AAR builds (≈160 KB). **45/45 unit tests pass.** No compiler or lint warnings.

## What is implemented (real, tested)

| Area | Files | Tests |
|---|---|---|
| Entry point `TalkingAvatar.initialize` (process-scoped, keeps only `applicationContext`, idempotent, re-creatable after `destroy`) | `TalkingAvatar.kt` | — (needs Android `Context`; covered in Phase 3 instrumented tests) |
| Public value types: `AvatarSize` (+presets, validation), `AvatarMargins`, `AvatarPosition` (corners + `Absolute`), `AvatarLayoutState`, `AvatarConfig` (validated), `AvatarState`, `AvatarEmotion`, `AvatarGesture`, `AvatarError`, `AvatarEvent`, `AvatarEventListener`, `AvatarLogger` | root package | `AvatarValueTypesTest` |
| State machine: base states, timed reaction overlays (Happy/Confused/Error), transient Stopped | `internal/AvatarStateMachine.kt` | `AvatarStateMachineTest` |
| Manager: state rules, emotions, layout state (size/position/expand/collapse/drag flag), gestures with priority arbitration, event flow + listener dispatch (exception-safe), destroy | `internal/DefaultAvatarManager.kt` | `DefaultAvatarManagerTest` (23 tests) |
| Speech orchestration: provider → Thinking → playback → Speaking → Idle; interrupt vs queue; stop (via Stopped); pause/resume; per-speech emotion with restore; error mapping and Error reaction; `SpeechHandle.await/cancel`; Auto lip-sync mode resolution | `internal/DefaultAvatarManager.kt` | as above, with a fake playback engine |
| Viseme model: canonical 15 visemes (+ EE/OO aliases), generic JSON parser, Azure (IDs 0–21, 100-ns ticks) and Amazon Polly speech-mark adapters, normalisation (sort, drop negative times, clamp weights) | `speech/Viseme.kt`, `speech/VisemeParsers.kt` | `VisemeParsersTest` |
| Speech/audio API types: `AvatarAudioSource` (URL, file, bytes, stream, PCM stream), `AvatarAudioProvider`, `AvatarSpeechResult`, `SpeakOptions`, `SpeechHandle`, `SpeechOutcome`, `PlaybackStatus` | `speech/` | — (types only) |
| Playback SPI `AvatarPlaybackEngine` (+ `PlaybackException`), with the contract that position comes from the audio output clock | `spi/AvatarPlaybackEngine.kt` | used by the fake engine in tests |

## What is NOT implemented yet (by design: later phases)

- **No audio is played.** No real `AvatarPlaybackEngine` exists yet. Without one, `speak(...)` fails
  with `AvatarError.AudioPlaybackFailed` and says so. The AudioTrack engine is Phase 6.
- **No view/UI.** `createAvatarView` arrives with `avatar-ui` in Phase 3. The manager already holds
  the layout state the view will render.
- **No rendering.** `AvatarEvent.Initialized` / `onAvatarInitialized` are defined but never emitted,
  because there's no renderer yet (Phase 4).
- **Gestures are logical only.** Priority, events and timing (from `nominalDurationMs`) work, but
  nothing is drawn. Real clip lengths will replace the nominal durations in Phase 7.
- **Emotions are state only.** Nothing is drawn yet.
- `BackgroundBehavior` is in the config but has no effect until the UI module observes the host
  lifecycle (Phase 3/6).
- `TalkingAvatar.initialize` and the `Dispatchers.Main` wiring aren't covered by tests yet
  (instrumented tests come with the sample app).

## Changes from the LLD (and why)

1. **`createAvatarView` isn't on `AvatarManager`.** `avatar-core` can't depend on `avatar-ui`, so
   the UI module will add it as an extension (`AvatarManager.createAvatarView(context)` /
   `attachTo(activity)`). Size, position and expand state live in the manager as `layout: StateFlow`,
   so they survive Activity recreation.
2. **Speech API types live in `avatar-core`** (`speech` package), not `avatar-audio`, because
   `AvatarManager.speak(...)` needs them. `avatar-audio` will contain only the implementation
   (decoder, AudioTrack, clock, amplitude analysis) behind the `AvatarPlaybackEngine` SPI.
3. **`AvatarPosition` is a sealed interface** (four corners + `Absolute(xDp, yDp)` for dragged
   positions) instead of an enum with `Custom`.
4. **State rules made explicit:** `setState(Speaking)` is ignored (Speaking follows audio).
   Idle/Listening/Thinking/Error while speaking interrupt speech. Happy/Confused while speaking
   become an emotion change so speech continues.
5. **`SpeakOptions.queue` was removed.** `interrupt = false` queues in call order.

## Open questions still pending from Phase 1

Model source, TTS provider, Maven group ID (`com.talkingavatar` is a placeholder), Compose wrapper,
2D fallback renderer. None of them block Phase 3.
