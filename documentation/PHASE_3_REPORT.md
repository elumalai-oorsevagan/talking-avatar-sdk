# Phase 3 Report — Floating avatar UI

Date: 2026-12-05 · Status: **complete** (built, unit-tested, instrumented-tested on the emulator, visually checked)

## What is implemented (real, tested)

New module **`avatar-ui`** (≈46 KB release AAR, no permissions, depends on `avatar-core`,
`androidx.core-ktx 1.17.0`, `androidx.lifecycle-runtime`).

| Feature | How | Verified by |
|---|---|---|
| `manager.attachTo(activity)` / `attachTo(container)` / `createAvatarView(context)` / `detachFrom(container)` | Extension functions; `attachTo` is idempotent (safe to call on every `onCreate`) | `attachToIsIdempotent` |
| dp sizes: presets 56/80/120/220 + any custom W×H (24–1024dp) | View sizes itself from `manager.layout`; animated resize (260 ms) | `customSizeTopStartAndExpandCollapse`, screenshots |
| Corners TopStart/TopEnd/BottomStart/BottomEnd (RTL aware) + custom margins | Pure placement math; translation relative to the parent's top-left, so it works in FrameLayout/ConstraintLayout/CoordinatorLayout/RelativeLayout | `AvatarPlacementTest` (7), `defaultSizeAndBottomEndCorner` |
| Keeps clear of status/nav bars, display cutout and the **keyboard** | WindowInsets (systemBars + cutout + IME), can be turned off | Placement tests; landscape screenshot (cutout) |
| Drag-and-drop with edge snap | Touch-slop drag, clamped to the parent; snaps to the nearest side; stored as `AvatarPosition.Absolute` in dp | `dragSnapsToNearestSideAndPersistsPosition`, emulator swipe |
| Expand / collapse | `manager.expand()/collapse()/toggleExpanded()`, animated; collapsed size remembered | instrumented test, screenshots |
| Survives Activity recreation and rotation | Layout state lives in the process-scoped manager | `recreate()` in drag test; rotation on emulator |
| Tap → `AvatarEvent.Clicked` + `onAvatarClick` | Click vs. drag decided by touch slop; `performClick` for accessibility | `tapDispatchesClick` |
| Transparent rendering, circle / rounded / unclipped shapes | `clipToOutline`; outline alpha 0 unless a shadow is wanted, so there's no rectangular background | screenshots |
| Styles | `AvatarViewStyle.Transparent` (default: nothing but the character) and `AvatarViewStyle.Bubble` (light backdrop + white ring + shadow, like the reference widget) | screenshots |
| State indicator ring | Listening (green, pulsing), Thinking (amber, pulsing), Speaking (blue), Error (red); pulses only while visible | screenshot (Listening) |
| Z-order inside the Activity | Added as the last child of the content root + `translationZ` (default 6dp). Dialogs/popups (separate windows) still appear above it | visual |
| Render gating for Phase 4 | `renderActive: StateFlow<Boolean>` = attached ∧ visible ∧ host lifecycle ≥ STARTED | `renderActiveFollowsLifecycle` |
| No Activity leak | Manager holds no view/Activity; view collectors are cancelled on detach | `activityIsNotLeakedAfterClose` |
| Accessibility | Content description, state description per state (`ViewCompat.setStateDescription`), click action | — (manual TalkBack check still to do) |

Test results:
- JVM unit tests across modules: **52/52 pass** (45 core + 7 placement).
- Instrumented tests (`avatar-ui`): **7/7 pass** on the Pixel_7_Pro_API_35 emulator (Android 15).
- On the **physical Pixel 7 they could not run**: the phone was locked with a secure lock screen,
  so the test Activity never resumed (4/7 failed for that reason alone). They need to be re-run with
  the phone unlocked.
- `assembleRelease`, `lintRelease`: no compiler warnings, lint clean.

New **`sample-app`** (Phase 3 harness): a mock host screen with the floating avatar plus buttons
for size, corner, expand, drag on/off, style and state, and an event log. It grows into the full
demo in Phase 8.

## Placeholders (honest status)

- The avatar shows a **2D grey head-and-shoulders silhouette** drawn on Canvas. It's a placeholder,
  **not** the avatar. `setRenderView(view)` is the hook a renderer (Phase 4) uses to replace it.
- `renderActive` is computed and tested, but nothing consumes it yet (renderer: Phase 4).

## Not done / known limitations

- The Pixel 7 run of the instrumented tests is pending (phone locked).
- No manual TalkBack pass yet.
- Snap is horizontal only (to the left or right side, keeping the vertical position). A
  snap-to-nearest-corner option could be added if wanted.
- If the parent shrinks (rotation), a dragged position is clamped into bounds rather than kept
  proportional.
- `BackgroundBehavior` (pause speech when the app goes to the background) still has no effect: it
  belongs with audio in Phase 6, using process-level lifecycle rather than per-view lifecycle.
- The reference's expanded **chat panel** (header, close button, message input) isn't part of the
  SDK view. Expanded is a larger avatar. See TD-11.
- Build: `androidx.core 1.19` was rejected because it forces consumers to compileSdk 37; pinned to
  1.17.0 so host apps can stay on compileSdk 36.
