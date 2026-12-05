package io.github.elumalaioorsevagan.talkingavatar.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import io.github.elumalaioorsevagan.talkingavatar.AvatarLayoutState
import io.github.elumalaioorsevagan.talkingavatar.AvatarManager
import io.github.elumalaioorsevagan.talkingavatar.AvatarPosition
import io.github.elumalaioorsevagan.talkingavatar.AvatarPresentation
import io.github.elumalaioorsevagan.talkingavatar.AvatarState
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarRenderSurface
import io.github.elumalaioorsevagan.talkingavatar.render.AvatarStreamSession
import io.github.elumalaioorsevagan.talkingavatar.render.RendererState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * In-app floating avatar. Add it to any overlay-capable parent (`FrameLayout`,
 * `CoordinatorLayout`, `ConstraintLayout`, `RelativeLayout`, or the Activity's
 * `android.R.id.content`). It sizes itself in dp, positions itself with translation relative to
 * the parent's top-left corner, keeps clear of system bars and the keyboard, and can be dragged.
 *
 * Size, position and expanded state come from [AvatarManager.layout], so they survive Activity
 * recreation. Create instances with [createAvatarView] or [attachTo].
 *
 * No system overlay is used and no permission is required.
 *
 * Rendering: with [io.github.elumalaioorsevagan.talkingavatar.AvatarConfig.rendererFactory] set, the on-device renderer's
 * surface is added automatically and drawn only while [renderActive]. With a stream provider
 * (hybrid mode), the cloud stream view is shown on top while expanded and live. Until a renderer
 * is ready, a **2D placeholder silhouette** is drawn. It is not the avatar.
 */
