# Phase 7 Report: Emotions and gestures

The avatar now shows emotions (with intensity, cross-faded, and timed against the audio clock while it
speaks) and plays gestures. Every gesture has a procedural head and face part, so it reads on any model.
When the model has a glTF animation for a gesture, the renderer also plays that clip on the body and arms.

## What is implemented (real, tested)

**Emotion layer (`avatar-core/internal/anim/EmotionChannel`)**
- 7 emotions: Neutral, Happy, Sad, Surprised, Confused, Concerned, Excited.
- Each emotion profile has:
  - an ARKit face (weights scaled by intensity)
  - head carriage (yaw, pitch, roll); for example, Sad lowers the head and Confused tilts it
  - a gaze offset (Sad looks down)
  - head-motion energy (Excited ×1.4, Sad ×0.6 on the idle head noise)
- **Layering:** the emotion sits on top of the state expression and scales it down to 50% at full
  intensity. So "Happy while Listening" reads as happy but still attentive.
- **Cross-fades:** the face rises in 0.25 s and relaxes in 0.4 s. Head carriage and gaze move with a 0.4 s
  time constant. Switching emotions, including back to Neutral, never jumps.
- **Sources:**
  - `setEmotion(emotion, intensity)`
  - `SpeakOptions.emotion`, restored after speech (existing)
  - **timed `EmotionCue`s** in `AvatarSpeechResult.emotions`, new
- **Emotion cues:** applied when the **audio clock** reaches each cue (polled every 20 ms), not by wall time.
  So they stay in sync through buffering and pauses. Cues are sorted, ignored when
  `enableEmotions = false`, and the emotion from before the speech is restored afterwards.
- **While speaking:** smile, frown and dimple shapes now keep 80% of their (speaking-capped) weight under
  lip sync, so a happy avatar still smiles as it talks. Articulation shapes (jaw, press, pucker, funnel, …)
  are still fully owned by lip sync.

**Gestures (`avatar-core/internal/anim/GestureChannel` and the manager)**
- All 8 gestures have a procedural part:
  - **Nod:** two downward nods.
  - **HeadShake:** a decaying yaw swing.
  - **Greeting** and **Wave:** smile, brows and a head tilt.
  - **Point:** head and eyes turn aside.
  - **Shrug:** brows, mouth shrug and shoulders, using the chest joint.
  - **ThumbsUp:** smile, cheek squint and a nod.
  - **Explain:** beat-timed brows and head.
- **Envelope:** each gesture fades in over 0.25 s and out over its last 0.25 s. An interrupted or stopped
  gesture keeps fading out over 0.2 s while the next fades in, so there are no head snaps.
- **Nod and HeadShake suppress the idle head noise** (down to 15%) while they run, so the nod reads cleanly.
- **Arbitration** (priority, interruption, events) is unchanged from Phase 2. New: a gesture's duration
  is the **clip length** when the model has a clip, otherwise its nominal duration.

**Gesture clips (descriptor → renderer)**
- The model descriptor gets a `"clips"` map from gesture to glTF animation name, for example
  `{"wave": "Wave"}`. Unknown gesture keys are reported, as for blendshapes and joints.
- `ModelInfo.gestureClips` lists the gestures the GLB actually contains, with clip lengths in ms. A
  descriptor clip that's missing from the GLB is logged, and that gesture plays face/head only.
- The pose carries `clipGesture` and `clipTimeSec`. `FilamentRenderer` applies the clip through gltfio's
  `Animator` before the procedural joint overrides, so head, neck, eyes and chest stay procedural. When the
  clip ends or is interrupted, every node is restored to its load-time transform.

**Test head**
- It now has simple rigid **arms**: shoulder → elbow → hand nodes under Chest, no skinning.
- A 2.4 s **"Wave"** glTF clip raises the right arm forward and waves the forearm three times. The hand
  path was checked against the bust framing so it stays in view. The first and last keyframes equal the
  rest pose. The descriptor maps `wave` and `greeting` to it.
- The bust framing was widened slightly (distance 0.78 → 0.9) to fit the raised hand.

**Sample app**
- Emotion buttons for all 7 emotions, plus an intensity slider.
- Gesture buttons for all 8 gestures, plus Stop gesture.
- "Viseme demo + emotion cues" (Surprised, then Happy halfway through).
- The status line shows the emotion, the active gesture and the model's clips.

## Verification

