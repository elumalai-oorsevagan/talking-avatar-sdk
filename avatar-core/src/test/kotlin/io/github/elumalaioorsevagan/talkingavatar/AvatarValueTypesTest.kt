package io.github.elumalaioorsevagan.talkingavatar

import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarValueTypesTest {
    @Test fun presets() {
        assertEquals(AvatarSize(56, 56), AvatarSize.Small)
        assertEquals(AvatarSize(220, 220), AvatarSize.Expanded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `size too small rejected`() { AvatarSize(10, 56) }

    @Test(expected = IllegalArgumentException::class)
    fun `negative margins rejected`() { AvatarMargins(startDp = -1) }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid render scale rejected`() { AvatarConfig(renderScale = 0f) }

    @Test fun `lip sync disabled overrides mode`() {
        assertEquals(LipSyncMode.Off, AvatarConfig(enableLipSync = false, lipSyncMode = LipSyncMode.Viseme).effectiveLipSyncMode)
    }
}
