package io.github.elumalaioorsevagan.talkingavatar.internal

import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.AvatarConfig
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarEvent
import io.github.elumalaioorsevagan.talkingavatar.AvatarPreset
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPoseSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.ModelInfo
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AvatarSwitchTest {

    private val a = AvatarModelSource.Asset("avatars/a/a.avatar.json")
    private val b = AvatarModelSource.Asset("avatars/b/b.avatar.json")

    private class SwitchingRenderer(private val supportsSwitch: Boolean = true) : AvatarRenderer {
        override val state = MutableStateFlow<RendererState>(RendererState.Idle)
        val appearances = mutableListOf<AvatarAppearance>()
        val switches = mutableListOf<AvatarModelSource>()
        var pending: ((AvatarError?) -> Unit)? = null
        override fun load() { state.value = RendererState.Ready(info("first")) }
        override fun createSurface(context: android.content.Context, poseSource: AvatarPoseSource) = error("unused")
        override fun release() {}
        override fun switchModel(model: AvatarModelSource, onResult: (AvatarError?) -> Unit): Boolean {
            if (!supportsSwitch) return false
            switches += model
            pending = onResult
            return true
        }
        override fun setAppearance(appearance: AvatarAppearance) { appearances += appearance }
        fun finish(name: String) { state.value = RendererState.Ready(info(name)); pending!!(null) }
        fun fail() = pending!!(AvatarError.ModelNotFound("missing"))
    }

    companion object {
        fun info(name: String) = ModelInfo(name, emptySet(), emptySet(), null)
    }

    private fun TestScope.manager(config: AvatarConfig, factory: (AvatarModelSource) -> AvatarRenderer?): DefaultAvatarManager {
        val d = StandardTestDispatcher(testScheduler)
        return DefaultAvatarManager(config, d, d, { testScheduler.currentTime }, { null }, factory)
    }

    @Test fun `setAvatar before rendering makes the first renderer load that model and appearance`() = runTest {
        val requested = mutableListOf<AvatarModelSource>()
        val r = SwitchingRenderer()
        val m = manager(AvatarConfig(model = a)) { requested += it; r }
        val look = AvatarAppearance(hairColor = 0xFF112233.toInt())
        m.setAvatar(b, look)
        m.obtainRenderer()
        assertEquals(listOf<AvatarModelSource>(b), requested)
        assertEquals(look, r.appearances.single())
        assertEquals(b, m.avatarModel.value)
        m.destroy()
    }

    @Test fun `config appearance reaches the renderer`() = runTest {
        val r = SwitchingRenderer()
        val look = AvatarAppearance(options = mapOf("hairStyle" to "bun"))
        val m = manager(AvatarConfig(model = a, appearance = look)) { r }
        m.obtainRenderer()
        assertEquals(listOf(look), r.appearances)
        m.destroy()
    }

    @Test fun `runtime switch emits AvatarChanged with the new model`() = runTest {
        val r = SwitchingRenderer()
        val m = manager(AvatarConfig(model = a)) { r }
        val events = mutableListOf<AvatarEvent>()
        backgroundScope.launch { m.events.collect { events += it } }
        m.obtainRenderer()
        runCurrent()
        val preset = AvatarPreset("b", "B", b, AvatarAppearance(skinColor = 0xFF8D5524.toInt()))
        m.setAvatar(preset)
        assertEquals(listOf<AvatarModelSource>(b), r.switches)
        assertEquals(preset.appearance, r.appearances.last())
        assertEquals(preset.appearance, m.appearance.value)
        r.finish("second")
        runCurrent()
        val changed = events.filterIsInstance<AvatarEvent.AvatarChanged>().single()
        assertEquals("second", changed.model.name)
        assertEquals(1, events.count { it is AvatarEvent.Initialized }) // a switch isn't a second init
        m.destroy()
    }

    @Test fun `failed switch reports an error`() = runTest {
        val r = SwitchingRenderer()
        val m = manager(AvatarConfig(model = a)) { r }
        val events = mutableListOf<AvatarEvent>()
        backgroundScope.launch { m.events.collect { events += it } }
        m.obtainRenderer()
        runCurrent()
        m.setAvatar(b)
        r.fail()
        runCurrent()
        assertTrue(events.any { it is AvatarEvent.Error && it.error is AvatarError.ModelNotFound })
        assertTrue(events.none { it is AvatarEvent.AvatarChanged })
        m.destroy()
    }

    @Test fun `renderer without switching support reports InvalidState`() = runTest {
        val r = SwitchingRenderer(supportsSwitch = false)
        val m = manager(AvatarConfig(model = a)) { r }
        val events = mutableListOf<AvatarEvent>()
        backgroundScope.launch { m.events.collect { events += it } }
        m.obtainRenderer()
        runCurrent()
        m.setAvatar(b)
        runCurrent()
        assertTrue(events.any { it is AvatarEvent.Error && it.error is AvatarError.InvalidState })
        assertEquals(a, m.avatarModel.value)
        m.destroy()
    }

    @Test fun `setAppearance forwards immediately`() = runTest {
        val r = SwitchingRenderer()
        val m = manager(AvatarConfig(model = a)) { r }
        m.obtainRenderer()
        val look = AvatarAppearance(shapes = mapOf("faceWidth" to 0.5f))
        m.setAppearance(look)
        assertEquals(look, r.appearances.last())
        m.destroy()
    }

    @Test fun `resolved colours merge named fields and the slot map`() {
        val look = AvatarAppearance(skinColor = 1, hairColor = 2, colors = mapOf("lips" to 3, AvatarAppearance.HAIR to 4))
        assertEquals(mapOf("skin" to 1, "hair" to 4, "lips" to 3), look.resolvedColors())
    }
}
