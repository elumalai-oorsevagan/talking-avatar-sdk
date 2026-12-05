package io.github.elumalaioorsevagan.talkingavatar.renderer.filament

import android.app.ActivityManager
import android.content.Context
import android.view.View
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import io.github.elumalaioorsevagan.talkingavatar.render.AppearanceSlots
import kotlinx.coroutines.flow.first
import io.github.elumalaioorsevagan.talkingavatar.AvatarLogger
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarJoint
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture
import kotlin.math.roundToLong
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelDescriptor
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarModelSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarPoseSource
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderSurface
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderer
import io.github.elumalaioorsevagan.talkingavatar.render.Blendshape
import io.github.elumalaioorsevagan.talkingavatar.render.ModelInfo
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * On-device avatar renderer built on Google Filament + gltfio (glTF 2.0).
 *
 * One Filament [Engine] per renderer (one renderer per SDK instance). Each surface owns its own
 * Filament view/scene/camera and model instance, rendered into a translucent `TextureView`.
 * All Filament calls happen on the main thread.
 *
 * Requires OpenGL ES 3.0. On older devices [state] becomes Failed(UnsupportedDevice).
 */
public class FilamentRenderer private constructor(
    private val context: Context,
    private var model: AvatarModelSource,
    private val logger: AvatarLogger,
    private val maxFrameRate: Int,
    internal val debugBackground: Boolean,
) : AvatarRenderer {

    /**
     * Pass to `AvatarConfig(rendererFactory = FilamentRenderer.Factory())`.
     * @param debugBackground clear to opaque magenta instead of transparent (diagnoses compositing)
     */
    public class Factory @JvmOverloads constructor(
        private val maxFrameRate: Int = 60,
        private val debugBackground: Boolean = false,
    ) : AvatarRenderer.Factory {
        override fun create(context: Context, model: AvatarModelSource, logger: AvatarLogger): AvatarRenderer =
            FilamentRenderer(context.applicationContext, model, logger, maxFrameRate.coerceIn(1, 120), debugBackground)
    }

    private val _state = MutableStateFlow<RendererState>(RendererState.Idle)
    override val state: StateFlow<RendererState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val surfaces = mutableListOf<FilamentSurface>()

    internal var engine: Engine? = null
        private set
    private var materials: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var glb: ByteBuffer? = null
    internal var descriptor: AvatarModelDescriptor? = null
        private set
    /** glTF material name → base colour factor (linear RGBA) as authored, to restore overridden colours. */
    internal var authoredColors: Map<String, FloatArray> = emptyMap()
        private set
    internal var appearance: AvatarAppearance = AvatarAppearance.Default
        private set
    private var switchGeneration = 0
    private var released = false

    override fun load() {
        if (released || _state.value != RendererState.Idle) return
        _state.value = RendererState.Loading
        scope.launch {
            try {
                if (!supportsGles3()) {
                    fail(AvatarError.UnsupportedDevice("OpenGL ES 3.0 is required by the Filament renderer"))
                    return@launch
                }
                val (desc, bytes) = withContext(Dispatchers.IO) { readModel(model) }
                initEngine()
                descriptor = desc
                glb = bytes
                authoredColors = GlbMaterials.baseColors(bytes)
                val info = probe(desc)
                _state.value = RendererState.Ready(info)
                surfaces.forEach { it.onRendererReady() }
            } catch (e: FileNotFoundException) {
                fail(AvatarError.ModelNotFound("Avatar model not found: ${e.message}", e))
            } catch (e: IllegalArgumentException) {
                fail(AvatarError.ModelInvalid("Avatar model invalid: ${e.message}", e))
            } catch (e: Throwable) {
                fail(AvatarError.RendererInitFailed("Filament initialisation failed: ${e.message}", e))
            }
        }
    }

    private fun fail(error: AvatarError) {
        logger.log(AvatarLogger.Level.Error, error.message, error.cause)
        _state.value = RendererState.Failed(error)
    }

    private fun supportsGles3(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.deviceConfigurationInfo.reqGlEsVersion >= 0x30000
    }

    override fun switchModel(model: AvatarModelSource, onResult: (AvatarError?) -> Unit): Boolean {
        if (released) return false
        val generation = ++switchGeneration
        if (_state.value !is RendererState.Ready) {
            // Not loaded yet (or failed): load the new model the normal way.
            this.model = model
            if (_state.value is RendererState.Failed) _state.value = RendererState.Idle
            if (_state.value == RendererState.Idle) load()
            scope.launch {
                val end = state.first { it is RendererState.Ready || it is RendererState.Failed }
                if (generation == switchGeneration) onResult((end as? RendererState.Failed)?.error)
            }
            return true
        }
        scope.launch {
            val previous = Triple(descriptor, glb, authoredColors)
            val error: AvatarError? = try {
                val (desc, bytes) = withContext(Dispatchers.IO) { readModel(model) }
                if (released || generation != switchGeneration) return@launch
                descriptor = desc
                glb = bytes
                authoredColors = GlbMaterials.baseColors(bytes)
                val info = probe(desc) // validates before any surface lets go of the current model
                surfaces.forEach { it.unloadModel() }
                this@FilamentRenderer.model = model
                _state.value = RendererState.Ready(info)
                surfaces.forEach { it.loadModel() }
                null
            } catch (e: FileNotFoundException) {
                AvatarError.ModelNotFound("Avatar model not found: ${e.message}", e)
            } catch (e: IllegalArgumentException) {
                AvatarError.ModelInvalid("Avatar model invalid: ${e.message}", e)
            } catch (e: Throwable) {
                AvatarError.ModelInvalid("Avatar model could not be loaded: ${e.message}", e)
            }
            if (error != null) {
                descriptor = previous.first; glb = previous.second; authoredColors = previous.third
            }
            if (generation == switchGeneration) onResult(error)
        }
        return true
    }

    override fun setAppearance(appearance: AvatarAppearance) {
        this.appearance = appearance
        surfaces.forEach { it.applyAppearance() }
    }

    private fun readModel(model: AvatarModelSource): Pair<AvatarModelDescriptor, ByteBuffer> = when (model) {
        AvatarModelSource.Default -> throw FileNotFoundException(
            "No default avatar is bundled yet. Use AvatarModelSource.Asset(...) or LocalFile(...).",
        )
        is AvatarModelSource.Asset -> {
            val desc = AvatarModelDescriptor.parse(context.assets.open(model.descriptorPath).use { it.readBytes().decodeToString() })
            val dir = model.descriptorPath.substringBeforeLast('/', "")
            val path = if (dir.isEmpty()) desc.modelPath else "$dir/${desc.modelPath}"
            desc to context.assets.open(path).use { it.readBytes() }.toDirectBuffer()
        }
        is AvatarModelSource.LocalFile -> {
            val desc = AvatarModelDescriptor.parse(model.descriptor.readText())
            val file = File(model.descriptor.parentFile, desc.modelPath)
            if (!file.exists()) throw FileNotFoundException(file.path)
            desc to file.readBytes().toDirectBuffer()
        }
    }

    private fun ByteArray.toDirectBuffer(): ByteBuffer =
        ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).put(this).also { it.flip() }

    private fun initEngine() {
        if (engine != null) return
        Filament.init()
        Gltfio.init()
        val e = Engine.create()
        engine = e
        materials = UbershaderProvider(e)
        assetLoader = AssetLoader(e, materials!!, EntityManager.get())
        resourceLoader = ResourceLoader(e)
    }

    /** Loads one instance to validate the file and report what it supports. */
    private fun probe(desc: AvatarModelDescriptor): ModelInfo {
        val asset = createAsset()
        try {
            val shapes = mutableSetOf<Blendshape>()
            for (entity in asset.entities) {
                val names = asset.getMorphTargetNames(entity)?.toSet() ?: continue
                desc.blendshapes.forEach { (shape, name) -> if (name in names) shapes += shape }
            }
            val joints = desc.joints.filter { (_, name) -> asset.getFirstEntityByName(name) != 0 }.keys
            val missingJoints = desc.joints.keys - joints
            if (missingJoints.isNotEmpty()) {
                logger.log(AvatarLogger.Level.Warn, "Model lacks joints: $missingJoints", null)
            }
            if (desc.unknownKeys.isNotEmpty()) {
                logger.log(AvatarLogger.Level.Warn, "Descriptor has unknown keys: ${desc.unknownKeys}", null)
            }
            require(AvatarJoint.Head in joints || shapes.isNotEmpty()) { "Model has none of the mapped blendshapes or joints" }
            return ModelInfo(desc.name, shapes, joints, desc.license, probeClips(asset, desc), probeAppearance(asset, desc))
        } finally {
            destroyAsset(asset)
        }
    }

    /** The descriptor's appearance parameters that exist in the GLB (others are logged and dropped). */
    private fun probeAppearance(asset: FilamentAsset, desc: AvatarModelDescriptor): AppearanceSlots {
        val slots = desc.appearance
        val materialNames = authoredColors.keys
        val morphNames = asset.entities.flatMap { asset.getMorphTargetNames(it)?.toList().orEmpty() }.toSet()
        val colors = slots.colors.mapValues { (_, mats) -> mats.filter { it in materialNames } }.filterValues { it.isNotEmpty() }
        val shapes = slots.shapes.filterValues { it in morphNames }
        val options = slots.options.mapValues { (_, o) ->
            o.copy(variants = o.variants.mapValues { (_, nodes) -> nodes.filter { asset.getFirstEntityByName(it) != 0 } })
        }
        val missing = (slots.colors.keys - colors.keys).map { "colors.$it" } + (slots.shapes.keys - shapes.keys).map { "shapes.$it" } +
            slots.options.flatMap { (g, o) -> o.variants.flatMap { (v, nodes) -> nodes.filter { asset.getFirstEntityByName(it) == 0 }.map { "options.$g.$v:$it" } } }
        if (missing.isNotEmpty()) logger.log(AvatarLogger.Level.Warn, "Appearance entries not found in the model: $missing", null)
        return AppearanceSlots(colors, shapes, options)
    }

    /** Gesture → clip length (ms) for every descriptor clip the GLB actually contains. */
    private fun probeClips(asset: FilamentAsset, desc: AvatarModelDescriptor): Map<AvatarGesture, Long> {
        if (desc.clips.isEmpty()) return emptyMap()
        val animator = asset.instance.animator
        val durations = (0 until animator.animationCount).associate { animator.getAnimationName(it) to animator.getAnimationDuration(it) }
        val found = mutableMapOf<AvatarGesture, Long>()
        desc.clips.forEach { (gesture, name) ->
            val sec = durations[name]
            if (sec == null || sec <= 0f) {
                logger.log(AvatarLogger.Level.Warn, "Descriptor clip '$name' for $gesture is not in the model; it plays face/head only", null)
            } else {
                found[gesture] = (sec * 1000f).roundToLong()
            }
        }
        return found
    }

    internal fun createAsset(): FilamentAsset {
        val buffer = glb ?: error("Model not loaded")
        buffer.rewind()
        val asset = assetLoader!!.createAsset(buffer) ?: throw IllegalArgumentException("gltfio could not parse the GLB")
        resourceLoader!!.loadResources(asset)
        asset.releaseSourceData()
        return asset
    }

    internal fun destroyAsset(asset: FilamentAsset) {
        assetLoader?.destroyAsset(asset)
    }

    internal val frameIntervalNanos: Long get() = 1_000_000_000L / maxFrameRate

    override fun createSurface(context: Context, poseSource: AvatarPoseSource): AvatarRenderSurface {
        check(!released) { "Renderer released" }
        val surface = FilamentSurface(this, context, poseSource, logger)
        surfaces += surface
        if (_state.value is RendererState.Ready) surface.onRendererReady()
        return surface
    }

    internal fun onSurfaceReleased(surface: FilamentSurface) {
        surfaces -= surface
    }

    override fun release() {
        if (released) return
        released = true
        scope.cancel()
        surfaces.toList().forEach { it.release() }
        surfaces.clear()
        resourceLoader?.destroy()
        assetLoader?.destroy()
        materials?.let { it.destroyMaterials(); it.destroy() }
        engine?.destroy()
        engine = null
        resourceLoader = null
        assetLoader = null
        materials = null
        glb = null
        _state.value = RendererState.Idle
    }

    /** For tests and debugging: the view classes are internal. */
    internal fun surfaceCount(): Int = surfaces.size

    internal companion object {
        @Suppress("unused")
        fun isRenderView(view: View): Boolean = view is android.view.TextureView
    }
}
