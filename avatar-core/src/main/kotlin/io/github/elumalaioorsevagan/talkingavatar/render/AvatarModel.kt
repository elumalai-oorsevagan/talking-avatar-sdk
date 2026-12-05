package io.github.elumalaioorsevagan.talkingavatar.render

import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture

import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Where to load the avatar from. Every model is a GLB plus a JSON descriptor (see
 * [AvatarModelDescriptor]); paths point at the descriptor.
 */
public sealed interface AvatarModelSource {
    /** The model bundled by the `avatar-model-default` module (not available yet). */
    public data object Default : AvatarModelSource

    /** Descriptor in the app's assets, for example `avatars/testhead/testhead.avatar.json`. */
    public data class Asset(val descriptorPath: String) : AvatarModelSource

    /** Descriptor on disk (for downloaded models). The GLB path is resolved next to it. */
    public data class LocalFile(val descriptor: File) : AvatarModelSource
}

/** Camera framing: look at [target] (model space, metres) from [distance] along +Z. */
public data class FramingPreset(
    val targetX: Float,
    val targetY: Float,
    val targetZ: Float,
    val distance: Float,
    val fovDegrees: Float = 30f,
)

/**
 * Maps a model to the SDK's canonical rig. JSON format:
 * ```json
 * {
 *   "name": "Test head", "model": "testhead.glb", "license": "…",
 *   "blendshapes": { "jawOpen": "Mouth_Open" },
 *   "joints": { "head": "Head", "leftEye": "EyeL" },
 *   "framing": { "head": { "target": [0, 0.15, 0], "distance": 0.45, "fov": 30 } },
 *   "appearance": {
 *     "colors":  { "skin": ["Skin_Mat"], "hair": ["Hair_Mat", "Brow_Mat"], "eyes": ["Iris_Mat"], "outfit": ["Shirt_Mat"] },
 *     "shapes":  { "faceWidth": "Face_Wide" },
 *     "options": { "hairStyle": { "default": "short", "variants": { "short": ["Hair_Short"], "bun": ["Hair_Bun"] } } }
 *   }
 * }
 * ```
 * Framing keys: `head` (small sizes) and `bust` (expanded); `head` is required. `appearance` is optional:
 * colour slot → material names, shape name → morph target name, option group → variants of node names.
 */
