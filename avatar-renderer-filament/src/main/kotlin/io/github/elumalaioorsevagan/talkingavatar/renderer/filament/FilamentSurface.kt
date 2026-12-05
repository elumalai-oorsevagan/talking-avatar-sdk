@file:OptIn(io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi::class)

package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import android.content.Context
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.graphics.Color
import com.google.android.filament.Camera
import com.google.android.filament.Colors
import com.google.android.filament.RenderableManager
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.TransformManager
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.Animator
import com.google.android.filament.gltfio.FilamentAsset
import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import io.github.elumalaioorsevagan.talkingavatar.render.RenderStats
import io.github.elumalaioorsevagan.talkingavatar.AvatarLogger
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarJoint
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPose
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPoseSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderSurface
import io.github.elumalaioorsevagan.talkingavatar.render.FramingPreset
import com.google.android.filament.View as FView

/** One translucent Filament drawing surface (TextureView). Main thread only. */
internal class FilamentSurface(
    private val owner: FilamentRenderer,
    context: Context,
    private val poseSource: AvatarPoseSource,
    private val logger: AvatarLogger,
) : AvatarRenderSurface, Choreographer.FrameCallback {

    private val textureView = TextureView(context).apply { isOpaque = false }
    override val view: View get() = textureView

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply { isOpaque = false }
    private val choreographer = Choreographer.getInstance()

    private var renderer: Renderer? = null
    private var fView: FView? = null
    private var scene: Scene? = null
    private var camera: Camera? = null
    private var cameraEntity = 0
    private var lights = IntArray(0)
    private var indirectLight: IndirectLight? = null
    private var asset: FilamentAsset? = null
    private var swapChain: SwapChain? = null
    /** Native window from the TextureView; may arrive before the engine is ready. */
    private var nativeSurface: Surface? = null

    private var widthPx = 0
    private var heightPx = 0
    private var framing: FramingPreset? = null
    private var sizeDp = 80 to 80

    private var active = false
    private var frameScheduled = false
    private var nextFrameDueNanos = 0L

    /**
     * Adaptive throttle: multiplier on the configured frame interval. Grows when the main-thread
     * cost of a frame (pose + beginFrame/render/endFrame) is high, so that a slow GPU (or a
     * software-rendered emulator) cannot starve the host app's UI thread. Shrinks back when cheap.
     */
    private var throttle = 1
    private var costWindowNanos = 0L
    private var costWindowFrames = 0
    private var cheapWindows = 0
    private var lastStatsLogFrame = 0L
    private var released = false
    override var framesRendered: Long = 0
        private set

    /** Timestamps of the last [FPS_RING] rendered frames (ring), for the debug fps; no allocation per frame. */
    private val frameTimes = LongArray(FPS_RING)
    private var lastAvgCostMs = 0f

    @AvatarDebugApi
    override val stats: RenderStats
        get() {
            val now = System.nanoTime()
            val n = minOf(framesRendered, FPS_RING.toLong()).toInt()
            var recent = 0
            for (i in 0 until n) if (now - frameTimes[i] <= 1_000_000_000L) recent++
            val name = framing?.let { f -> owner.descriptor?.framing?.entries?.firstOrNull { it.value == f }?.key }
            return RenderStats(recent.toFloat(), lastAvgCostMs, widthPx, heightPx, throttle, framesRendered, name)
        }

    // Pose → model bindings
    private val pose = AvatarPose()
    /**
     * Morph weights of one renderable: [slots]/[shapes] are animated each frame from the pose; [shapeSlots]
     * are appearance shape sliders, written into [weights] by [applyAppearance] and left alone by the pose.
     */
    private class MorphBinding(
        val renderableInstance: Int,
        val weights: FloatArray,
        val slots: IntArray,
        val shapes: IntArray,
        val shapeSlots: Map<String, IntArray>,
    )
    private var morphBindings: List<MorphBinding> = emptyList()
    /**
     * Entities, not TransformManager instances: instances are re-sorted when gltfio's Animator commits
     * a transform transaction, so a cached instance can point at another node (found on device: the
     * head joint override landed on the right shoulder once a clip had played). Resolve per frame.
     */
    private class JointBinding(val joint: AvatarJoint, val entity: Int, val rest: FloatArray)
    private var jointBindings: List<JointBinding> = emptyList()
    /** Animation index per [AvatarGesture.ordinal] (-1: no clip), and the clip lengths in seconds. */
    private var clipIndex = IntArray(AvatarGesture.entries.size) { -1 }
    private var clipDuration = FloatArray(AvatarGesture.entries.size)
    private var animator: Animator? = null
    /** Local transforms of every node at load; restored when a clip ends so the model returns to its rest pose. */
    private var restEntities: IntArray = IntArray(0)
    private var restMatrices: Array<FloatArray> = emptyArray()
    private var clipWasApplied = false
    private val rot = FloatArray(16)
    private val tmpA = FloatArray(16)
    private val tmpB = FloatArray(16)
    private val local = FloatArray(16)

    init {
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                nativeSurface = surface
                val engine = owner.engine ?: return // swap chain is created in onRendererReady
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = null
                ensureSwapChain()
                scheduleFrame()
            }

            override fun onDetachedFromSurface() {
                nativeSurface = null
                val engine = owner.engine ?: return
                swapChain?.let {
                    engine.destroySwapChain(it)
                    engine.flushAndWait()
                }
                swapChain = null
            }

            override fun onResized(width: Int, height: Int) {
                widthPx = width
                heightPx = height
                fView?.viewport = Viewport(0, 0, width, height)
                updateCamera()
                scheduleFrame()
            }
        }
        uiHelper.attachTo(textureView)
    }

    private fun ensureSwapChain() {
        if (swapChain != null || released) return
        val engine = owner.engine ?: return
        val surface = nativeSurface ?: return
        swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
    }

    /** Called once the shared engine and model are ready. */
    fun onRendererReady() {
        if (released || renderer != null) return
        val engine = owner.engine ?: return
        try {
            renderer = engine.createRenderer().apply {
                clearOptions = Renderer.ClearOptions().apply {
                    clear = true
                    clearColor = if (owner.debugBackground) doubleArrayOf(1.0, 0.0, 1.0, 1.0) else doubleArrayOf(0.0, 0.0, 0.0, 0.0)
                }
            }
            scene = engine.createScene()
            cameraEntity = EntityManager.get().create()
            camera = engine.createCamera(cameraEntity).apply { setExposure(16f, 1f / 125f, 100f) }
            fView = engine.createView().apply {
                scene = this@FilamentSurface.scene
                camera = this@FilamentSurface.camera
                blendMode = FView.BlendMode.TRANSLUCENT
                multiSampleAntiAliasingOptions = FView.MultiSampleAntiAliasingOptions().apply { enabled = true; sampleCount = 4 }
                if (widthPx > 0) viewport = Viewport(0, 0, widthPx, heightPx)
            }
            setupLights()
            loadModel()
            ensureSwapChain()
        } catch (t: Throwable) {
            logger.log(AvatarLogger.Level.Error, "Filament surface setup failed", t)
        }
    }

    /** Creates this surface's instance of the renderer's current model (first load and after a switch). */
    fun loadModel() {
        if (released || renderer == null || asset != null) return
        try {
            val a = owner.createAsset()
            asset = a
            scene!!.addEntities(a.entities)
            bind(a)
            applyAppearance()
            setViewSizeDp(sizeDp.first, sizeDp.second)
            scheduleFrame()
        } catch (t: Throwable) {
            logger.log(AvatarLogger.Level.Error, "Filament: loading the model into a surface failed", t)
        }
    }

    /** Drops this surface's model instance (before a model switch). */
    fun unloadModel() {
        val a = asset ?: return
        scene?.removeEntities(a.entities)
        owner.destroyAsset(a)
        asset = null
        morphBindings = emptyList()
        jointBindings = emptyList()
        animator = null
        restEntities = IntArray(0)
        restMatrices = emptyArray()
        clipWasApplied = false
    }

    /** Applies the renderer's current appearance (colours, shape sliders, variant options) to this surface. */
    fun applyAppearance() {
        val a = asset ?: return
        val engine = owner.engine ?: return
        val slots = owner.descriptor?.appearance ?: return
        val look = owner.appearance
        // Colours: override base colour of every material in a slot that has a colour; restore the rest.
        val colors = look.resolvedColors()
        val overrides = HashMap<String, Int>()
        slots.colors.forEach { (slot, mats) -> colors[slot]?.let { c -> mats.forEach { overrides[it] = c } } }
        val unknownColors = colors.keys - slots.colors.keys
        for (mi in a.instance.materialInstances) {
            val name = mi.name ?: continue
            val authored = owner.authoredColors[name] ?: continue
            val c = overrides[name]
            if (c != null) {
                mi.setParameter("baseColorFactor", Colors.RgbaType.SRGB, Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f, authored[3])
            } else if (slots.colors.values.any { name in it }) {
                mi.setParameter("baseColorFactor", Colors.RgbaType.LINEAR, authored[0], authored[1], authored[2], authored[3])
            }
        }
        // Shape sliders: constant morph weights next to the animated ones.
        val rm = engine.renderableManager
        for (b in morphBindings) {
            b.shapeSlots.forEach { (key, idx) ->
                val w = (look.shapes[key] ?: 0f).coerceIn(0f, 1f)
                idx.forEach { b.weights[it] = w }
            }
            if (b.shapeSlots.isNotEmpty()) rm.setMorphWeights(b.renderableInstance, b.weights, 0)
        }
        // Options: show the nodes of the chosen variant of each group, hide the other variants'.
        val tm = engine.transformManager
        slots.options.forEach { (group, option) ->
            val chosen = look.options[group]?.takeIf { it in option.variants } ?: option.default
            option.variants.forEach { (variant, nodes) ->
                val visible = variant == chosen
                nodes.forEach { node ->
                    val root = a.getFirstEntityByName(node)
                    if (root != 0) setSubtreeVisible(root, visible, rm, tm)
                }
            }
        }
        val unknown = unknownColors.map { "colors.$it" } + (look.shapes.keys - slots.shapes.keys).map { "shapes.$it" } +
            look.options.filter { (g, v) -> slots.options[g]?.variants?.containsKey(v) != true }.map { "options.${it.key}=${it.value}" }
        if (unknown.isNotEmpty() && unknown != lastUnknownAppearance) {
            logger.log(AvatarLogger.Level.Warn, "Appearance parameters this model doesn't have (ignored): $unknown", null)
        }
        lastUnknownAppearance = unknown
        scheduleFrame()
    }
    private var lastUnknownAppearance: List<String> = emptyList()

    private fun setSubtreeVisible(entity: Int, visible: Boolean, rm: RenderableManager, tm: TransformManager) {
        if (rm.hasComponent(entity)) rm.setLayerMask(rm.getInstance(entity), 0xFF, if (visible) 0x01 else 0x00)
        if (!tm.hasComponent(entity)) return
        val ti = tm.getInstance(entity)
        val children = IntArray(tm.getChildCount(ti))
        tm.getChildren(ti, children)
        children.forEach { setSubtreeVisible(it, visible, rm, tm) }
    }

    private fun setupLights() {
        val engine = owner.engine!!
        val em = EntityManager.get()
        val key = em.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.97f, 0.93f).intensity(90_000f).direction(-0.4f, -0.5f, -0.8f).castShadows(false)
            .build(engine, key)
        val fill = em.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.85f, 0.9f, 1.0f).intensity(35_000f).direction(0.7f, -0.2f, -0.6f).castShadows(false)
            .build(engine, fill)
        lights = intArrayOf(key, fill)
        lights.forEach { scene!!.addEntity(it) }
        // Constant ambient light (1 SH band) so shadowed sides aren't black.
        indirectLight = IndirectLight.Builder().irradiance(1, floatArrayOf(1f, 1f, 1f)).intensity(22_000f).build(engine)
        scene!!.indirectLight = indirectLight
    }

    private fun bind(a: FilamentAsset) {
        val engine = owner.engine!!
        val desc = owner.descriptor!!
        val rm = engine.renderableManager
        val tm = engine.transformManager
        val byName = desc.blendshapes.entries.associate { (shape, name) -> name to shape }
        morphBindings = a.entities.toList().mapNotNull { entity ->
            val names = a.getMorphTargetNames(entity) ?: return@mapNotNull null
            if (names.isEmpty() || !rm.hasComponent(entity)) return@mapNotNull null
            val slots = mutableListOf<Int>()
            val shapes = mutableListOf<Int>()
            names.forEachIndexed { slot, n -> byName[n]?.let { slots += slot; shapes += it.ordinal } }
            val shapeSlots = desc.appearance.shapes.mapValues { (_, target) ->
                names.indices.filter { names[it] == target }.toIntArray()
            }.filterValues { it.isNotEmpty() }
            if (slots.isEmpty() && shapeSlots.isEmpty()) return@mapNotNull null
            MorphBinding(rm.getInstance(entity), FloatArray(names.size), slots.toIntArray(), shapes.toIntArray(), shapeSlots)
        }
        jointBindings = desc.joints.mapNotNull { (joint, name) ->
            val entity = a.getFirstEntityByName(name)
            if (entity == 0) return@mapNotNull null
            JointBinding(joint, entity, tm.getTransform(tm.getInstance(entity), FloatArray(16)))
        }
        val anim = a.instance.animator
        animator = anim
        val names = (0 until anim.animationCount).associateBy { anim.getAnimationName(it) }
        clipIndex = IntArray(AvatarGesture.entries.size) { -1 }
        clipDuration = FloatArray(AvatarGesture.entries.size)
        desc.clips.forEach { (gesture, name) ->
            val idx = names[name] ?: return@forEach
            clipIndex[gesture.ordinal] = idx
            clipDuration[gesture.ordinal] = anim.getAnimationDuration(idx)
        }
        val withTransform = a.entities.filter { tm.hasComponent(it) }
        restEntities = withTransform.toIntArray()
        restMatrices = Array(withTransform.size) { tm.getTransform(tm.getInstance(restEntities[it]), FloatArray(16)) }
        clipWasApplied = false
    }

    override fun setViewSizeDp(widthDp: Int, heightDp: Int) {
        sizeDp = widthDp to heightDp
        framing = owner.descriptor?.framingFor(widthDp, heightDp)
        updateCamera()
        scheduleFrame()
    }

    private fun updateCamera() {
        val cam = camera ?: return
        val f = framing ?: return
        if (widthPx == 0 || heightPx == 0) return
        val aspect = widthPx.toDouble() / heightPx
        cam.setProjection(f.fovDegrees.toDouble(), aspect, 0.05, 20.0, Camera.Fov.VERTICAL)
        cam.lookAt(
            f.targetX.toDouble(), f.targetY.toDouble(), (f.targetZ + f.distance).toDouble(),
            f.targetX.toDouble(), f.targetY.toDouble(), f.targetZ.toDouble(),
            0.0, 1.0, 0.0,
        )
    }

    override fun setActive(active: Boolean) {
        if (this.active == active) return
        this.active = active
        if (active) scheduleFrame() else if (frameScheduled) {
            choreographer.removeFrameCallback(this)
            frameScheduled = false
        }
    }

    private fun scheduleFrame() {
        if (!active || released || frameScheduled) return
        frameScheduled = true
        choreographer.postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (!active || released) return
        val interval = owner.frameIntervalNanos * throttle
        if (!FrameCap.shouldRender(frameTimeNanos, nextFrameDueNanos)) {
            scheduleFrame()
            return
        }
        nextFrameDueNanos = FrameCap.nextDue(frameTimeNanos, nextFrameDueNanos, interval)
        val r = renderer
        val sc = swapChain
        val v = fView
        if (r != null && sc != null && v != null && uiHelper.isReadyToRender) {
            val start = System.nanoTime()
            poseSource.updatePose(frameTimeNanos, pose)
            applyPose()
            if (r.beginFrame(sc, frameTimeNanos)) {
                r.render(v)
                r.endFrame()
                frameTimes[(framesRendered % FPS_RING).toInt()] = System.nanoTime()
                framesRendered++
                if (framesRendered == 1L) logger.log(AvatarLogger.Level.Info, "Filament: first frame rendered (${widthPx}x$heightPx px)", null)
            }
            adaptThrottle(System.nanoTime() - start)
        }
        scheduleFrame()
    }

    private fun adaptThrottle(costNanos: Long) {
        costWindowNanos += costNanos
        costWindowFrames++
        if (costWindowFrames < THROTTLE_WINDOW) return
        val avgMs = costWindowNanos / costWindowFrames / 1_000_000.0
        lastAvgCostMs = avgMs.toFloat()
        val old = throttle
        if (avgMs > MAIN_THREAD_BUDGET_MS) {
            cheapWindows = 0
            if (throttle < MAX_THROTTLE) throttle *= 2
        } else if (avgMs < MAIN_THREAD_BUDGET_MS / 4 && throttle > 1) {
            // Hysteresis: only speed back up after several consecutive cheap windows, otherwise a
            // GPU that merely catches up at the lower rate makes the throttle oscillate.
            if (++cheapWindows >= RECOVER_WINDOWS) {
                throttle /= 2
                cheapWindows = 0
            }
        } else {
            cheapWindows = 0
        }
        if (old != throttle) {
            logger.log(AvatarLogger.Level.Warn, "Filament: avg main-thread frame cost %.1f ms; frame interval x%d".format(avgMs, throttle), null)
        } else if (framesRendered - lastStatsLogFrame >= STATS_LOG_EVERY_FRAMES) {
            lastStatsLogFrame = framesRendered
            logger.log(AvatarLogger.Level.Debug, "Filament: $framesRendered frames, avg cost %.2f ms, interval x%d".format(avgMs, throttle), null)
        }
        costWindowNanos = 0L
        costWindowFrames = 0
    }

    private fun applyPose() {
        val engine = owner.engine ?: return
        val rm = engine.renderableManager
        for (b in morphBindings) {
            for (i in b.slots.indices) b.weights[b.slots[i]] = pose.weights[b.shapes[i]]
            rm.setMorphWeights(b.renderableInstance, b.weights, 0)
        }
        val tm = engine.transformManager
        applyClip(tm)
        for (j in jointBindings) {
            when (j.joint) {
                AvatarJoint.Head -> Mat4.rotationYawPitchRoll(pose.headYaw, pose.headPitch, pose.headRoll, rot, tmpA, tmpB)
                AvatarJoint.Neck -> Mat4.rotationYawPitchRoll(pose.neckYaw, pose.neckPitch, 0f, rot, tmpA, tmpB)
                AvatarJoint.LeftEye, AvatarJoint.RightEye -> Mat4.rotationYawPitchRoll(pose.eyeYaw, pose.eyePitch, 0f, rot, tmpA, tmpB)
                AvatarJoint.Chest -> Mat4.rotationYawPitchRoll(0f, pose.chestPitch, 0f, rot, tmpA, tmpB)
            }
            Mat4.multiply(j.rest, rot, local)
            tm.setTransform(tm.getInstance(j.entity), local)
        }
    }

    /**
     * Plays the gesture clip the pose asks for (body/arms). Runs before the joint overrides, so
     * procedural head/neck/eye/chest rotation always wins over any clip channel on those nodes.
     * When the clip stops (finished or interrupted), every node returns to its load-time transform.
     */
    private fun applyClip(tm: TransformManager) {
        val anim = animator ?: return
        val g = pose.clipGesture
        val idx = if (g != null) clipIndex[g.ordinal] else -1
        if (idx >= 0) {
            anim.applyAnimation(idx, pose.clipTimeSec.coerceIn(0f, clipDuration[g!!.ordinal]))
            anim.updateBoneMatrices()
            clipWasApplied = true
        } else if (clipWasApplied) {
            for (i in restEntities.indices) tm.setTransform(tm.getInstance(restEntities[i]), restMatrices[i])
            anim.updateBoneMatrices()
            clipWasApplied = false
        }
    }

    /** Visible for tests: whether a gesture clip was applied in the last frame. */
    internal val clipActive: Boolean get() = clipWasApplied

    override fun release() {
        if (released) return
        released = true
        setActive(false)
        uiHelper.detach()
        val engine = owner.engine
        if (engine != null) {
            swapChain?.let { engine.destroySwapChain(it) }
            unloadModel()
            lights.forEach { scene?.removeEntity(it); engine.lightManager.destroy(it); EntityManager.get().destroy(it) }
            indirectLight?.let { engine.destroyIndirectLight(it) }
            renderer?.let { engine.destroyRenderer(it) }
            fView?.let { engine.destroyView(it) }
            scene?.let { engine.destroyScene(it) }
            if (cameraEntity != 0) {
                engine.destroyCameraComponent(cameraEntity)
                EntityManager.get().destroy(cameraEntity)
            }
            engine.flushAndWait()
        }
        swapChain = null; asset = null; renderer = null; fView = null; scene = null; camera = null
        owner.onSurfaceReleased(this)
    }

    private companion object {
        const val THROTTLE_WINDOW = 30
        const val MAIN_THREAD_BUDGET_MS = 6.0
        const val MAX_THROTTLE = 8
        const val RECOVER_WINDOWS = 5
        const val STATS_LOG_EVERY_FRAMES = 600L
        const val FPS_RING = 128 // > max refresh rate (120 Hz) for a 1 s window
    }
}
