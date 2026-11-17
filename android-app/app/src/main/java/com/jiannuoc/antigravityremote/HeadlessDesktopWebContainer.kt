package com.jiannuoc.antigravityremote

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout

/**
 * Hosts the Antigravity Web client at full desktop dimensions (1080dp wide) behind
 * the opaque native UI layer so Chromium keeps WebSockets, React fibers, and rAF active
 * with Desktop sidebar + conversation pane + composer permanently mounted.
 */
class HeadlessDesktopWebContainer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    init {
        clipChildren = true
        clipToPadding = true
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = true

    override fun onTouchEvent(event: MotionEvent?): Boolean = true

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentW = MeasureSpec.getSize(widthMeasureSpec)
        val parentH = MeasureSpec.getSize(heightMeasureSpec)
        val measuredW = resolveSize(parentW, widthMeasureSpec)
        val measuredH = resolveSize(parentH, heightMeasureSpec)
        setMeasuredDimension(measuredW, measuredH)

        val density = resources.displayMetrics.density
        val desktopWidthPx = (1080f * density).toInt().coerceAtLeast(measuredW)
        val desktopHeightPx = maxOf(measuredH, (800f * density).toInt())
        val childWSpec = MeasureSpec.makeMeasureSpec(desktopWidthPx, MeasureSpec.EXACTLY)
        val childHSpec = MeasureSpec.makeMeasureSpec(desktopHeightPx, MeasureSpec.EXACTLY)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.GONE) {
                child.measure(childWSpec, childHSpec)
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.GONE) {
                child.layout(0, 0, child.measuredWidth, child.measuredHeight)
            }
        }
    }
}
