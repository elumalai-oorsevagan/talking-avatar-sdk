package io.github.elumalaioorsevagan.talkingavatar.render

import io.github.elumalaioorsevagan.talkingavatar.AvatarDebugApi
import io.github.elumalaioorsevagan.talkingavatar.AvatarGesture

import android.content.Context
import android.view.View
import io.github.elumalaioorsevagan.talkingavatar.AvatarError
import io.github.elumalaioorsevagan.talkingavatar.AvatarLogger
import io.github.elumalaioorsevagan.talkingavatar.AvatarAppearance
import kotlinx.coroutines.flow.StateFlow

/** What a loaded model supports. */
public data class ModelInfo(
    val name: String,
    val supportedBlendshapes: Set<Blendshape>,
    val supportedJoints: Set<AvatarJoint>,
    val license: String?,
    /** Gestures the model has a glTF clip for, with the clip length in ms. Others play face/head-only. */
    val gestureClips: Map<AvatarGesture, Long> = emptyMap(),
    /** Appearance parameters present in this model (colour slots, shapes, options). */
    val appearance: AppearanceSlots = AppearanceSlots(),
)

public sealed interface RendererState {
    public data object Idle : RendererState
    public data object Loading : RendererState
    public data class Ready(val model: ModelInfo) : RendererState
    public data class Failed(val error: AvatarError) : RendererState
}

/**
 * Renderer SPI (implemented by `avatar-renderer-filament`). One renderer per SDK instance; it
 * may create several surfaces (for example during an Activity transition). All calls happen on
 * the main thread.
 */
public interface AvatarRenderer {
    public val state: StateFlow<RendererState>

    /** Starts loading the model if not already loaded. Idempotent. */
    public fun load()

    /** Creates a drawing surface that pulls poses from [poseSource] each frame while active. */
    public fun createSurface(context: Context, poseSource: AvatarPoseSource): AvatarRenderSurface

    /** Frees GPU resources. Surfaces created earlier become inert. */
    public fun release()

    /**
     * Replaces the model at runtime. The current model keeps rendering until the new one is ready; then
     * [state] becomes `Ready` with the new [ModelInfo] and every surface switches. On failure the current
     * model stays and [onResult] gets the error. [onResult] is called on the main thread; a newer call
     * supersedes an unfinished one (its [onResult] isn't called).
     *
     * @return false if this renderer can't switch models (the default)
     */
    public fun switchModel(model: AvatarModelSource, onResult: (AvatarError?) -> Unit): Boolean = false

    /** Applies colours, shapes and options to every surface, now and after later model switches. */
    public fun setAppearance(appearance: AvatarAppearance) {}

    public fun interface Factory {
        public fun create(context: Context, model: AvatarModelSource, logger: AvatarLogger): AvatarRenderer
    }
}

/** One on-screen drawing surface. */
public interface AvatarRenderSurface {
    /** The view to display (transparent background). */
    public val view: View

    /** Render only while active (visible, host started). Inactive surfaces don't schedule frames. */
    public fun setActive(active: Boolean)

    /** Selects camera framing for the current view size, in dp. */
    public fun setViewSizeDp(widthDp: Int, heightDp: Int)

    /** Frames rendered so far (for tests and the debug panel). */
    public val framesRendered: Long

    /** Live rendering statistics for debug panels, or null if the renderer doesn't measure them. */
    @AvatarDebugApi
    public val stats: RenderStats? get() = null

    public fun release()
}

/**
 * Rendering statistics of one surface (debug only).
 *
 * @property fps frames actually rendered per second, measured over about the last second
 * @property avgFrameCostMs main-thread cost per frame (pose + render submission), averaged over the last window
 * @property widthPx render target size in pixels
 * @property frameIntervalMultiplier adaptive throttle: 1 = configured rate, 2 = half rate, …
 * @property framing camera framing preset in use (e.g. "head", "bust")
 */
@AvatarDebugApi
public data class RenderStats(
    val fps: Float,
    val avgFrameCostMs: Float,
    val widthPx: Int,
    val heightPx: Int,
    val frameIntervalMultiplier: Int,
    val framesRendered: Long,
    val framing: String?,
)
