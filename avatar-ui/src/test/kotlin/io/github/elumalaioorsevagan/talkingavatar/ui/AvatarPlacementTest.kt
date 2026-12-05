package io.github.elumalaioorsevagan.talkingavatar.ui

import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition
import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarPlacementTest {
    private val m = Edges(10f, 10f, 10f, 10f)
    private val noInsets = Edges()

    private fun t(p: AvatarPosition, rtl: Boolean = false, insets: Edges = noInsets) =
        AvatarPlacement.target(p, 400f, 800f, 100f, 100f, m, insets, rtl, density = 2f)

    @Test fun corners() {
        assertEquals(10f to 10f, t(AvatarPosition.TopStart))
        assertEquals(290f to 10f, t(AvatarPosition.TopEnd))
        assertEquals(10f to 690f, t(AvatarPosition.BottomStart))
        assertEquals(290f to 690f, t(AvatarPosition.BottomEnd))
    }

    @Test fun `rtl swaps start and end`() {
        assertEquals(290f to 10f, t(AvatarPosition.TopStart, rtl = true))
        assertEquals(10f to 690f, t(AvatarPosition.BottomEnd, rtl = true))
    }

    @Test fun `insets push away from system bars and keyboard`() {
        assertEquals(290f to 390f, t(AvatarPosition.BottomEnd, insets = Edges(0f, 50f, 0f, 300f)))
        assertEquals(10f to 60f, t(AvatarPosition.TopStart, insets = Edges(0f, 50f, 0f, 300f)))
    }

    @Test fun `absolute uses density and clamps`() {
        assertEquals(100f to 200f, t(AvatarPosition.Absolute(50f, 100f)))
        assertEquals(290f to 10f, t(AvatarPosition.Absolute(1000f, -5f)))
    }

    @Test fun `oversized view pins to min edge`() {
        val b = AvatarPlacement.bounds(100f, 100f, 200f, 200f, m, noInsets)
        assertEquals(10f, b.maxX)
        assertEquals(10f, b.maxY)
    }

    @Test fun `snap picks nearest side`() {
        val b = AvatarPlacement.bounds(400f, 800f, 100f, 100f, m, noInsets)
        assertEquals(10f, AvatarPlacement.snapX(100f, b))
        assertEquals(290f, AvatarPlacement.snapX(200f, b))
    }

    @Test fun `physical margins for rtl`() {
        assertEquals(Edges(3f, 2f, 1f, 4f), AvatarPlacement.physicalMargins(1f, 2f, 3f, 4f, isRtl = true))
    }
}
