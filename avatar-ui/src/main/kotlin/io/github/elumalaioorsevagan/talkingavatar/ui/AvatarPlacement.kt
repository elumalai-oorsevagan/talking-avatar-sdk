package io.github.elumalaioorsevagan.talkingavatar.ui

import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition

/** Rectangle edges in px (left, top, right, bottom). */
internal data class Edges(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

/**
 * Pure placement math (px). Coordinates are the view's top-left corner in parent coordinates.
 * [margins] are physical (already resolved from start/end for the layout direction).
 * [insets] are system bar / cutout / IME insets that overlap the parent.
 */
internal object AvatarPlacement {

    data class Bounds(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

    fun bounds(parentW: Float, parentH: Float, viewW: Float, viewH: Float, margins: Edges, insets: Edges): Bounds {
        val minX = margins.left + insets.left
        val minY = margins.top + insets.top
        // If the view doesn't fit, pin it to the min edge rather than producing max < min.
        val maxX = maxOf(minX, parentW - viewW - margins.right - insets.right)
        val maxY = maxOf(minY, parentH - viewH - margins.bottom - insets.bottom)
        return Bounds(minX, minY, maxX, maxY)
    }

    /** Target top-left for [position]. Absolute positions use dp × [density] and are clamped. */
    fun target(
        position: AvatarPosition,
        parentW: Float, parentH: Float, viewW: Float, viewH: Float,
        margins: Edges, insets: Edges, isRtl: Boolean, density: Float,
    ): Pair<Float, Float> {
        val b = bounds(parentW, parentH, viewW, viewH, margins, insets)
        fun startX() = if (isRtl) b.maxX else b.minX
        fun endX() = if (isRtl) b.minX else b.maxX
        return when (position) {
            AvatarPosition.TopStart -> startX() to b.minY
            AvatarPosition.TopEnd -> endX() to b.minY
            AvatarPosition.BottomStart -> startX() to b.maxY
            AvatarPosition.BottomEnd -> endX() to b.maxY
            is AvatarPosition.Absolute -> clamp(position.xDp * density, position.yDp * density, b)
        }
    }

    fun clamp(x: Float, y: Float, b: Bounds): Pair<Float, Float> = x.coerceIn(b.minX, b.maxX) to y.coerceIn(b.minY, b.maxY)

    /** Nearest horizontal edge (used when a drag ends with snapping on). */
    fun snapX(x: Float, b: Bounds): Float = if (x - b.minX <= b.maxX - x) b.minX else b.maxX

    /** Resolves start/end margins to physical left/right. */
    fun physicalMargins(startPx: Float, topPx: Float, endPx: Float, bottomPx: Float, isRtl: Boolean): Edges =
        if (isRtl) Edges(endPx, topPx, startPx, bottomPx) else Edges(startPx, topPx, endPx, bottomPx)
}