| Check | Result |
|---|---|
| `./gradlew build` (assemble, unit tests, lint) | ✅ success, 0 lint errors. The library warnings are dependency-version notices (deliberate compileSdk-36 pins). The sample has i18n warnings on its debug-harness strings and a missing launcher icon. |
| JVM unit tests | ✅ **131/131** (core 111, ui 7, audio 9, filament 4). New: 13 emotion/gesture, 3 manager (cue timing and restore, cues disabled, clip-length duration), 1 descriptor clips. One lip sync test was updated for the smile-keep rule. |
| `:avatar-renderer-filament:connectedDebugAndroidTest` on **Pixel 7** (Android 16) | ✅ **5/5**. New: the clip probe reports Wave and Greeting at 2400 ms. The clip moves the arm on the expected side, the clip time moves the forearm, and after the clip the image matches the rest image again (premultiplied diff < 0.3%). |
| `:avatar-audio:connectedDebugAndroidTest` on Pixel 7 | ✅ **13/13**. New end-to-end test with the real AudioTrack engine and manager: Happy is applied 400–460 ms into the audio (cue at 400 ms), Surprised from 900 ms, and Neutral is restored after speech. |
| `:avatar-ui:connectedDebugAndroidTest` on Pixel 7 | ✅ 7/7 |
| Sample on Pixel 7 | ✅ `phase7_gestures_emotions_pixel7.png`, left to right: Wave (arm raised), after the wave (arm back at rest), Nod, Sad, Surprised, Excited, back to Neutral. During repeated waves with Excited active: 60 fps, main-thread frame cost **1.05–1.87 ms**, 0 janky frames (0.4% by the legacy metric), HWUI p99 10 ms. |

The new unit tests cover:
- **emotions:**
  - faces scale with intensity
  - Neutral returns to the baseline with no per-frame jumps in head, gaze or face
  - Sad head and gaze, and Surprised brows
  - the state face is halved by a full-intensity emotion
  - Excited head motion is livelier than Sad
- **gestures:**
  - envelope shape, including very short gestures
  - Nod pitch returns level, and HeadShake swings both ways
  - Nod suppresses idle head noise
  - an interruption cross-fades within twice the gesture's own per-frame speed
  - stop fades out
  - a clip is requested only when the model has one
  - every gesture keeps weights in 0..1 and ends neutral

Bugs found and fixed during this phase:
- **The emotion gaze snapped** on emotion changes: the new profile's gaze was multiplied by the old
  strength. Gaze is now smoothed like head carriage.
- **Gesture attack was too fast.** Point's 12° head turn over 0.15 s peaked at about 2° per frame on top of
  an interrupted shake. The attack is now 0.25 s (about 70°/s at peak).
- **Joint overrides landed on the wrong nodes once a clip had played** (found on device). gltfio's Animator
  commits a transform transaction that re-sorts Filament's `TransformManager`, so cached transform
  *instances* pointed at other nodes. The head rotation was being written to the right shoulder, which
  vanished, and restoring rest transforms moved the whole model. The renderer now keeps entities and
  resolves instances every frame.

## Placeholders (honest status)

- **The test head's arms and wave are a stand-in.** They are rigid segments with no skinning, made only
  to prove the clip pipeline (descriptor → probe → playback → restore). Only Wave/Greeting have a clip.
  Point, Shrug, ThumbsUp and Explain are head/face only, so no hands, on this model. A real rigged avatar
  needs its own clips named in its descriptor.
- **The emotion profiles and gesture curves are reasoned defaults.** No animator has tuned them, and they
  weren't checked against a real face. The test head has 18 of 52 ARKit shapes, so cheek squint, eye
  wide, frown and similar shapes are computed but invisible on it.

## Not done / known limitations

- **One clip at a time.** There's no cross-fade between clips, and no additive or partial-body layering.
  An interrupted clip snaps back to rest; clips are expected to end at rest. LLD §3.3 planned a 200 ms
  crossfade on an arms layer. Procedural parts do cross-fade.
- **Restoring rest writes every node's transform** when a clip ends. That's fine for small rigs but is
  O(nodes) once per clip end, which may need to be limited to animated nodes on large rigs.
- **Skinned (bone) clips aren't tested.** `updateBoneMatrices` is called, but the test head has no skin.
- **Gestures aren't queued.** A lower-priority gesture is dropped, as in Phase 2.
- **Emotion cue timing depends on a 20 ms poll** of the audio clock, measured at under 60 ms on device.
  That's fine for facial expressions, but too coarse to drive anything at viseme precision.
- Gesture timing is not driven by the clip's real playback rate: both run on animation time, and the
  manager's end timer uses wall time. They agree unless frames stall for long periods. The gesture's own
  envelope clamps at the end either way.
