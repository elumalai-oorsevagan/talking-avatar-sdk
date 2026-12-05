package io.github.elumalaioorsevagan.talkingavatar.internal

import android.view.View
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarPresentation
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.StreamPolicy
import io.github.elumalaioorsevagan.talkingavatar.render.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HybridStreamControllerTest {

    class FakeSession : AvatarStreamSession {
        override val state = MutableStateFlow<StreamState>(StreamState.Idle)
        override val view: View get() = error("not used in JVM tests")
        var connects = 0
        var disconnects = 0
        override fun connect() { connects++; state.value = StreamState.Connecting("warming up") }
        override fun disconnect() { disconnects++; state.value = StreamState.Closed }
        override fun release() = Unit
    }

    private val policy = StreamPolicy(connectTimeoutMs = 60_000, keepAliveAfterCollapseMs = 30_000)

    private fun TestScope.setup(errors: MutableList<AvatarError> = mutableListOf()): Triple<HybridStreamController, FakeSession, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val session = FakeSession()
        val c = HybridStreamController(scope, policy, session) { errors += it }
        runCurrent()
        return Triple(c, session, scope)
    }

    @Test fun `expand connects and shows stream only when live`() = runTest {
        val (c, s, scope) = setup()
        c.update(expanded = true, visible = true)
        runCurrent()
        assertEquals(1, s.connects)
        assertEquals(AvatarPresentation.OnDevice, c.presentation.value)
        s.state.value = StreamState.Live
        runCurrent()
        assertEquals(AvatarPresentation.Stream, c.presentation.value)
        scope.cancel()
    }

    @Test fun `collapse shows on-device at once and disconnects after keep-alive`() = runTest {
        val (c, s, scope) = setup()
        c.update(true, true); s.state.value = StreamState.Live; runCurrent()
        c.update(false, true)
        assertEquals(AvatarPresentation.OnDevice, c.presentation.value)
        advanceTimeBy(29_000)
        assertEquals(0, s.disconnects)
        advanceTimeBy(1_001)
        assertEquals(1, s.disconnects)
        scope.cancel()
    }

    @Test fun `re-expanding within keep-alive reuses the live stream`() = runTest {
        val (c, s, scope) = setup()
        c.update(true, true); s.state.value = StreamState.Live; runCurrent()
        c.update(false, true)
        advanceTimeBy(10_000)
        c.update(true, true)
        runCurrent()
        assertEquals(AvatarPresentation.Stream, c.presentation.value)
        assertEquals(1, s.connects)
        advanceTimeBy(60_000)
        assertEquals(0, s.disconnects)
        scope.cancel()
    }

    @Test fun `going invisible (rotation, background) also uses keep-alive`() = runTest {
        val (c, s, scope) = setup()
        c.update(true, true); s.state.value = StreamState.Live; runCurrent()
        c.update(true, false)
        assertEquals(AvatarPresentation.OnDevice, c.presentation.value)
        advanceTimeBy(5_000)
        c.update(true, true) // new Activity after rotation
        runCurrent()
        assertEquals(AvatarPresentation.Stream, c.presentation.value)
        assertEquals(0, s.disconnects)
        scope.cancel()
    }

    @Test fun `connect timeout stays on-device and reports once`() = runTest {
        val errors = mutableListOf<AvatarError>()
        val (c, s, scope) = setup(errors)
        c.update(true, true)
        advanceTimeBy(60_001)
        assertEquals(1, s.disconnects)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is AvatarError.NetworkError)
        s.state.value = StreamState.Live // late arrival is ignored for this expansion
        runCurrent()
        assertEquals(AvatarPresentation.OnDevice, c.presentation.value)
        scope.cancel()
    }

    @Test fun `stream failure falls back to on-device`() = runTest {
        val errors = mutableListOf<AvatarError>()
        val (c, s, scope) = setup(errors)
        c.update(true, true); s.state.value = StreamState.Live; runCurrent()
        s.state.value = StreamState.Failed(AvatarError.NetworkError("ICE failed"))
        runCurrent()
        assertEquals(AvatarPresentation.OnDevice, c.presentation.value)
        assertEquals(1, errors.size)
        scope.cancel()
    }

    @Test fun `no prewarm means no connect on expand`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val s = FakeSession()
        val c = HybridStreamController(scope, StreamPolicy(prewarmOnExpand = false), s) {}
        c.update(true, true)
        runCurrent()
        assertEquals(0, s.connects)
        scope.cancel()
    }
}