public data class AvatarModelDescriptor(
    val name: String,
    val modelPath: String,
    val license: String?,
    val blendshapes: Map<Blendshape, String>,
    val joints: Map<AvatarJoint, String>,
    val framing: Map<String, FramingPreset>,
    /** Canonical names in the JSON that aren't known blendshapes/joints (reported, not fatal). */
    val unknownKeys: List<String> = emptyList(),
    /** Gesture → glTF animation name, e.g. `"wave": "Gesture_Wave"`. Keys are [gestureKey]s. */
    val clips: Map<AvatarGesture, String> = emptyMap(),
    /** What [io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance] can change on this model. */
    val appearance: AppearanceSlots = AppearanceSlots(),
) {
    public companion object {
        public const val FRAMING_HEAD: String = "head"
        public const val FRAMING_BUST: String = "bust"

        /** Descriptor key for a gesture: its name with a lowercase first letter (`wave`, `thumbsUp`). */
        public fun gestureKey(gesture: AvatarGesture): String = gesture.name.replaceFirstChar { it.lowercaseChar() }

        /** @throws IllegalArgumentException when required fields are missing or malformed */
        public fun parse(json: String): AvatarModelDescriptor {
            val root = try {
                JSONObject(json)
            } catch (e: JSONException) {
                throw IllegalArgumentException("Avatar descriptor is not valid JSON: ${e.message}", e)
            }
            fun req(key: String): String =
                root.optString(key).takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Avatar descriptor needs \"$key\"")

            val unknown = mutableListOf<String>()
            val shapes = mutableMapOf<Blendshape, String>()
            root.optJSONObject("blendshapes")?.let { obj ->
                obj.keys().forEach { k ->
                    val shape = Blendshape.fromArkitName(k)
                    if (shape == null) unknown += "blendshapes.$k" else shapes[shape] = obj.getString(k)
                }
            }
            val joints = mutableMapOf<AvatarJoint, String>()
            root.optJSONObject("joints")?.let { obj ->
                obj.keys().forEach { k ->
                    val joint = AvatarJoint.fromKey(k)
                    if (joint == null) unknown += "joints.$k" else joints[joint] = obj.getString(k)
                }
            }
            val clips = mutableMapOf<AvatarGesture, String>()
            root.optJSONObject("clips")?.let { obj ->
                obj.keys().forEach { k ->
                    val gesture = AvatarGesture.entries.firstOrNull { gestureKey(it) == k }
                    if (gesture == null) unknown += "clips.$k" else clips[gesture] = obj.getString(k)
                }
            }
            val framing = mutableMapOf<String, FramingPreset>()
            root.optJSONObject("framing")?.let { obj ->
                obj.keys().forEach { k ->
                    val f = obj.getJSONObject(k)
                    val t = f.optJSONArray("target") ?: throw IllegalArgumentException("framing.$k needs \"target\": [x, y, z]")
                    require(t.length() == 3) { "framing.$k.target must have 3 numbers" }
                    framing[k] = FramingPreset(
                        t.getDouble(0).toFloat(), t.getDouble(1).toFloat(), t.getDouble(2).toFloat(),
                        f.getDouble("distance").toFloat(),
                        f.optDouble("fov", 30.0).toFloat(),
                    )
                }
            }
            require(FRAMING_HEAD in framing) { "Avatar descriptor needs framing.\"$FRAMING_HEAD\"" }
            val appearance = root.optJSONObject("appearance")?.let(::parseAppearance) ?: AppearanceSlots()
            return AvatarModelDescriptor(
                name = req("name"),
                modelPath = req("model"),
                license = root.optString("license").ifBlank { null },
                blendshapes = shapes,
                joints = joints,
                framing = framing,
                unknownKeys = unknown,
                clips = clips,
                appearance = appearance,
            )
        }

        private fun parseAppearance(obj: JSONObject): AppearanceSlots {
            fun names(arr: org.json.JSONArray?, where: String): List<String> {
                requireNotNull(arr) { "appearance.$where must be an array of names" }
                return List(arr.length()) { arr.getString(it) }
            }
            val colors = obj.optJSONObject("colors")?.let { c -> c.keys().asSequence().associateWith { names(c.optJSONArray(it), "colors.$it") } }.orEmpty()
            val shapes = obj.optJSONObject("shapes")?.let { s -> s.keys().asSequence().associateWith { s.getString(it) } }.orEmpty()
            val options = obj.optJSONObject("options")?.let { o ->
                o.keys().asSequence().associateWith { group ->
                    val g = o.getJSONObject(group)
                    val v = g.optJSONObject("variants") ?: throw IllegalArgumentException("appearance.options.$group needs \"variants\"")
                    val variants = v.keys().asSequence().associateWith { names(v.optJSONArray(it), "options.$group.variants.$it") }
                    require(variants.isNotEmpty()) { "appearance.options.$group has no variants" }
                    val default = g.optString("default").ifBlank { variants.keys.sorted().first() }
                    require(default in variants) { "appearance.options.$group.default '$default' is not a variant" }
                    AppearanceOption(default, variants)
                }
            }.orEmpty()
            return AppearanceSlots(colors, shapes, options)
        }
    }

    /** `bust` for sizes above [headMaxDp] if available, otherwise `head`. */
    public fun framingFor(widthDp: Int, heightDp: Int, headMaxDp: Int = 120): FramingPreset =
        (if (maxOf(widthDp, heightDp) > headMaxDp) framing[FRAMING_BUST] else null) ?: framing.getValue(FRAMING_HEAD)
}

/**
 * The appearance parameters a model offers (descriptor `"appearance"`); in `ModelInfo` it lists only the
 * ones the GLB actually contains.
 *
 * @property colors colour slot → glTF material names
 * @property shapes shape slider → morph target name
 * @property options variant group → its variants
 */
public data class AppearanceSlots(
    val colors: Map<String, List<String>> = emptyMap(),
    val shapes: Map<String, String> = emptyMap(),
    val options: Map<String, AppearanceOption> = emptyMap(),
)

/** A variant group such as hairstyle: each variant names the glTF nodes shown when it's chosen. */
public data class AppearanceOption(
    val default: String,
    val variants: Map<String, List<String>>,
)
