package com.lonerxone.siphon.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView

/**
 * Custom WebView that strictly owns its vertical scroll gestures inside Jetpack Compose.
 *
 * Root cause of the scroll-up bug on YouTube and other mobile SPAs:
 * 1. Inside Compose AndroidView, AndroidViewHolder acts as a NestedScrollingParent3 and can
 *    intercept downward drags (scrolling up toward the top of the page).
 * 2. Without explicit MATCH_PARENT layout params and requestDisallowInterceptTouchEvent(true),
 *    parent containers or pull-to-refresh wrappers steal the upward scroll gesture.
 *
 * Fix:
 * - Disable nested scrolling on the WebView so Compose ancestors never hijack vertical deltas.
 * - Claim touch interception on ACTION_DOWN so Chromium always processes both root and inner
 *   DOM scrolling (e.g. YouTube feed, comments, Instagram, TikTok, X, Reddit).
 * - Only release parent interception in onOverScrolled when scrollY == 0 and clampedY == true
 *   and !canScrollVertically(-1), so pull-to-refresh only activates from the true top.
 */
class SiphonWebView(context: Context) : WebView(context) {

    var onTopStateChanged: ((isAtTop: Boolean) -> Unit)? = null
    private var lastReportedTop = true
    private var startY = 0f

    init {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        isFocusable = true
        isFocusableInTouchMode = true
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = false
        isNestedScrollingEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    fun isStrictlyAtTop(): Boolean = scrollY <= 0 && !canScrollVertically(-1)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = event.y
                // Always claim the gesture first so neither Compose nor SwipeRefreshLayout
                // can steal an upward scroll (downward finger drag).
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val draggingDown = event.y - startY > 12f
                if (!draggingDown || !isStrictlyAtTop()) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        val atTop = clampedY && scrollY <= 0 && !canScrollVertically(-1)
        if (atTop) {
            // Only allow pull-to-refresh when Chromium confirms we hit the true top boundary
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        notifyTopState(scrollY <= 0 && !canScrollVertically(-1))
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        notifyTopState(t <= 0 && !canScrollVertically(-1))
    }

    private fun notifyTopState(atTop: Boolean) {
        if (atTop != lastReportedTop) {
            lastReportedTop = atTop
            onTopStateChanged?.invoke(atTop)
        }
    }
}
