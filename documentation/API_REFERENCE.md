# API reference

Hand-written overview of the public API, version 0.1.0. The **authoritative** list of the compiled public ABI is
the checked-in binary-compatibility-validator dump per module, enforced by `./gradlew apiCheck`:

- `avatar-core/api/avatar-core.api`
- `avatar-ui/api/avatar-ui.api`
- `avatar-audio/api/avatar-audio.api`
- `avatar-renderer-filament/api/avatar-renderer-filament.api`

KDoc ships in the `-sources.jar` (shown by the IDE) and as HTML in the `-javadoc.jar` of each artifact.
Each release's HTML docs are also on GitHub Pages: `https://elumalai-oorsevagan.github.io/talking-avatar-sdk/docs/<version>/<module>/`.

Stability: everything below is public API under SemVer once 1.0 ships, **except** declarations marked
`@AvatarDebugApi` (opt-in, may change in any release) and the SPI interfaces, which may gain members with
default implementations.

## Entry point: `io.github.elumalaioorsevagan.talkingavatar`

| Declaration | Purpose |
|---|---|
| `object TalkingAvatar` | `initialize(context, config): AvatarManager` (idempotent), `getOrNull()`, `isInitialized` |
| `interface AvatarManager` | The single process-scoped controller. See below. |
| `data class AvatarConfig` | All options with defaults (table in `SDK_INTEGRATION.md` §9), including `appearance` |
| `data class AvatarAppearance` | `skinColor`, `hairColor`, `eyeColor`, `outfitColor`, `colors`, `shapes` (0..1), `options`; `resolvedColors()`; `Default`; slot names `SKIN`, `HAIR`, `EYES`, `OUTFIT` |
| `data class AvatarPreset(id, name, model, appearance)` | A model plus a look, for pickers |
| `LipSyncMode` | `Auto`, `Viseme`, `Amplitude`, `Off` |
| `LipSyncTuning(offsetMs, silenceThresholdDb, sensitivity)` | Lip sync timing and amplitude gate |
| `BackgroundBehavior` | `PauseSpeech`, `ContinueSpeech`, `StopSpeech` |
| `AvatarLogger` | `fun interface log(level, message, throwable)`; `None`, `Logcat` |

### `AvatarManager`

**Observable state (StateFlow / SharedFlow)**

| Member | Type |
|---|---|
| `state` | `AvatarState`: Idle, Listening, Thinking, Speaking, Happy, Confused, Error, Stopped |
| `emotion` | `EmotionState(emotion, intensity)` |
| `activeGesture` | `ActiveGesture?` |
| `layout` | `AvatarLayoutState` (size, collapsed size, expanded, position, margins, draggable) |
| `playback` | `PlaybackStatus`: Idle, Preparing, Buffering, Playing, Paused |
| `currentSpeech` | `ActiveSpeech?` (id, visemes, emotions, lip sync mode, duration, started) |
| `rendererState` | `RendererState`: Idle, Loading, Ready(ModelInfo), Failed(AvatarError) |
| `avatarModel` | `AvatarModelSource` currently requested |
| `appearance` | `AvatarAppearance` currently applied |
| `presentation` | `AvatarPresentation`: OnDevice, Stream |
| `events` | `SharedFlow<AvatarEvent>` |
| `config`, `isDestroyed`, `playbackPositionMs()`, `poseSource` | |

**Control (all `@MainThread`)**

| Area | Methods |
|---|---|
| Layout | `setAvatarSize(widthDp, heightDp, animate)`, `setAvatarSize(AvatarSize, animate)`, `setPosition(position, margins?, animate)`, `setDraggable`, `expand`, `collapse`, `toggleExpanded` |
| Avatar | `setAvatar(model, appearance = Default)`, `setAvatar(preset)`, `setAppearance(appearance)` |
| State | `setState(AvatarState)` |
| Emotion | `setEmotion(AvatarEmotion, intensity = 1f)` |
| Gestures | `playGesture(gesture, priority = gesture.defaultPriority): Boolean`, `stopGesture()` |
| Speech | `speak(text, options)`, `speak(audio, visemes?, options)`, `speak(result, options)`, all returning `SpeechHandle`; `pauseSpeaking`, `resumeSpeaking`, `stopSpeaking` |
| Listeners | `addListener`, `removeListener` (`AvatarEventListener`, all methods have empty defaults) |
| Views | `dispatchClick()`, `reportViewVisible(token, visible)` (used by `avatar-ui`) |
| Rendering | `obtainRenderer()`, `obtainStreamSession()` (used by `avatar-ui`) |
| Teardown | `destroy()` |
| Debug (`@AvatarDebugApi`) | `debugSnapshot(): AvatarDebugSnapshot`, `setDebugPoseOverride(pose?)` |

