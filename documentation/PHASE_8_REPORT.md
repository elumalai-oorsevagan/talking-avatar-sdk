# Phase 8 Report: Sample app and debug panel

The sample is now laid out as PROJECT_STRUCTURE planned:
- a host-style home screen with the floating avatar
- a full controls screen
- a live debug panel
- a provider that plays a bundled clip with viseme timings

The HLD §11 **MVP acceptance criteria are now automated device tests**. They run against the real
sample: Filament renderer, AudioTrack engine and the process-scoped manager.

## What is implemented (real, tested)

**Sample app (`sample-app`)**
- **`MainActivity`:** a stand-in host app ("Demo Shop", cards of ordinary content). The avatar is added
  with one call (`manager.attachTo(this, …)`). It has buttons for the controls screen, the debug panel,
  "Ask the assistant" (plays the bundled clip through the provider) and Stop. Tapping the avatar expands it.
- **`AvatarDemoActivity`:** every control in one screen: size, corner, drag, expand, style, state,
  emotion with intensity, all gestures, device TTS, the bundled clip with and without emotion cues,
  pause/resume/stop, and pose sliders. It shows the debug panel. The same process-scoped avatar follows
  the user between the two activities.
- **`DebugPanel`:** an overlay refreshed 5× per second while attached. It shows:
  - state, emotion and intensity, gesture (and whether a clip plays)
  - speech id, lip sync mode, audio clock, current viseme, mouth activity, jaw
  - **measured P/B/M closure timing** (count, misses, mean, max |Δ|, last) against the 40 ms target
  - renderer fps, main-thread frame cost, render size in px, framing, throttle and frame count

  Tap it to collapse. It removes its refresh callback on detach.
