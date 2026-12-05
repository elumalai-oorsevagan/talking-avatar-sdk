# Authoring an avatar model

The SDK doesn't ship a product avatar. A host provides a **GLB** (binary glTF 2.0) plus a small JSON
**descriptor** that tells the SDK which morph targets, nodes and animations to drive. This page is the
contract between the model and the SDK's Filament renderer. The project's procedural test head
(`tools/testhead/generate_test_head.py`, output in `sample-app/src/main/assets/avatars/testhead/`) is a
working, minimal example, not a quality reference.

## Files

```
assets/avatars/me/
  me.avatar.json      descriptor (pass this path to AvatarModelSource.Asset)
  me.glb              model; "model" in the descriptor is resolved relative to the descriptor
```

Load it with `AvatarModelSource.Asset("avatars/me/me.avatar.json")` or, for a downloaded model,
`AvatarModelSource.LocalFile(File(dir, "me.avatar.json"))`.

## Descriptor

```json
{
  "name": "Me",
  "model": "me.glb",
  "license": "CC-BY-4.0, Jane Artist (optional; surfaced in ModelInfo.license)",
  "blendshapes": { "jawOpen": "Jaw_Open", "mouthClose": "Mouth_Close", "eyeBlinkLeft": "Blink_L" },
  "joints":      { "head": "Head", "neck": "Neck", "chest": "Spine2", "leftEye": "Eye_L", "rightEye": "Eye_R" },
  "clips":       { "wave": "Wave", "greeting": "Wave", "shrug": "Shrug" },
  "framing": {
    "head": { "target": [0, 1.62, 0], "distance": 0.52, "fov": 30 },
    "bust": { "target": [0, 1.50, 0], "distance": 0.90, "fov": 30 }
  }
}
```

| Key | Required | Meaning |
|---|---|---|
| `name` | yes | Display name (`ModelInfo.name`) |
| `model` | yes | GLB path relative to the descriptor |
| `license` | no | Free text, reported in `ModelInfo.license` |
| `blendshapes` | no* | ARKit shape name → morph target name in the GLB |
| `joints` | no* | SDK joint key → node name in the GLB |
| `clips` | no | Gesture key → glTF animation name |
| `framing.head` | yes | Camera for small sizes (largest side ≤ 120 dp) |
| `framing.bust` | no | Camera for larger/expanded sizes; falls back to `head` |

\* The model must provide at least the `head` joint or one mapped blendshape, or loading fails with
`ModelInvalid`. Unknown keys don't fail: they're logged as warnings and listed in
`AvatarModelDescriptor.unknownKeys`. Joints or blendshapes mapped in the descriptor but absent from the
GLB are logged and left out of `ModelInfo`.

### Blendshapes

Keys are the 52 **ARKit** blendshape names (`jawOpen`, `mouthClose`, `mouthFunnel`, `mouthPucker`,
`mouthPressLeft`, `eyeBlinkLeft`, `browInnerUp`, …; see `Blendshape.arkitName`). Values are the morph
target names in your GLB, so a rig with its own naming needs no renaming. Weights are 0..1.

What lip sync and expressions need, in order of importance:

1. **Mouth and jaw:** `jawOpen`, `mouthClose`, `mouthPressLeft/Right`, `mouthFunnel`, `mouthPucker`,
   `mouthStretchLeft/Right`, `mouthRollLower`, `mouthRollUpper`, `mouthShrugUpper/Lower`,
   `mouthUpperUpLeft/Right`, `mouthLowerDownLeft/Right`. P/B/M closures are driven mainly by
   `mouthPressLeft/Right` (0.6) with `mouthRollLower/Upper` and the jaw near 0, so **`mouthPress*` must
   fully seal the lips** on a closed jaw. F/V uses `mouthRollLower` and `mouthUpperUp*`.
2. **Blink and brows:** `eyeBlinkLeft/Right`, `browInnerUp`, `browDownLeft/Right`, `browOuterUpLeft/Right`.
3. **Emotion:** `mouthSmileLeft/Right`, `mouthFrownLeft/Right`, `mouthDimpleLeft/Right`,
   `cheekSquintLeft/Right`, `eyeWideLeft/Right`, `eyeSquintLeft/Right`, `noseSneerLeft/Right`.

Missing shapes are simply not shown. The test head has 18 of the 52, which is why some emotions look
flat on it.

`jawOpen` should open the mouth by itself. `mouthClose` is authored ARKit-style: it closes the lips
**against** an open jaw, so `jawOpen 1 + mouthClose 1` gives closed lips with a dropped jaw.

### Joints

| Key | Driven by |
|---|---|
| `head` | Head yaw/pitch/roll: idle motion, emotions, nod, shake, gestures |
| `neck` | A share of head yaw/pitch |
| `chest` | Breathing and shrug (pitch) |
| `leftEye`, `rightEye` | Gaze (yaw/pitch) |

Rules:
- The SDK writes `local = rest × rotation` every frame, where `rest` is the node's local transform at load.
  The rotation is in the node's **own axes**, so at rest each driven node should have **+Y up and +Z forward**
  (the glTF convention: the avatar faces +Z). A joint with a rolled or rotated rest frame turns around the
  wrong axis.
- Yaw > 0 turns towards the avatar's left (+X), pitch > 0 looks up, roll > 0 tilts towards the left shoulder.
- Eyes need to be separate nodes (or bones) pivoting at the eyeball centre.
- Nodes may be plain nodes or skin joints. Skinned meshes are supported by gltfio, but **skinned clips
  haven't been tested on a real rig** (the test head is rigid).

