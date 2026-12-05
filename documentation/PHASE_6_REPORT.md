# Phase 6 Report: Audio playback and lip sync

The avatar now speaks. Audio plays through the new `avatar-audio` module, and the mouth follows the
**audio clock**:
- **Mode A (visemes):** accurate when the TTS supplies viseme timings.
- **Mode B (amplitude):** approximate, driven by loudness.

## What is implemented (real, tested)

**`avatar-audio`: `AudioTrackPlaybackEngine`**, enabled with
`AvatarConfig(playbackEngineFactory = AudioTrackPlaybackEngine.Factory())`
- **One playback path.** Every source is decoded to PCM16 and played through one `AudioTrack` in stream
  mode:
  - `Bytes`, `LocalFile` and `Stream` (WAV, MP3, AAC/M4A, Ogg/Opus, … via `MediaExtractor` + `MediaCodec`)
  - `Url` (with headers)
  - raw `Pcm16` with a format hint
  - streaming `PcmStream` chunks, re-framed across arbitrary chunk sizes
  - float decoder output is converted, and more than 2 channels are downmixed
- **Clock.** `AudioTrack.getTimestamp` extrapolated to now, which includes output latency. Falls back to the
  playback head with 32-bit unwrap. It's monotonic and clamped to frames actually written.
- **Completion** is reported when the last frame has been *heard*. Short clips are padded with silence so
  they cross AudioTrack's start threshold and their tail plays out. A watchdog fails the utterance if
  output stalls for 3 s.
- **Status:** Preparing, Playing (position/duration), Buffering (stream underrun) and Paused.
- **Audio focus:** transient focus with may-duck (`USAGE_ASSISTANT` / `CONTENT_TYPE_SPEECH`).
  - Ducking lowers the volume to 30%.
  - A transient loss pauses, and regaining focus resumes.
  - A permanent loss fails with `AudioFocusLost`.
  - Unplugging headphones pauses.
- **Amplitude.** An RMS envelope per 10 ms window is computed when PCM is written and looked up by
  position (`levelAt`). No `Visualizer` and no `RECORD_AUDIO` permission.
- **Threads.** Decoding and non-blocking writes run on one audio-priority thread and cancel promptly.
  Polling and the clock run on the main thread.

**Lip sync (`avatar-core/internal/lipsync`)**: the last stage of the animation pipeline
- **Mode A:** `VisemeTimeline`.
  - Cursor-based sampling, O(1) per frame, with binary search on seek.
  - Coarticulation blends 60 ms before the next viseme (35 ms into closures), never more than half a segment.
  - Viseme events can be appended while playing (`AvatarSpeechResult.visemeStream`).
  - The default viseme → ARKit map (15 Oculus visemes) follows LLD §4.2.
- **Mode B:** `AmplitudeFollower`. dBFS conversion, a noise gate at −45 dB with 3 dB hysteresis,
  normalisation to −12 dBFS and a sensitivity gain. It opens the jaw and lowers the lip, and rounds the
  lips slightly on loud peaks.
- **Mixing:**
  - Per-shape smoothing: 40 ms attack, 80 ms release, and 25 ms release into lip closures so P/B/M/F/V
    close on time.
  - An activity envelope hands the mouth from the expression to lip sync over 60 ms, and back over
    120 ms, so there's no pop at the start, end or a pause.
  - Pausing closes the mouth.
- **Mode choice:** `Auto` uses visemes when present, otherwise amplitude.
- **`LipSyncTuning`:** `offsetMs` (vendor timestamp bias), `silenceThresholdDb`, `sensitivity`.
- **SPI:** new `AvatarPlaybackEngine.levelAt(positionMs)`. It has a default, so existing third-party
  engines keep compiling (amplitude mode then stays closed).

**Background behaviour (deferred from Phase 3, now implemented)**
- Process lifecycle (`ProcessLifecycleOwner`) drives `BackgroundBehavior`:
  - PauseSpeech pauses and resumes on return, but never resumes a pause the app asked for.
  - StopSpeech interrupts.
  - ContinueSpeech does nothing.