- **`SampleAudioProvider`:** `speak("sample:demo")` loads `assets/samples/demo.json` (WAV + viseme
  JSON in the SDK's generic format + emotion cues) and parses it with `VisemeParsers.parseJson`. Any
  other text goes to the device TTS. This replaces the in-code synthetic speech from Phase 6.
- **`tools/samples/generate_sample_clip.py`:** generates the bundled clip: a 5.0 s WAV with 8 P/B/M
  closures and known viseme times. It's **synthetic tones, not speech**.

**SDK debug hooks (all `@AvatarDebugApi`, opt-in, may change)**
- `AvatarManager.debugSnapshot(): AvatarDebugSnapshot`: state, emotion, gesture, clip gesture, speech
  id, lip sync mode, playback clock, current viseme, mouth activity, jaw open and `LipClosureStats`.
- **Lip-closure measurement (`internal/lipsync/ClosureMonitor`):**
  - **What it measures:** for each PP (P/B/M) viseme at time T, the monitor records the audio-clock time
    at which the *rendered* pose first shows closed lips (press ≥ 0.45, jaw ≤ 0.1). It then reports
    Δ = that time − T.
  - **When a closure counts:** from 60 ms before T. If no closure appears by 150 ms after T, it counts
    as a miss.
  - **Cost:** no allocation per frame. The stats object is replaced once per closure.
- `AvatarRenderSurface.stats: RenderStats?` is a new SPI member that defaults to `null`, so other
  renderers keep compiling. `FilamentSurface` implements it:
  - fps over the last second, from a ring of frame timestamps (no per-frame allocation)
  - average main-thread frame cost
  - render size in px, framing name, throttle multiplier and frames rendered

**Lip sync timing fix (found by the new measurement)**
- On the Pixel 7, the rendered lips closed on average **39 ms late** (max 48 ms) against the audio
  clock. The cause was the 40 ms attack smoothing on the closure shapes. While a closure dominates,
  closure shapes now rise with a 15 ms time constant; the jaw already used a 25 ms release into
  closures. After the fix, three device runs measured a mean of **+5 to +8 ms** and a max |Δ| of
  **11–19 ms**.

## MVP acceptance criteria (HLD §11)

| # | Criterion | How it's checked | Result on Pixel 7 |
|---|---|---|---|
| 1 | No rectangular background over host content at 56, 80, 120 and 220 dp | `SampleAcceptanceTest.avatarIsTransparentAtEverySize`: Transparent style, real render surface at each size. Checks the render size in px, transparent top corners, >15% transparent pixels, an opaque centre, and no view background. | ✅ |
| 2 | P/B/M closures line up with audio, \|Δ\| ≤ 40 ms against the audio clock, shown in the debug panel | `lipClosuresAreWithin40msOfTheAudioClock`: bundled clip through the provider, real AudioTrack, real rendered frames. All 8 closures measured, 0 missed, max \|Δ\| ≤ 40. | ✅ mean +5 / +8 / +7.5 ms, max 11 / 19 / 13 ms (3 runs) |
| 3 | No rendering when the app is in the background | `noRenderingInTheBackground`: the activity is moved to the stopped state, and the frame counter doesn't change for 1 s. Rendering resumes on return. | ✅ |
| 4 | No Activity leak after 20 rotations | `noActivityLeakAfter20Recreations`: 20 recreations (the configuration-change path) with the debug panel on. Holds weak references and forces GC. 0 destroyed activities stay reachable. | ✅ (see limitations: not LeakCanary) |

## Verification

| Check | Result |
|---|---|
| `./gradlew build` (assemble, unit tests, lint) | ✅ success, 0 lint errors. The libraries have only dependency-version notices. The sample has i18n warnings on harness strings, `ViewConstructor` on `DebugPanel` (code-created only), and a missing launcher icon. |
| JVM unit tests | ✅ **136/136** (core 116, ui 7, audio 9, filament 4). New: 4 `ClosureMonitor` tests (on-time and late Δ, miss, FF ignored, early closure ignored, reset and streamed events) and 1 manager snapshot test (clock, viseme, closure Δ, cleared after speech). |
| `:sample-app:connectedDebugAndroidTest` on **Pixel 7** (Android 16) | ✅ **4/4**, on three runs |
| `:avatar-renderer-filament` device tests | ✅ **6/6**. New: render stats (px size, head framing, ×1, fps 24–31 at the test's 30 fps cap, frame cost, fps 0 after stopping). |
| `:avatar-audio` device tests | ✅ **13/13**, on two runs after the sampling fix below |
| `:avatar-ui` device tests | ✅ 7/7 |
| Sample on Pixel 7 | ✅ `phase8_sample_debug_panel_pixel7.png`. Left: the host screen while the bundled clip plays. The panel shows Speaking, the Surprised cue, viseme OU, P/B/M Δ n=3, max 6 ms ✓, and 60 fps at 1.45 ms/frame. Right: the controls screen after the clip (8 closures, max 6 ms, kept for the panel). |

Bugs found and fixed:
- **Rendered lip closures were about 40 ms late** (above).
- **The debug snapshot kept the last viseme** after speech ended, until another frame rendered. It now
  reports a viseme only while an utterance is active.
- **Flaky audio end-to-end test:** it sampled about every 20 ms but needed 3 samples in 60 ms windows.
  It now samples about every 10 ms.
- My first leak test reported 20/20 activities leaked. That was the test itself: its survivor list kept
  them reachable across `gc()`. It now counts without holding references.

## Placeholders (honest status)

- **The bundled clip is synthetic tones**, not speech. It has exact, known viseme times, which is what the
  closure measurement needs. Real speech with visemes still needs a TTS provider (Azure/Polly) and its
  credentials. The device-TTS path stays amplitude-only.
- **The avatar is still the procedural test head.**
- The host screen ("Demo Shop") is invented content that stands in for an integrating app.

## Not done / known limitations

- **The closure Δ is measured against the platform audio timestamp, at frame resolution (~16 ms).** It
  isn't an acoustic measurement, for example a camera plus microphone. Bluetooth output latency wasn't
  tried. With Bluetooth the timestamp may be less accurate.
- **The leak check isn't LeakCanary.** The HLD named LeakCanary. Adding it means a new external
  dependency, which I didn't download without asking. The weak-reference test covers Activity
  retention after recreations, but not leaks of other objects or heap-dump analysis. It uses
  `ActivityScenario.recreate()` (the configuration-change path), not physical rotation.
- **Background check:** the test stops the activity with `moveToState(CREATED)`, the same lifecycle as
  pressing Home. Process-level background behaviour for audio is covered by the Phase 6 unit tests.
- `LipSyncTuning.offsetMs` can only be set in `AvatarConfig` at init, so the panel can't adjust it live.
- The debug panel overlays the top of the host screen; it's a developer tool. It's collapsible but
  not draggable.
- The sample doesn't persist settings (the debug-panel toggle resets with the process).