@SuppressLint("ViewConstructor")
public class FloatingAvatarView internal constructor(
    context: Context,
    public val manager: AvatarManager,
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    /** Called on tap (in addition to [AvatarManager.dispatchClick]). */
    public var onAvatarClick: (() -> Unit)? = null

    /** Keep clear of status/navigation bars, display cutouts and the IME. Default true. */
    public var applySystemInsets: Boolean = true
        set(value) { field = value; requestPlacement() }

    /** Snap to the nearest side after dragging. Defaults to [io.github.elumalaioorsevagan.talkingavatar.AvatarConfig.snapToEdges]. */
    public var snapToEdges: Boolean = manager.config.snapToEdges

    public var style: AvatarViewStyle = AvatarViewStyle.Transparent
        set(value) { field = value; applyStyle() }

    private val _renderActive = MutableStateFlow(false)

    /**
     * True while the avatar is attached, visible and its host lifecycle is at least STARTED.
     * Renderers must not draw while this is false.
     */
    public val renderActive: StateFlow<Boolean> = _renderActive.asStateFlow()

    private var renderView: View? = null
    private var surface: AvatarRenderSurface? = null
    private var stream: AvatarStreamSession? = null
    private var rendererReady = false
    private var presentation = AvatarPresentation.OnDevice
    private var layoutState: AvatarLayoutState? = null
    private var avatarState: AvatarState = AvatarState.Idle
    private var insets = Edges()
    private var scope: CoroutineScope? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var aggregatedVisible = false

    private var sizeAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var pulse = 1f
    private var animateNextPlacement = false
    private var settling = false // snap/position animation in progress

    // Drag state
    private var downRawX = 0f
    private var downRawY = 0f
    private var startTx = 0f
    private var startTy = 0f
    private var dragging = false

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val lifecycleObserver = LifecycleEventObserver { _, _ -> updateRenderActive() }
    private val parentLayoutListener = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (r - l != or - ol || b - t != ob - ot) requestPlacement()
    }

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.talkingavatar_content_description)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                when (val shape = style.shape) {
                    AvatarShape.Circle -> outline.setOval(0, 0, view.width, view.height)
                    is AvatarShape.RoundedRect -> outline.setRoundRect(0, 0, view.width, view.height, shape.radiusDp * density)
                    AvatarShape.None -> outline.setRect(0, 0, view.width, view.height)
                }
                outline.alpha = if (style.castShadow) 1f else 0f
            }
        }
        val initial = manager.layout.value
        layoutParams = LayoutParams(dp(initial.size.widthDp), dp(initial.size.heightDp))
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, windowInsets ->
            val i = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            insets = Edges(i.left.toFloat(), i.top.toFloat(), i.right.toFloat(), i.bottom.toFloat())
            requestPlacement()
            windowInsets
        }
        applyStyle()
    }

    // ------------------------------------------------------------------ public API

    /** Convenience for [AvatarManager.setAvatarSize]. */
    public fun setAvatarSize(widthDp: Int, heightDp: Int, animate: Boolean = true): Unit =
        manager.setAvatarSize(widthDp, heightDp, animate)

    /** Convenience for [AvatarManager.setPosition]. */
    public fun setPosition(position: AvatarPosition, animate: Boolean = true): Unit =
        manager.setPosition(position, animate = animate)

    /**
     * Sets the view that renders the avatar (supplied by a renderer module). It fills this view
     * and is clipped to [AvatarViewStyle.shape]. `null` shows the 2D placeholder again.
     */
    public fun setRenderView(view: View?) {
        if (view === renderView) return
        renderView?.let { removeView(it) }
        renderView = view
        view?.let { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
        invalidate()
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (parent as? View)?.addOnLayoutChangeListener(parentLayoutListener)
        lifecycleOwner = findViewTreeLifecycleOwner()?.also { it.lifecycle.addObserver(lifecycleObserver) }
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch { manager.layout.collect(::applyLayoutState) }
        s.launch { manager.state.collect(::applyAvatarState) }
        attachRendering(s)
        ViewCompat.requestApplyInsets(this)
        updateRenderActive()
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        scope = null
        detachRendering()
        sizeAnimator?.cancel()
        pulseAnimator?.cancel()
        animate().cancel()
        settling = false
        (parent as? View)?.removeOnLayoutChangeListener(parentLayoutListener)
        lifecycleOwner?.lifecycle?.removeObserver(lifecycleObserver)
        lifecycleOwner = null
        super.onDetachedFromWindow()
        updateRenderActive()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        aggregatedVisible = isVisible
        updateRenderActive()
    }

    private fun updateRenderActive() {
        val started = lifecycleOwner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true
        val active = isAttachedToWindow && aggregatedVisible && started
        if (_renderActive.value != active) {
            _renderActive.value = active
            updatePulse()
            onPresentationInputsChanged()
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun attachRendering(s: CoroutineScope) {
        manager.obtainRenderer()?.let { r ->
            val created = r.createSurface(context, manager.poseSource)
            surface = created
            setRenderView(created.view)
            layoutState?.let { created.setViewSizeDp(it.size.widthDp, it.size.heightDp) }
            s.launch {
                manager.rendererState.collect { st ->
                    rendererReady = st is RendererState.Ready
                    invalidate()
                }
            }
        }
        manager.obtainStreamSession()?.let { session ->
            stream = session
            val v = session.view
            (v.parent as? ViewGroup)?.removeView(v) // moving from a previous Activity's view
            v.alpha = 0f
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            s.launch {
                manager.presentation.collect { p ->
                    presentation = p
                    v.animate().alpha(if (p == AvatarPresentation.Stream) 1f else 0f).setDuration(MOVE_ANIM_MS).start()
                    onPresentationInputsChanged()
                }
            }
        }
    }

    private fun detachRendering() {
        manager.reportViewVisible(this, false)
        surface?.release()
        surface = null
        setRenderView(null)
        stream?.view?.let { it.animate().cancel(); removeView(it) }
        stream = null
        rendererReady = false
    }

    private fun onPresentationInputsChanged() {
        val visible = _renderActive.value
        // The on-device renderer idles while the stream covers it.
        surface?.setActive(visible && presentation == AvatarPresentation.OnDevice)
        if (isAttachedToWindow) manager.reportViewVisible(this, visible)
    }

    // ------------------------------------------------------------------ layout state

    private fun applyLayoutState(state: AvatarLayoutState) {
        val previous = layoutState
        layoutState = state
        val targetW = dp(state.size.widthDp)
        val targetH = dp(state.size.heightDp)
        surface?.setViewSizeDp(state.size.widthDp, state.size.heightDp)
        val lp = layoutParams ?: LayoutParams(targetW, targetH)
        if (lp.width != targetW || lp.height != targetH) {
            if (state.animate && isLaidOut) animateSize(lp.width, lp.height, targetW, targetH) else setSizePx(targetW, targetH)
        }
        if (previous == null || previous.position != state.position || previous.margins != state.margins) {
            animateNextPlacement = state.animate && previous != null && isLaidOut
            requestPlacement()
        }
    }

    private fun setSizePx(w: Int, h: Int) {
        sizeAnimator?.cancel()
        val lp = layoutParams ?: LayoutParams(w, h)
        lp.width = w
        lp.height = h
        layoutParams = lp
    }

    private fun animateSize(fromW: Int, fromH: Int, toW: Int, toH: Int) {
        sizeAnimator?.cancel()
        sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SIZE_ANIM_MS
            interpolator = this@FloatingAvatarView.interpolator
            addUpdateListener {
                val f = it.animatedValue as Float
                val lp = layoutParams
                lp.width = (fromW + (toW - fromW) * f).roundToInt()
                lp.height = (fromH + (toH - fromH) * f).roundToInt()
                layoutParams = lp
            }
            start()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) invalidateOutline()
        place()
    }

    private fun requestPlacement() {
        if (isLaidOut) place() else requestLayout()
    }

    private fun currentBounds(): AvatarPlacement.Bounds? {
        val p = parent as? ViewGroup ?: return null
        if (p.width == 0 || p.height == 0 || width == 0) return null
        val s = layoutState ?: return null
        return AvatarPlacement.bounds(p.width.toFloat(), p.height.toFloat(), width.toFloat(), height.toFloat(), physicalMargins(s), activeInsets())
    }

    private fun place() {
        if (dragging || settling) return
        val p = parent as? ViewGroup ?: return
        val s = layoutState ?: return
        if (p.width == 0 || p.height == 0 || width == 0) return
        val (x, y) = AvatarPlacement.target(
            s.position, p.width.toFloat(), p.height.toFloat(), width.toFloat(), height.toFloat(),
            physicalMargins(s), activeInsets(), isRtl(), density,
        )
        val tx = x - left
        val ty = y - top
        if (animateNextPlacement) {
            animateNextPlacement = false
            settleTo(tx, ty, onEnd = null)
        } else {
            translationX = tx
            translationY = ty
        }
    }

    private fun settleTo(tx: Float, ty: Float, onEnd: (() -> Unit)?) {
        settling = true
        animate().translationX(tx).translationY(ty).setDuration(MOVE_ANIM_MS).setInterpolator(interpolator)
            .setListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    animate().setListener(null)
                    settling = false
                    if (!cancelled) onEnd?.invoke()
                }
            }).start()
    }

    private fun physicalMargins(s: AvatarLayoutState): Edges = AvatarPlacement.physicalMargins(
        s.margins.startDp * density, s.margins.topDp * density, s.margins.endDp * density, s.margins.bottomDp * density, isRtl(),
    )

    private fun activeInsets(): Edges = if (applySystemInsets) insets else Edges()

    private fun isRtl(): Boolean = layoutDirection == View.LAYOUT_DIRECTION_RTL

    private fun dp(value: Int): Int = (value * density).roundToInt()

    // ------------------------------------------------------------------ touch

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true // the avatar owns its touches

    @SuppressLint("ClickableViewAccessibility") // performClick is called on tap
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                if (settling) animate().cancel()
                startTx = translationX
                startTy = translationY
                dragging = false
                isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && layoutState?.draggable == true && hypot(dx, dy) > touchSlop) {
                    dragging = true
                    isPressed = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    val b = currentBounds() ?: return true
                    val (x, y) = AvatarPlacement.clamp(left + startTx + dx, top + startTy + dy, b)
                    translationX = x - left
                    translationY = y - top
                }
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                if (dragging) endDrag() else performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                if (dragging) endDrag()
            }
        }
        return true
    }

    private fun endDrag() {
        dragging = false
        val b = currentBounds()
        val x = left + translationX
        val y = top + translationY
        val commit = { fx: Float, fy: Float ->
            manager.setPosition(AvatarPosition.Absolute(fx / density, fy / density), animate = false)
        }
        if (b != null && snapToEdges) {
            val sx = AvatarPlacement.snapX(x, b)
            settleTo(sx - left, translationY) { commit(sx, y) }
        } else {
            commit(x, y)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        onAvatarClick?.invoke()
        manager.dispatchClick()
        return true
    }

    // ------------------------------------------------------------------ drawing

    private fun applyStyle() {
        translationZ = style.elevationDp * density
        invalidateOutline()
        updatePulse()
        invalidate()
    }

    private fun applyAvatarState(state: AvatarState) {
        avatarState = state
        val label = when (state) {
            AvatarState.Idle -> R.string.talkingavatar_state_idle
            AvatarState.Listening -> R.string.talkingavatar_state_listening
            AvatarState.Thinking -> R.string.talkingavatar_state_thinking
            AvatarState.Speaking -> R.string.talkingavatar_state_speaking
            AvatarState.Happy, AvatarState.Confused -> R.string.talkingavatar_state_idle
            AvatarState.Error -> R.string.talkingavatar_state_error
            AvatarState.Stopped -> R.string.talkingavatar_state_idle
        }
        ViewCompat.setStateDescription(this, context.getString(label))
        updatePulse()
        invalidate()
    }

    private fun indicatorColor(): Int? {
        val ind = style.indicator ?: return null
        return when (avatarState) {
            AvatarState.Listening -> ind.listeningColor
            AvatarState.Thinking -> ind.thinkingColor
            AvatarState.Speaking -> ind.speakingColor
            AvatarState.Error -> ind.errorColor
            else -> null
        }
    }

    private fun updatePulse() {
        val shouldPulse = style.indicator?.pulse == true && _renderActive.value &&
            (avatarState == AvatarState.Listening || avatarState == AvatarState.Thinking) && indicatorColor() != null
        if (shouldPulse && pulseAnimator == null) {
            pulseAnimator = ValueAnimator.ofFloat(1f, 0.35f).apply {
                duration = PULSE_MS
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (!shouldPulse && pulseAnimator != null) {
            pulseAnimator?.cancel()
            pulseAnimator = null
            pulse = 1f
        }
    }

    private fun shapeRect(inset: Float) {
        rect.set(inset, inset, width - inset, height - inset)
    }

    private fun Canvas.drawShape(paint: Paint, inset: Float) {
        shapeRect(inset)
        when (val shape = style.shape) {
            AvatarShape.Circle -> drawOval(rect, paint)
            is AvatarShape.RoundedRect -> {
                val r = (shape.radiusDp * density - inset).coerceAtLeast(0f)
                drawRoundRect(rect, r, r, paint)
            }
            AvatarShape.None -> drawRect(rect, paint)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (Color.alpha(style.backgroundColor) != 0) {
            fillPaint.color = style.backgroundColor
            canvas.drawShape(fillPaint, 0f)
        }
        if (renderView == null || !rendererReady) drawPlaceholder(canvas)
    }

    /** Neutral head-and-shoulders silhouette shown until a renderer is attached. Not the avatar. */
    private fun drawPlaceholder(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h)
        placeholderPaint.shader = LinearGradient(0f, 0f, 0f, h, 0xFF9AA9BC.toInt(), 0xFF6F7F94.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(w / 2f, h * 0.40f, s * 0.19f, placeholderPaint)
        rect.set(w / 2f - s * 0.36f, h * 0.64f, w / 2f + s * 0.36f, h * 0.64f + s * 0.62f)
        canvas.drawOval(rect, placeholderPaint)
        placeholderPaint.shader = null
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (style.borderWidthDp > 0f && Color.alpha(style.borderColor) != 0) {
            val bw = style.borderWidthDp * density
            strokePaint.strokeWidth = bw
            strokePaint.color = style.borderColor
            canvas.drawShape(strokePaint, bw / 2f)
        }
        val color = indicatorColor()
        val ind = style.indicator
        if (color != null && ind != null) {
            val iw = ind.widthDp * density
            strokePaint.strokeWidth = iw
            strokePaint.color = color
            strokePaint.alpha = (Color.alpha(color) * pulse).roundToInt()
            canvas.drawShape(strokePaint, iw / 2f)
        }
    }

    // ------------------------------------------------------------------ testing hooks

    internal val isSettlingForTest: Boolean get() = settling || (sizeAnimator?.isRunning == true)

    /** The on-device render surface, if a renderer is configured (for tests/debug tooling). */
    public val renderSurface: AvatarRenderSurface? get() = surface

    private companion object {
        private const val SIZE_ANIM_MS = 260L
        private const val MOVE_ANIM_MS = 220L
        private const val PULSE_MS = 700L
    }
}
