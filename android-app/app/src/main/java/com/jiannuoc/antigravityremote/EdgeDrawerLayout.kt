package com.jiannuoc.antigravityremote

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Smooth physics-animated sidebar drawer container supporting left-edge drag to open,
 * horizontal swipe anywhere on the open drawer to close, and subtle workspace depth scaling.
 */
class EdgeDrawerLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var workspaceView: View? = null
    private var overlayView: View? = null
    private var scrimView: View? = null
    private var panelView: View? = null
    private var onOpenStateChanged: ((Boolean) -> Unit)? = null
    var onWillDragOpen: (() -> Unit)? = null

    var isSwipeEnabled: Boolean = false
    var isDrawerOpen: Boolean = false
        private set

    private var progress: Float = 0f
    private var isDragging: Boolean = false
    private var gestureRejected: Boolean = false
    private var startX: Float = 0f
    private var startY: Float = 0f
    private var dragStartProgress: Float = 0f
    private var velocityTracker: VelocityTracker? = null
    private var animator: ValueAnimator? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    fun attachViews(
        workspace: View,
        overlay: View,
        scrim: View,
        panel: View,
        onStateChanged: (Boolean) -> Unit
    ) {
        workspaceView = workspace
        overlayView = overlay
        scrimView = scrim
        panelView = panel
        onOpenStateChanged = onStateChanged

        scrim.setOnClickListener {
            if (isDrawerOpen && !isDragging) {
                closeDrawer(animate = true)
            }
        }
        applyProgress(0f)
    }

    fun openDrawer(animate: Boolean = true) {
        val overlay = overlayView ?: return
        val panel = panelView ?: return
        animator?.cancel()
        onWillDragOpen?.invoke()
        overlay.visibility = View.VISIBLE

        if (!animate) {
            isDrawerOpen = true
            applyProgress(1f)
            onOpenStateChanged?.invoke(true)
            return
        }

        // Wait a frame if panel has never been laid out so width is known
        if (panel.width == 0) {
            panel.post {
                startProgressAnimation(from = progress, to = 1f, durationMs = 320L, targetOpen = true)
            }
        } else {
            startProgressAnimation(from = progress, to = 1f, durationMs = 320L, targetOpen = true)
        }
    }

    fun closeDrawer(animate: Boolean = true) {
        animator?.cancel()
        if (!animate) {
            isDrawerOpen = false
            applyProgress(0f)
            onOpenStateChanged?.invoke(false)
            return
        }
        startProgressAnimation(from = progress, to = 0f, durationMs = 260L, targetOpen = false)
    }

    private fun startProgressAnimation(
        from: Float,
        to: Float,
        durationMs: Long,
        targetOpen: Boolean
    ) {
        animator?.cancel()
        isDrawerOpen = targetOpen
        if (targetOpen) {
            overlayView?.visibility = View.VISIBLE
        }
        setHardwareLayers(true)
        animator = ValueAnimator.ofFloat(from, to).apply {
            duration = durationMs
            interpolator = this@EdgeDrawerLayout.interpolator
            addUpdateListener { anim ->
                applyProgress(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    setHardwareLayers(false)
                    if (!cancelled) {
                        isDrawerOpen = targetOpen
                        applyProgress(to)
                        onOpenStateChanged?.invoke(targetOpen)
                    }
                }
            })
            start()
        }
    }

    private fun setHardwareLayers(enabled: Boolean) {
        val layerType = if (enabled) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        panelView?.setLayerType(layerType, null)
        workspaceView?.setLayerType(layerType, null)
    }

    private fun applyProgress(p: Float) {
        val clamped = p.coerceIn(0f, 1f)
        progress = clamped

        val overlay = overlayView
        val panel = panelView
        val scrim = scrimView
        val ws = workspaceView

        val panelWidth = (panel?.width?.takeIf { it > 0 } ?: dp(320)).toFloat()
        if (overlay != null) {
            overlay.visibility = if (clamped <= 0.001f && !isDragging) View.GONE else View.VISIBLE
        }
        if (panel != null) {
            panel.translationX = -panelWidth * (1f - clamped)
        }
        if (scrim != null) {
            scrim.alpha = clamped
        }
        if (ws != null) {
            if (ws.width > 0) {
                ws.pivotX = ws.width.toFloat()
                ws.pivotY = ws.height * 0.5f
            }
            val scale = 1f - 0.025f * clamped
            ws.scaleX = scale
            ws.scaleY = scale
            ws.translationX = dpF(8) * clamped
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isSwipeEnabled && !isDrawerOpen) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                isDragging = false
                gestureRejected = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                if (!isDrawerOpen && startX > dpF(26)) {
                    gestureRejected = true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (gestureRejected) return false
                velocityTracker?.addMovement(ev)
                val dx = ev.x - startX
                val dy = ev.y - startY

                if (!isDrawerOpen) {
                    if (abs(dy) > touchSlop && abs(dy) >= abs(dx)) {
                        gestureRejected = true
                        return false
                    }
                    if (dx > touchSlop && abs(dx) > abs(dy) * 1.2f) {
                        beginDrag(ev.x)
                        return true
                    }
                } else {
                    if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        gestureRejected = true
                        return false
                    }
                    if (dx < -touchSlop && abs(dx) > abs(dy) * 1.2f) {
                        beginDrag(ev.x)
                        return true
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                recycleVelocityTracker()
                isDragging = false
            }
        }
        return false
    }

    private fun beginDrag(currentX: Float) {
        animator?.cancel()
        isDragging = true
        if (!isDrawerOpen) {
            onWillDragOpen?.invoke()
            overlayView?.visibility = View.VISIBLE
        }
        dragStartProgress = progress
        startX = currentX
        setHardwareLayers(true)
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isDragging) return super.onTouchEvent(ev)
        velocityTracker?.addMovement(ev)

        val panelWidth = (panelView?.width?.takeIf { it > 0 } ?: dp(320)).toFloat()
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val deltaP = (ev.x - startX) / panelWidth
                applyProgress((dragStartProgress + deltaP).coerceIn(0f, 1f))
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                recycleVelocityTracker()
                isDragging = false
                setHardwareLayers(false)

                val shouldOpen = vx > dpF(380) || (vx > -dpF(380) && progress > 0.36f)
                if (shouldOpen) {
                    openDrawer(animate = true)
                } else {
                    closeDrawer(animate = true)
                }
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun dpF(value: Int): Float = value * resources.displayMetrics.density
}
