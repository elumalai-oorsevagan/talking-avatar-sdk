package io.github.elumalaioorsevagan.talkingavatar

import androidx.annotation.ColorInt
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource

/**
 * How the current avatar looks: colours, face-shape sliders and variant options (hairstyle, outfit, …).
 * Change it at any time with [AvatarManager.setAppearance]. Which parameters a model supports comes from
 * the `"appearance"` section of its descriptor; `ModelInfo.appearance` lists them once the model is loaded.
 * Parameters the model doesn't have are ignored (and logged).
 *
 * ```kotlin
 * manager.setAppearance(AvatarAppearance(
 *     skinColor = 0xFFC68642.toInt(),
 *     hairColor = 0xFF2B1B10.toInt(),
 *     shapes = mapOf("faceWidth" to 0.4f),
 *     options = mapOf("hairStyle" to "bun"),
 * ))
 * ```
 *
 * Colours replace the material's base colour (sRGB, alpha ignored) and multiply its texture, so a slot
 * authored with a neutral/greyscale texture can take any colour; a fully textured skin gets a tint.
 * `null` keeps the model's own colour.
 *
 * @property skinColor colour slot [SKIN]
 * @property hairColor colour slot [HAIR]
 * @property eyeColor colour slot [EYES] (iris)
 * @property outfitColor colour slot [OUTFIT]
 * @property colors any colour slot by name (for example `"lips"`, `"accessory"`); wins over the fields above
 * @property shapes face/body shape sliders by name, 0..1 (morph targets named in the descriptor)
 * @property options variant group → chosen variant, for example `"hairStyle" to "bun"`; unset groups use the
 *   descriptor's default variant
 */
public data class AvatarAppearance(
    @param:ColorInt val skinColor: Int? = null,
    @param:ColorInt val hairColor: Int? = null,
    @param:ColorInt val eyeColor: Int? = null,
    @param:ColorInt val outfitColor: Int? = null,
    val colors: Map<String, Int> = emptyMap(),
    val shapes: Map<String, Float> = emptyMap(),
    val options: Map<String, String> = emptyMap(),
) {
    /** Every colour slot that has a colour: the named fields merged with [colors]. */
    public fun resolvedColors(): Map<String, Int> = buildMap {
        skinColor?.let { put(SKIN, it) }
        hairColor?.let { put(HAIR, it) }
        eyeColor?.let { put(EYES, it) }
        outfitColor?.let { put(OUTFIT, it) }
        putAll(colors)
    }

    public companion object {
        /** The model as authored. */
        @JvmField public val Default: AvatarAppearance = AvatarAppearance()

        public const val SKIN: String = "skin"
        public const val HAIR: String = "hair"
        public const val EYES: String = "eyes"
        public const val OUTFIT: String = "outfit"
    }
}

/**
 * A ready-made look: a model plus an appearance, for avatar pickers and catalogs.
 * Apply with [AvatarManager.setAvatar].
 */
public data class AvatarPreset(
    val id: String,
    val name: String,
    val model: AvatarModelSource,
    val appearance: AvatarAppearance = AvatarAppearance.Default,
)
