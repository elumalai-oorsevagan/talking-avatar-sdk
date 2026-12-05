package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureArbiterTest {

    @Test fun `higher or equal priority replaces active`() {
        val a = GestureArbiter()
        val first = a.request(AvatarGesture.Nod, 30, 0) as GestureArbiter.Decision.Started
        val second = a.request(AvatarGesture.Wave, 30, 10) as GestureArbiter.Decision.Started
        assertSame(first.gesture, second.replaced)
        assertEquals(AvatarGesture.Wave, a.active!!.gesture)
    }

    @Test fun `lower priority is rejected`() {
        val a = GestureArbiter()
        a.request(AvatarGesture.Greeting, 50, 0)
        assertTrue(a.request(AvatarGesture.Explain, 20, 1) is GestureArbiter.Decision.Rejected)
        assertEquals(AvatarGesture.Greeting, a.active!!.gesture)
    }

    @Test fun `finish of replaced gesture does nothing`() {
        val a = GestureArbiter()
        val first = (a.request(AvatarGesture.Nod, 30, 0) as GestureArbiter.Decision.Started).gesture
        a.request(AvatarGesture.Wave, 50, 1)
        assertNull(a.finish(first))
        assertEquals(AvatarGesture.Wave, a.active!!.gesture)
    }
}
