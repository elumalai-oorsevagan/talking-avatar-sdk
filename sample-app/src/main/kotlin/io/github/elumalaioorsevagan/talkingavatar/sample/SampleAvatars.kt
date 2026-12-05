package io.github.elumalaioorsevagan.talkingavatar.sample

import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarPreset
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource

/**
 * Avatar presets for the sample's picker. Both use the procedural test head (tools/testhead): the
 * second descriptor defaults to the bun hairstyle, and the presets differ only in appearance parameters.
 * A real app lists its own GLB avatars here.
 */
internal object SampleAvatars {
    private val testHead = AvatarModelSource.Asset("avatars/testhead/testhead.avatar.json")
    private val testHeadAlt = AvatarModelSource.Asset("avatars/testhead/testhead-alt.avatar.json")

    val presets: List<AvatarPreset> = listOf(
        AvatarPreset("default", "Default", testHead),
        AvatarPreset(
            "copper", "Copper bun", testHeadAlt,
            AvatarAppearance(skinColor = 0xFFF1C27D.toInt(), hairColor = 0xFFC2521F.toInt(), outfitColor = 0xFF8E8E93.toInt()),
        ),
        AvatarPreset(
            "silver", "Silver", testHead,
            AvatarAppearance(skinColor = 0xFF8D5524.toInt(), hairColor = 0xFFD8D8DC.toInt(), outfitColor = 0xFFD9472B.toInt(), shapes = mapOf("faceWidth" to 0.6f)),
        ),
    )
}
