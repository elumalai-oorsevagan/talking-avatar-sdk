# Phase 4 Report: Rendering engine (hybrid, on-device part)

Decision: **Hybrid** (TD-11). An on-device Filament avatar is always present in the bubble. A
cloud-streamed photoreal avatar can replace it when expanded. Phase 4 delivers the real on-device
renderer and the hybrid plumbing. The photoreal stream client is **not** implemented (see
"Not done").

## What is implemented (real, tested)

**Renderer SPI (`avatar-core/render`)**
- `AvatarRenderer` / `AvatarRenderSurface` / `RendererState` (Idle → Loading → Ready(ModelInfo) | Failed).
- Engine-agnostic `AvatarPose`: 52 ARKit blendshapes plus head, neck and eye angles, and the `AvatarPoseSource` hook.
- `AvatarModelSource` (Default / Asset / LocalFile) plus the JSON model descriptor. The descriptor maps canonical
  names to the model's morph targets and nodes, and holds framing presets ("head" ≤ 120 dp, "bust" above).
- The manager owns the renderer for the whole process. It emits `Initialized` / `Error` events and
  exposes `rendererState`.

**Filament renderer (`avatar-renderer-filament`)**: Filament/gltfio 1.75.1
- Loads GLB from assets or a file, off the main thread. Requires GLES 3 (reports
  `UnsupportedDevice` otherwise). Errors map to `ModelNotFound` / `ModelInvalid` / `RendererInitFailed`.
- Transparent `TextureView` surface (UiHelper non-opaque, translucent blend, transparent clear), MSAA 4×,
  two directional lights plus SH ambient. The camera framing comes from the descriptor and switches head ↔ bust
  with the view size.
- Each frame applies the pose: morph weights and joint rotations (rest × rotation) for Head, Neck and Eyes.
- Choreographer loop that runs only while the view is attached, visible and STARTED (`renderActive`),
  with a frame cap (default 60 fps).
- **Adaptive main-thread throttle (new).** The renderer measures the main-thread cost of each frame. If the
  average over 30 frames is above 6 ms, it doubles the frame interval (up to ×8). It recovers only after
  5 consecutive cheap windows. This keeps a slow GPU from starving the host app's UI thread.
- Swap-chain race fixed: the native window could arrive before or after the engine was ready.
- `debugBackground` option (opaque magenta clear) for diagnosing compositing problems.

**Test head (`tools/testhead/generate_test_head.py`)**
- A pure-Python, project-owned procedural GLB (285 KB): head, neck, torso, eyes, brows, mouth.
- 18 morph targets (11 mouth, 2 blink, 5 brow) and 4 joints. No third-party assets.

**Hybrid plumbing**
- `AvatarStreamSession` / `Provider` SPI and `StreamPolicy`.
- `HybridStreamController`:
  - connects on expand, but switches presentation to `Stream` only once the stream is Live
  - disconnects 30 s after collapse or going invisible, so a rotation doesn't drop the session
  - has a 60 s connect timeout, after which it stays on-device and reports the failure once
- `FloatingAvatarView` layers the stream view over the Filament surface and pauses Filament while the
  stream is shown.

**Sample app**
- Uses Filament plus the test head. The status line shows renderer state and model info.
- Pose-debug sliders drive the pose through `setDebugPoseOverride` (`@AvatarDebugApi`).
- Fixed: the sample no longer re-calls `initialize()` with a default config (it was causing a warning).

## Verification

| Check | Result |
|---|---|
| `./gradlew build` (assemble, unit tests, lint) | ✅ success, 0 lint errors (warnings are version notices for deliberate compileSdk-36 pins, plus a missing sample icon) |
| JVM unit tests | ✅ 67/67 (core: state machine, gestures, visemes, manager incl. renderer + hybrid, stream controller, descriptor; ui: placement) |
| `:avatar-renderer-filament:connectedDebugAndroidTest` (emulator, API 35) | ✅ 4/4 |
| `:avatar-renderer-filament:connectedDebugAndroidTest` (**Pixel 7**, real GPU) | ✅ 4/4 |
| `:avatar-ui:connectedDebugAndroidTest` (emulator and **Pixel 7**) | ✅ 7/7 on both |
| Sample on Pixel 7 | ✅ cold start 0.5 s, first frame right away, ~45 fps (**correction, Phase 5:** reported as 60 fps here at first; the frame cap skipped every second vsync on the 90 Hz panel. Fixed in Phase 5, now 60 fps), avg main-thread frame cost **1.24 ms** (throttle stays ×1), 1 janky frame in 1029 (0.1%), HWUI p90 8 ms. Jaw and head-yaw sliders visibly move the head. |
| Visual check in the sample (emulator screenshots) | ✅ head renders in the 80 dp bubble with a transparent background. Expanding to 220 dp switches to bust framing (shoulders visible). |

The renderer instrumented tests (`FilamentRendererTest`) check:
- The test head loads to `Ready` with 18 blendshapes, including JawOpen and EyeBlinkLeft, and the Head joint.
- A missing model fails with `ModelNotFound`.
- Pixel checks:
  - the frame corner is transparent and the face is opaque
  - `jawOpen = 1` changes the image
  - head yaw 30° changes the image
  - resetting the pose returns to the neutral image (premultiplied-RGBA diff)
- An inactive surface stops producing frames, and calling `release()` twice is safe.

## Placeholders (honest status)

- **The avatar model is a procedural test head, not the product avatar.** It's deliberately simple, so it
  can prove the pipeline (morphs, joints, framing, transparency). A licensed, rigged human GLB with ARKit
  blendshapes is required. Dropping one in needs only a GLB plus a descriptor JSON.
- **There's no real stream provider.** `AvatarStreamSession` has only a test fake. The photoreal mode
  (like the reference) needs a WebRTC / Pixel Streaming client plus a backend (StreamPixel or a
  self-hosted Unreal project), which only you can provide.
- Nothing animates the pose yet without the sliders: no idle motion, blinking or lip sync. That's Phases 5–7.
- The 2D silhouette still appears while the renderer is loading, when it has failed, or when no renderer is
  configured. That's an intended fallback, not the avatar.

## Not done / known limitations

- Only one real device has been tested (Pixel 7, Android 16). On the software-GPU emulator
  (SwiftShader), start-up is slow (first frame 20–30 s) and the system raised ANRs. The adaptive throttle
  reduced this, and the last runs showed no ANR. Low-end GPUs haven't been measured.
- **APK size:** Filament plus gltfio add about 6 MB of native code per ABI (arm64: 3.15 + 2.84 MB). A universal
  APK carries 23.6 MB across 4 ABIs. Host apps should use App Bundles or ABI splits.
- Filament is pinned to 1.75.1 because 1.76+ require compileSdk 37.
- Test assets are duplicated in `avatar-renderer-filament/src/androidTest/assets`. The AGP 9 DSL wouldn't
  accept adding the sample's asset directory as an extra source dir.
- Rendering runs on the main thread (Filament's Java API, with GPU work on Filament's own thread). The
  throttle limits the impact, but a dedicated render thread could be considered if real devices show jank.
- The stream presentation's cross-fade and policy are covered by unit tests with a fake session only.
