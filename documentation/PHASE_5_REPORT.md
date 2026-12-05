# Phase 5 Report: Procedural animation

The avatar now moves on its own, and its face and head follow the behaviour state. Everything is
procedural Kotlin in `avatar-core` (engine-agnostic). Any renderer receives it through
`AvatarManager.poseSource`.

## What is implemented (real, tested)

**Animation pipeline (`avatar-core/internal/anim`)**
- `AnimationOrchestrator`: every frame it starts from a neutral pose and applies the channels in a fixed
  order: Breathing → Head → Expression → Eyes. It then clamps weights to 0..1.
  - It caches the pose per frame time, so two surfaces on the same vsync get the same pose and time
    advances once.
  - `dt` is clamped to 0.1 s (no jumps after a pause). A frame time that goes backwards gives `dt = 0`.
  - Main thread only, with no per-frame allocation. Everything is deterministic for a given seed, which
    makes it testable.
- **Breathing:** integrated phase on a new `chestPitch` (about ±0.9°, 0.20–0.32 Hz depending on state).
  It has a slight inhale/exhale asymmetry and a small counter-motion on the head so the gaze stays steady.
- **Head and neck:** smooth noise per axis (±3° yaw, ±2° pitch, ±1.5° roll) plus a held offset per state.
  Thinking looks up and aside, Listening tilts in attentively, Confused cocks the head, and Error drops the
  chin. Amplitude and speed are set per state, for example livelier while Speaking and calmer while
  Listening. 35% of the motion goes to the neck, the rest to the head. The motion fades in on start.
- **Eyes:**
  - Blinks: 2–6 s interval (3–7 s while Listening, more often while Thinking), 15% double blinks, and a
    120–180 ms curve with a fast close, short hold and slower open. The eyes dip slightly during a blink.
  - Saccades: fast jumps (30 ms time constant) every 0.5–2.5 s around a per-state focus point. Listening
    holds eye contact (±1.5°), and Thinking looks up and aside.
  - Gaze is written both as eye-joint angles and as ARKit `eyeLook*` weights, so models driven by bones
    or by blendshapes both follow it.
- **Expressions:** per-state target weights over the ARKit set (brows, eyes, cheeks, mouth) for Idle (slight
  resting smile), Listening, Thinking, Speaking, Happy, Confused and Error. Shapes rise with a 0.15 s time
  constant and relax with 0.3 s. Stopped animates as Idle.
- **Speaking mouth rule:** while Speaking, expression weight on mouth and jaw shapes is capped at 0.35, so
  lip sync (Phase 6) stays readable.

**Config**
- `enableIdleMotion = false` turns off breathing, head motion and gaze wander. Blinks and state expressions
  stay.
- New: `respectReducedMotion = true` (default). When Android's "Remove animations" setting is on
  (animator duration scale 0), wander is suppressed and breathing is halved. The setting is polled every
  2 s of animation time, not every frame.

**Renderer and asset**
- The Filament renderer applies `chestPitch` to the `chest` joint.
- The test head gained a `Chest` joint, pivoting low in the torso, and now has 5 joints.
- **Frame-cap fix:** the 60 fps cap gave **45 fps on 90 Hz panels** because it skipped every second vsync.
  The new `FrameCap` keeps the average rate by advancing the deadline by one interval each frame. Pixel 7
  now measures 60.0 fps. The Phase 4 report has been corrected.

**Sample app**
- State buttons: Idle, Listen, Think, Happy, Confused, Error (the reactions return to the base state
  after their hold time).
- Moving any slider overrides the animation. "Resume animation" clears the override.

## Verification

| Check | Result |
|---|---|
| `./gradlew build` (assemble, unit tests, lint) | ✅ success, 0 lint errors (same version-notice warnings as Phase 4) |
| JVM unit tests | ✅ 86/86. New: 14 animation tests, 1 manager pose-source test, 4 frame-cap tests. |
| `:avatar-renderer-filament:connectedDebugAndroidTest` on **Pixel 7** (Android 16) | ✅ 4/4 |
| `:avatar-ui:connectedDebugAndroidTest` on **Pixel 7** | ✅ 7/7 |
| Pixel 7, sample, animation running | ✅ 60.0 fps (600 frames / 10.0 s), main-thread frame cost 1.1–1.9 ms, 0 janky frames, HWUI p99 9 ms |
| Visual check on Pixel 7 | ✅ screenshots of all six states differ as designed (`phase5_states_pixel7.png`: Idle, Listening, Thinking / Happy, Confused, Error). An 8 s idle screen recording shows two blinks, 2.8 s apart. |

The animation unit tests cover:
- blink curve shape, and blink rate over 2 minutes (20–70 blinks), with full closure
- same seed gives the same result, and cross-fades are frame-rate independent (30 vs 120 fps)
- no per-frame jumps across state changes
- Thinking gaze and head offsets, and Listening eye contact
- reaction faces reached and released
- the speaking mouth cap
- idle motion disabled, and reduced motion (polling, breathing halved, no head wander)
- breathing range
- per-frame caching, dt clamp and time going backwards
- weights stay within 0..1 in every state
- noise is smooth and bounded

## Placeholders (honest status)

- The **test head has only 18 of the 52 ARKit shapes**: no frown, cheek, squint, wide-eye or eye-look
  shapes. The Error frown, the Happy cheek squint and blendshape-based gaze are computed but invisible
  on it. Eye bones still show gaze. A full ARKit model will show the complete expressions.
- **Speaking** can't be triggered from the sample yet, because Speaking follows audio playback (Phase 6).
  Its animation (livelier head, mouth cap) is covered by unit tests only.
- The motion values (amplitudes, intervals, expression weights) are reasoned defaults, not tuned against
  the final avatar or by an animator. They live in one place per channel so they're easy to adjust.

## Not done / known limitations

- `setEmotion` (emotion + intensity) doesn't change the face yet. Emotions layer on top of state
  expressions in **Phase 7**, together with gestures (nod and head-shake will pause the idle head noise).
- Lip sync isn't implemented (**Phase 6**). It must apply after `finish()`, so the speaking cap limits
  expressions but not lip sync.
- Clip-based body animation (glTF animations) isn't used. The test head has no clips, and gesture clips
  need a rigged model.
- Gaze isn't aimed at the real camera or the user's face. It's relative to straight ahead, which looks
  correct with the current front-facing framing.