### Value types

- `AvatarSize(widthDp, heightDp)`: `Small`, `Medium`, `Large`, `Expanded`; `MIN_DP`, `MAX_DP`.
- `AvatarPosition`: `TopStart`, `TopEnd`, `BottomStart`, `BottomEnd`, `Absolute(xDp, yDp)`.
- `AvatarMargins(startDp, topDp, endDp, bottomDp)`, `AvatarMargins.all(dp)`.
- `AvatarEmotion`: Neutral, Happy, Sad, Surprised, Confused, Concerned, Excited.
- `AvatarGesture(defaultPriority, nominalDurationMs)`: Greeting, Wave, Nod, HeadShake, Point, Shrug,
  ThumbsUp, Explain.

### Events and errors

- `AvatarEvent`: `Initialized`, `StateChanged(from, to)`, `EmotionChanged`, `SpeakingStarted(id)`,
  `SpeakingCompleted(id, interrupted)`, `ListeningStarted/Stopped`, `GestureStarted`,
  `GestureEnded(gesture, interrupted)`, `Clicked`, `ExpandedChanged`, `AvatarChanged(model: ModelInfo)`,
  `Error(AvatarError)`.
- `AvatarError(message, cause)`: `RendererInitFailed`, `UnsupportedDevice`, `ModelNotFound`, `ModelInvalid`,
  `AudioDecodeFailed`, `AudioPlaybackFailed`, `AudioFocusLost`, `ProviderFailed`, `NetworkError`,
  `InvalidVisemeData`, `InvalidState`.

## Speech: `io.github.elumalaioorsevagan.talkingavatar.speech`

| Declaration | Purpose |
|---|---|
| `fun interface AvatarAudioProvider` | `suspend generateSpeech(SpeechRequest): AvatarSpeechResult`, your TTS |
| `SpeechRequest(text, emotion?, locale?)` | |
| `AvatarSpeechResult(audio, visemes?, visemeStream?, emotions?, …)` | |
| `AvatarAudioSource` | `Url(url, headers)`, `LocalFile(file, format)`, `Bytes(data, format)`, `Stream(open, format)`, `PcmStream(chunks, sampleRate, channels)` |
| `AudioFormatHint(encoding, sampleRate?, channels?)`, `AudioEncoding` | Hints for raw/ambiguous data |
| `SpeakOptions(interrupt = true, emotion?)` | |
| `SpeechHandle` | `id`, `suspend await(): SpeechOutcome`, `cancel()` |
| `SpeechOutcome` | `Completed`, `Interrupted`, `Failed(error)` |
| `Viseme` | 15 Oculus-style visemes: SIL, PP, FF, TH, DD, KK, CH, SS, NN, RR, AA, E, IH, OH, OU; `fromName` |
| `VisemeEvent(timeMs, viseme, weight = 1f)` | |
| `EmotionCue(timeMs, emotion, intensity)` | Applied when the audio clock reaches `timeMs` |
| `VisemeParsers` | `parseJson`, `fromAzure`, `fromPollySpeechMarks`, `normalize`; each returns `VisemeParseResult(events, warnings)` |

Generic viseme JSON (`parseJson`): `[{"timeMs": 200, "viseme": "PP", "weight": 1.0}, …]`. `weight` is
optional, and unknown names become SIL with a warning.

## Rendering: `io.github.elumalaioorsevagan.talkingavatar.render`

