package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarStateMachineTest {

    @Test fun `setBase changes base and visible`() {
        val sm = AvatarStateMachine()
        val c = sm.setBase(AvatarState.Listening)!!
        assertEquals(AvatarState.Idle, c.fromVisible)
        assertEquals(AvatarState.Listening, c.toVisible)
        assertEquals(AvatarState.Listening, sm.base)
    }

    @Test fun `same state is a no-op`() {
        assertNull(AvatarStateMachine().setBase(AvatarState.Idle))
    }

    @Test fun `reaction overlays and returns to base`() {
        val sm = AvatarStateMachine()
        sm.setBase(AvatarState.Listening)
        sm.showReaction(AvatarState.Happy)
        assertEquals(AvatarState.Happy, sm.visible)
        assertEquals(AvatarState.Listening, sm.base)
        val c = sm.endReaction()!!
        assertEquals(AvatarState.Listening, c.toVisible)
        assertEquals(false, c.baseChanged)
    }

    @Test fun `endReaction without reaction is no-op`() {
        assertNull(AvatarStateMachine().endReaction())
    }

    @Test fun `stopped is transient and settles to idle`() {
        val sm = AvatarStateMachine()
        sm.setBase(AvatarState.Speaking)
        sm.showStopped()
        assertEquals(AvatarState.Stopped, sm.visible)
        assertEquals(AvatarState.Idle, sm.base)
        assertEquals(AvatarState.Idle, sm.settleStopped()!!.toVisible)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reaction state rejected as base`() {
        AvatarStateMachine().setBase(AvatarState.Happy)
    }
}
