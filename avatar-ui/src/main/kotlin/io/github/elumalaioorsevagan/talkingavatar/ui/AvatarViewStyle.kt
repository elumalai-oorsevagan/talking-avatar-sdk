package io.github.elumalaioorsevagan.talkingavatar.ui

import android.graphics.Color
import androidx.annotation.ColorInt

/** Clip shape of the floating avatar. */
public sealed interface AvatarShape {
    public data object Circle : AvatarShape
    public data class RoundedRect(val radiusDp: Float) : AvatarShape
    /** No clipping: the renderer's own transparency defines the silhouette. */
    public data object None : AvatarShape
}

/**
 * State ring drawn around the avatar edge. `null` colours mean "no ring for that state".
 * Listening and Thinking pulse when [pulse] is true.
 */
public data class IndicatorStyle(
    @param:ColorInt val listeningColor: Int? = 0xFF2ECC71.toInt(),
    @param:ColorInt val thinkingColor: Int? = 0xFFF5A623.toInt(),
    @param:ColorInt val speakingColor: Int? = 0xFF4A7BFF.toInt(),
    @param:ColorInt val errorColor: Int? = 0xFFE74C3C.toInt(),
    val widthDp: Float = 3f,
    val pulse: Boolean = true,
)

/**
 * Visual style of [FloatingAvatarView].
 *
 * The default is fully transparent (only the character is visible, no shadow, no border).
 * [Bubble] is a FAB-like look: light backdrop, white ring, soft shadow.
 */
public data class AvatarViewStyle(
    val shape: AvatarShape = AvatarShape.Circle,
    @param:ColorInt val backgroundColor: Int = Color.TRANSPARENT,
    @param:ColorInt val borderColor: Int = Color.TRANSPARENT,
    val borderWidthDp: Float = 0f,
    val castShadow: Boolean = false,
    /** Z elevation inside the parent. Raises the avatar above sibling views even without a shadow. */
    val elevationDp: Float = 6f,
    val indicator: IndicatorStyle? = IndicatorStyle(),
) {
    init {
        require(borderWidthDp >= 0f) { "borderWidthDp must be >= 0" }
        require(elevationDp >= 0f) { "elevationDp must be >= 0" }
    }

    public companion object {
        public val Transparent: AvatarViewStyle = AvatarViewStyle()

        public val Bubble: AvatarViewStyle = AvatarViewStyle(
            backgroundColor = 0xFFE8EEF5.toInt(),
            borderColor = Color.WHITE,
            borderWidthDp = 2f,
            castShadow = true,
        )
    }
}