**Sample app**
- `AndroidTtsProvider` is an example `AvatarAudioProvider` using the device's TextToSpeech
  (`synthesizeToFile` → WAV). Android TTS gives no visemes, so it runs in **amplitude** mode.
- **Viseme demo:** generated vowel-like tones plus the matching viseme timeline. It demonstrates Mode A
  sync, not speech.
- Pause, Resume and Stop buttons. The status line shows playback status and the lip sync mode.

## Verification

| Check | Result |
|---|---|
| `./gradlew build` (assemble, unit tests, lint) | ✅ success, 0 lint errors |
| JVM unit tests | ✅ **114/114**. New: 11 lip sync (timeline, coarticulation, closures, gate, hand-over, smoothing), 5 manager lip sync (viseme clock, offset, amplitude, streamed visemes, pause), 3 background-behaviour, 9 audio (clock, envelope, PCM, framer). |
| `:avatar-audio:connectedDebugAndroidTest` on **Pixel 7** (Android 16) | ✅ **12/12**: real AudioTrack playback (see below) |
| `:avatar-ui` and `:avatar-renderer-filament` device tests on Pixel 7 | ✅ 7/7, 4/4 |
| Sample on Pixel 7 | ✅ Android TTS speaks with amplitude lip sync. When the TTS engine is warm, the audio engine is handed the clip about 35 ms after the synthesis request (logcat timestamps); the first, cold-start request took about 15 s (device TTS engine). The viseme demo shows distinct AA/E/OH/OU/PP mouth shapes in sync. Frame cost while speaking is 1.83 ms, 0.4% janky frames. |

The device tests (`AudioTrackPlaybackEngineTest`, `LipSyncEndToEndTest`) check:
- WAV plays for the right length, the clock rate matches wall time within 8%, and the position is monotonic
  and ends near the clip length
- raw stereo PCM plays
- an **AAC .m4a encoded on the device** plays through MediaCodec
- slow, oddly sized PCM-stream chunks play completely
- `levelAt` is loud on the tone and silent on silence
- pause holds the position (±30 ms) and resume continues
- cancel stops within 300 ms
- a 60 ms clip completes, garbage fails with `Decode`, and the engine is reusable
- **end to end** (real engine, manager and animation): the mouth matches AA, PP, OU and SIL at the engine's
  clock position, and amplitude mode opens on sound and closes in silence

Bugs found and fixed by these device tests:
- **Clock stuck at 0, then jumping.** Written frames were counted only after a whole decoder buffer had been
  written, and the raw decoder hands over the full clip at once.
- **Cancellation reported as a decode error.** `CancellationException` is an `IllegalStateException` and
  was being caught as one.
- **Lips closed too slowly for P/B/M.** The 80 ms release left the jaw at 0.16 about 100 ms into a closure.

## Placeholders (honest status)

- **No real cloud TTS provider with visemes ships.** Mode A was verified with synthetic audio and a known
  timeline, not with Azure or Polly output. The Azure and Polly *parsers* exist and are unit-tested
  (Phase 2). A real provider needs the host's credentials and backend.
- **Android TTS is amplitude-only** (approximate), as documented.
- **The viseme → blendshape weights are defaults.** They aren't tuned to a real model, and the
  descriptor-level override from LLD §4.2 isn't implemented yet.
- The test head lacks several mouth shapes (no lower-lip-down, upper-lip-up or tongue), so some visemes
  look alike on it.

## Not done / known limitations

- Viseme–audio sync was measured against the engine's own clock. The clock's real-time accuracy is
  verified (rate within 8%, latency included per the platform timestamp), but nobody has done an
  acoustic measurement of mouth-to-sound offset on a recording, and Bluetooth hasn't been tried.
- `Stream` sources in compressed formats are buffered fully in memory (MediaExtractor needs random access).
  That's fine for TTS clips, but not for long audio.
- `PERFORMANCE_MODE_LOW_LATENCY` isn't used. Latency doesn't matter for sync, because the mouth follows the
  clock.
- A permanent focus loss is reported as an error (`AudioFocusLost`, which shows the Error reaction). Some
  apps may prefer a silent stop; that could become an option.
- `EmotionCue`s in a speech result are carried but not applied. That's Phase 7, with emotions and gestures.