### Gesture clips

Keys are gesture names with a lowercase first letter: `greeting`, `wave`, `nod`, `headShake`, `point`,
`shrug`, `thumbsUp`, `explain` (`AvatarModelDescriptor.gestureKey`). Values are glTF animation names. Two
gestures may share one clip.

Every gesture also has a **procedural** head/face part, so it reads without a clip. A clip adds body and
arm motion.

Clip rules:
- **Start and end at the rest pose.** There's one clip at a time and no cross-fade between clips. When a
  clip ends or is interrupted, every node snaps back to its load-time transform.
- **Head, neck, eye and chest nodes are procedural and win.** Channels on those nodes are overwritten.
  Animate shoulders, arms and hands.
- **Keep translation channels constant** (or omit them) except on intended nodes. Animating a root
  translation moves the whole avatar out of the framing.
- The gesture lasts as long as the clip (`ModelInfo.gestureClips` reports the length in ms). Keep clips
  short, 1–3 s.
- Make sure the motion stays inside the `bust` framing (and `head`, if the gesture can play at small sizes).
- A clip named in the descriptor but missing from the GLB is logged. That gesture plays procedurally only.

### Appearance (optional)

This section declares what `AvatarManager.setAppearance` can change:

```json
"appearance": {
  "colors":  { "skin": ["Skin"], "hair": ["Hair", "Brows"], "eyes": ["Iris"], "outfit": ["Shirt"], "lips": ["Lips"] },
  "shapes":  { "faceWidth": "Face_Wide" },
  "options": {
    "hairStyle": { "default": "short", "variants": { "short": ["HairShort"], "bun": ["HairBun"], "none": [] } }
  }
}
```

| Key | Meaning |
|---|---|
| `colors` | Colour slot → glTF **material** names. `skin`, `hair`, `eyes` and `outfit` back the named `AvatarAppearance` fields; any other name works through `colors`. |
| `shapes` | Shape slider → **morph target** name. The value 0..1 is a constant morph weight, added on top of animation. |
| `options` | Variant group → `default` plus `variants`. Each variant maps to the **node** names it shows; nodes of the other variants in the group are hidden, together with their children. An empty list means "nothing" (for example, no hair). A missing `default` uses the first variant alphabetically. |

How colours and textures interact:
- A colour replaces the material's `baseColorFactor` (sRGB in, linear in the shader). Alpha is kept.
- The base-colour texture multiplies it. For full colour control, author hair, eyes and outfit with **neutral (white or greyscale) albedo textures** and carry the detail in roughness and normal maps. A fully coloured skin texture only gets tinted.
- `AvatarAppearance.Default` restores the authored factors.

Validation:
- Materials, morph targets or nodes named here but absent from the GLB are logged and dropped from `ModelInfo.appearance`.
- A `default` that isn't one of the variants fails loading with `ModelInvalid`.

Several looks can share one GLB. Write one descriptor per default look (for example `alex.avatar.json` and `alex-bun.avatar.json`), or keep one descriptor and switch with `options`.

### Framing

Each preset is a camera: it looks at `target` (model space, metres) from `distance` metres along +Z, with
a vertical field of view of `fov` degrees (default 30). The renderer picks `head` when the view's larger side
is at most 120 dp, else `bust`.

Tune them by eye in the sample app's controls screen (sizes 56–220 dp and Expanded). The face should fill
the circle at Small, and the hands of your widest clip should stay visible at Expanded.

## Getting a realistic avatar

Photoreal digital humans are assets, not code. Typical routes:
- a character creator that exports glTF/FBX with ARKit-compatible face blendshapes (convert FBX to GLB in Blender)
- a scanned or artist-made head
- a commissioned model

Requirements:
- The model needs the ARKit blendshapes (at least `jawOpen` and `mouthClose`, ideally all 52) for good lip sync.
- **Check each tool's licence before you ship.** Some creators forbid redistributing their exports inside an app, or require a paid tier.
- Split hair, eyes and clothing into separate materials (and hairstyle variants into separate nodes) so the appearance parameters can drive them.

## Model guidelines

- **Format:** GLB, glTF 2.0, metallic-roughness PBR. Textures embedded. KTX2/Basis and Draco compression
  weren't tested with the bundled gltfio build.
- **Units and orientation:** metres, Y up, facing +Z.
- **Budget (suggested; not measured on low-end devices):** under about 50k triangles, 1–2 materials for the
  head, 2k textures at most, GLB under 10 MB. The renderer draws on the main thread's Choreographer
  callback; the test head costs about 1–2 ms per frame on a Pixel 7.
- **Transparency:** the view is transparent. Avoid geometry or background planes behind the avatar;
  anything rendered shows over the host's content.
- **Licence:** you need the right to redistribute the model inside your app. Put the licence text in
  `license`.

## Checking a model

1. Point the sample app's `SampleApp` at your descriptor (`AvatarModelSource.Asset(...)`) and run it.
2. Watch the log (`AvatarLogger.Logcat`) for "Model lacks joints", "Descriptor has unknown keys" and missing
   clips.
3. `RendererState.Ready(model)` lists `supportedBlendshapes`, `supportedJoints` and `gestureClips`. The
   sample's status line shows the clips.
4. Play the bundled `sample:demo` clip with the debug panel on: P/B/M closures should show as measured (not
   missed). If they're missed, `mouthClose`/`mouthPress*` or `jawOpen` are missing or too weak.
5. Try every emotion and gesture at Small and Expanded.
