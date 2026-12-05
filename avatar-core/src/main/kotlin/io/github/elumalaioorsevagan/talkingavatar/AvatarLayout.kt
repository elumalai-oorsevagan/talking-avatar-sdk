package io.github.elumalaioorsevagan.talkingavatar

/**
 * Avatar view size in dp. The companion presets are defaults, not limits: any size in
 * [MIN_DP]..[MAX_DP] is allowed.
 */
public data class AvatarSize(val widthDp: Int, val heightDp: Int) {
    init {
        require(widthDp in MIN_DP..MAX_DP) { "widthDp must be in $MIN_DP..$MAX_DP, was $widthDp" }
        require(heightDp in MIN_DP..MAX_DP) { "heightDp must be in $MIN_DP..$MAX_DP, was $heightDp" }
    }

    public companion object {
        public const val MIN_DP: Int = 24
        public const val MAX_DP: Int = 1024

        public val Small: AvatarSize = AvatarSize(56, 56)
        public val Medium: AvatarSize = AvatarSize(80, 80)
        public val Large: AvatarSize = AvatarSize(120, 120)
        public val Expanded: AvatarSize = AvatarSize(220, 220)
    }
}

/** Margins in dp, relative to the parent edges (start/end follow layout direction). */
public data class AvatarMargins(
    val startDp: Int = 16,
    val topDp: Int = 16,
    val endDp: Int = 16,
    val bottomDp: Int = 16,
) {
    init {
        require(startDp >= 0 && topDp >= 0 && endDp >= 0 && bottomDp >= 0) { "Margins must be >= 0" }
    }

    public companion object {
        public fun all(dp: Int): AvatarMargins = AvatarMargins(dp, dp, dp, dp)
    }
}

/**
 * Where the floating avatar sits inside its parent.
 * Start/End follow the layout direction (Start = left in LTR, right in RTL).
 */
public sealed interface AvatarPosition {
    public data object TopStart : AvatarPosition
    public data object TopEnd : AvatarPosition
    public data object BottomStart : AvatarPosition
    public data object BottomEnd : AvatarPosition

    /** Free position (for example after dragging): offset of the view's top-left corner, in dp. */
    public data class Absolute(val xDp: Float, val yDp: Float) : AvatarPosition
}

/**
 * Layout state the floating view renders. It lives in the [AvatarManager], so it survives
 * Activity recreation.
 *
 * @property size current size (the expanded size while [expanded] is true)
 * @property collapsedSize size to return to on collapse
 * @property animate hint for the view: animate the change that produced this state
 */
public data class AvatarLayoutState(
    val size: AvatarSize,
    val collapsedSize: AvatarSize,
    val expanded: Boolean,
    val position: AvatarPosition,
    val margins: AvatarMargins,
    val draggable: Boolean,
    val animate: Boolean = false,
)