| Declaration | Purpose |
|---|---|
| `AvatarModelSource` | `Default` (throws: no bundled model), `Asset(descriptorPath)`, `LocalFile(descriptor)` |
| `AvatarModelDescriptor` | Parsed descriptor; `parse(json)`, `framingFor(w, h)`, `gestureKey(g)`. Format in `MODEL_AUTHORING.md`. |
| `FramingPreset(targetX, targetY, targetZ, distance, fovDegrees)` | |
| `ModelInfo(name, supportedBlendshapes, supportedJoints, license, gestureClips, appearance)` | What the loaded model supports |
| `AppearanceSlots(colors, shapes, options)`, `AppearanceOption(default, variants)` | Appearance parameters a model declares (descriptor `"appearance"`) |
| `Blendshape` | 52 ARKit shapes; `arkitName`, `fromArkitName` |
| `AvatarJoint(key)` | Head, Neck, Chest, LeftEye, RightEye; `fromKey` |
| `AvatarPose` | Per-frame output of the animation: blendshape weights, head/neck/eye/chest angles, clip gesture and time |
| `AvatarPoseSource` | `updatePose(frameTimeNanos, pose)` |
| `StreamPolicy`, `StreamState`, `AvatarStreamSession` | Photoreal stream plumbing. **No implementation ships.** |

### SPIs (implement to replace a component)

- **Renderer:** `AvatarRenderer.Factory.create(context, model, logger)`, giving an `AvatarRenderer` with
  `state`, `load()`, `createSurface(context, poseSource)`, `release()`, and optional `switchModel(model, onResult)`
  (default: unsupported) and `setAppearance(appearance)` (default: no-op). A surface is an
  `AvatarRenderSurface` with `view`, `setActive`, `setViewSizeDp`, `framesRendered`, `release()`, and the
  optional `@AvatarDebugApi stats: RenderStats?` (default null).
- **Audio:** `io.github.elumalaioorsevagan.talkingavatar.spi.AvatarPlaybackEngine.Factory.create(context)`, giving an engine
  with `status`, `positionMs()` (the lip sync clock: must be the audible position), `levelAt(positionMs)`
  (RMS 0..1, or −1 if unknown, for amplitude lip sync), `suspend play(source, onStarted)`, `pause`,
  `resume`, `release`. Signal failures with `PlaybackException(kind, …)`.
- **Stream:** `AvatarStreamSession.Provider.createSession(context)`.

## UI: `io.github.elumalaioorsevagan.talkingavatar.ui` (`avatar-ui`)

| Declaration | Purpose |
|---|---|
| `AvatarManager.attachTo(activity, style)` / `attachTo(container, style)` | Add the floating view |
| `AvatarManager.createAvatarView(context, style)` / `detachFrom(container)` | Manual placement |
| `FloatingAvatarView` | `onAvatarClick`, `applySystemInsets`, `snapToEdges`, `style`, `renderActive`, `renderSurface`, `setAvatarSize`, `setPosition`, `setRenderView` |
| `AvatarViewStyle(shape, backgroundColor, border…, indicator)` | `Transparent` (default), `Bubble` |
| `AvatarShape` | `Circle`, `RoundedRect(radiusDp)`, `None` |
| `IndicatorStyle` | State ring colours (listening, thinking, speaking, …); null disables one |

## Implementations

| Artifact | Class |
|---|---|
| `avatar-audio` | `AudioTrackPlaybackEngine.Factory(requestAudioFocus = true)` |
| `avatar-renderer-filament` | `FilamentRenderer.Factory(maxFrameRate = 60, debugBackground = false)` |

## Debug API (`@AvatarDebugApi`, opt-in)

- `AvatarDebugSnapshot`: state, emotion, gesture, clip gesture, speech id, lip sync mode, playback clock,
  current viseme, mouth activity, jaw, `LipClosureStats`.
- `LipClosureStats(measured, missed, meanDeltaMs, maxAbsDeltaMs, lastDeltaMs)`: rendered P/B/M closure
  time minus viseme time, against the audio clock.
- `RenderStats(fps, avgFrameCostMs, widthPx, heightPx, frameIntervalMultiplier, framesRendered, …)`.
