package dev.texto.privacy

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.NestedScrollingParent3
import androidx.core.view.NestedScrollingParentHelper
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import dev.octoshrimpy.quik.R
import kotlin.math.abs

/**
 * Drag up to collapse the header area; two-finger pull down at the top to unlock Private Vault.
 * Uses synchronous header height updates + immediate sibling window-Y offsetting during nested
 * scrolls so RecyclerView's getLocationInWindow() stays in lockstep with touch coordinates
 * (preventing the 1-3px vertical oscillation/jitter while collapsing the header).
 */
class ReachableMessagesLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ConstraintLayout(context, attrs), NestedScrollingParent3 {

    private val privateGesture = TwoFingerPull()
    private var twoFingerStartY = -1f
    private var twoFingerInitialHeight = 0

    private val nestedHelper = NestedScrollingParentHelper(this)
    var onPrivatePull: (() -> Unit)? = null
    var privatePullEnabled = true
    var restingSubtitle = "Messages, comfortably within reach"

    private var downX = 0f
    private var downY = 0f
    private var initialHeight = 0
    private var dragging = false
    private var settle: android.animation.ValueAnimator? = null
    private var initialLayout = true
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val minHeaderHeight get() = dp(72)
    private val restingHeight
        get() = when (SkinPresets.id(context)) {
            "pixel", "motorola" -> dp(104)
            "oppo", "xiaomi", "vivo", "nothing" -> dp(152)
            else -> (height * 0.30f).toInt().coerceIn(dp(160), dp(280))
        }

    private val header get() = findViewById<View>(R.id.textoHeader)

    private fun currentHeaderHeight(): Int {
        val h = header.layoutParams?.height ?: header.height
        return if (h > 0) h else header.height.coerceAtLeast(minHeaderHeight)
    }

    private fun applyHeaderHeight(targetHeight: Int, syncOffset: Boolean = false) {
        val hdr = header ?: return
        val lp = hdr.layoutParams ?: return
        val oldHeight = if (lp.height > 0) lp.height else hdr.height
        if (oldHeight == targetHeight) return
        val delta = targetHeight - oldHeight
        lp.height = targetHeight
        hdr.layoutParams = lp

        // Synchronously shift dependent sibling views so RecyclerView's dispatchNestedPreScroll
        // measures the updated window Y on the exact same frame (eliminates scroll jitter).
        if (syncOffset && delta != 0 && hdr.isLaidOut) {
            hdr.bottom += delta
            val ids = intArrayOf(
                R.id.textoGroupTabs,
                R.id.vaultGroupTabs,
                R.id.toolbar,
                R.id.privateSearch,
                R.id.recyclerView,
                R.id.empty,
                R.id.privateEmpty
            )
            for (id in ids) {
                val child = findViewById<View>(id) ?: continue
                if (child.visibility == View.GONE) continue
                if (id == R.id.recyclerView || id == R.id.empty) {
                    child.top += delta
                } else {
                    child.offsetTopAndBottom(delta)
                }
            }
        }
    }

    private fun settleTo(value: Int) {
        settle?.cancel()
        if (TextoAppearance.prefs(context).getBoolean("reduce_motion", false)) {
            applyHeaderHeight(value, syncOffset = false)
            return
        }
        settle = android.animation.ValueAnimator.ofInt(currentHeaderHeight(), value).apply {
            duration = 200
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener { applyHeaderHeight(it.animatedValue as Int, syncOffset = false) }
            start()
        }
    }

    private fun syncSubtitleText() {
        val sub = findViewById<TextView>(R.id.textoSubtitle) ?: return
        if (sub.visibility == View.VISIBLE && sub.text.toString() != restingSubtitle) {
            sub.text = restingSubtitle
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val list = findViewById<RecyclerView>(R.id.recyclerView)
        val nav = findViewById<View>(R.id.textoNavigation)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL -> {
                privateGesture.reset()
                twoFingerStartY = -1f
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val aboveNav = nav == null || nav.visibility != View.VISIBLE ||
                    (event.getY(0) < nav.top && event.getY(1) < nav.top)
                val atTop = list == null || !list.canScrollVertically(-1) ||
                    (event.getY(0) < list.top && event.getY(1) < list.top)
                if (event.pointerCount == 2 && privatePullEnabled && header.visibility == View.VISIBLE && atTop && aboveNav) {
                    settle?.cancel()
                    privateGesture.begin(event.getPointerId(0), event.getY(0), event.getPointerId(1), event.getY(1))
                    twoFingerStartY = (event.getY(0) + event.getY(1)) * 0.5f
                    twoFingerInitialHeight = currentHeaderHeight()
                } else {
                    privateGesture.reset()
                    twoFingerStartY = -1f
                }
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 2) {
                privateGesture.move(event.getPointerId(0), event.getY(0), event.getPointerId(1), event.getY(1), dp(72).toFloat())
                if (twoFingerStartY > 0f && privatePullEnabled && header.visibility == View.VISIBLE) {
                    val avgDy = ((event.getY(0) + event.getY(1)) * 0.5f) - twoFingerStartY
                    if (avgDy > 0f) {
                        val next = (twoFingerInitialHeight + avgDy * 0.65f).toInt()
                            .coerceIn(minHeaderHeight, restingHeight + dp(110))
                        applyHeaderHeight(next, syncOffset = false)
                        syncSubtitleText()
                    }
                }
            }
        }
        val result = super.dispatchTouchEvent(event)
        if ((event.actionMasked == MotionEvent.ACTION_POINTER_UP || event.actionMasked == MotionEvent.ACTION_UP) && privateGesture.armed) {
            val unlock = privatePullEnabled && header.visibility == View.VISIBLE &&
                (list == null || !list.canScrollVertically(-1))
            privateGesture.reset()
            twoFingerStartY = -1f
            dragging = false
            syncSubtitleText()
            if (unlock) {
                settleTo(restingHeight)
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                onPrivatePull?.invoke()
                return true
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            privateGesture.reset()
            if (twoFingerStartY > 0f) {
                twoFingerStartY = -1f
                if (currentHeaderHeight() > restingHeight) settleTo(restingHeight)
            }
            syncSubtitleText()
        }
        return result
    }

    override fun onDetachedFromWindow() {
        settle?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        post { if (header.visibility == View.VISIBLE) applyHeaderHeight(restingHeight) }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (initialLayout && h > 0) {
            initialLayout = false
            post { if (header.visibility == View.VISIBLE) applyHeaderHeight(restingHeight) }
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (header.visibility != View.VISIBLE) return super.onInterceptTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                settle?.cancel()
                downX = event.x
                downY = event.y
                initialHeight = currentHeaderHeight()
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - downY
                val list = findViewById<RecyclerView>(R.id.recyclerView)
                val nav = findViewById<View>(R.id.textoNavigation)
                if ((nav != null && downY >= nav.top) || (list != null && downY >= list.top)) {
                    return false // RecyclerView uses nested scrolling; never steal its fling.
                }
                if (abs(dy) > slop && abs(dy) > abs(event.x - downX) * 1.4f &&
                    ((dy < 0 && initialHeight > minHeaderHeight) || (dy > 0 && (list == null || !list.canScrollVertically(-1))))
                ) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - downY
                val next = (initialHeight + dy * 0.65f).toInt()
                    .coerceIn(minHeaderHeight, restingHeight + dp(110))
                applyHeaderHeight(next, syncOffset = false)
                syncSubtitleText()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cur = currentHeaderHeight()
                val target = if (cur > restingHeight) restingHeight else cur
                settleTo(target)
                dragging = false
                syncSubtitleText()
            }
        }
        return true
    }

    override fun onStartNestedScroll(child: View, target: View, axes: Int, type: Int) =
        header.visibility == View.VISIBLE && axes and ViewCompat.SCROLL_AXIS_VERTICAL != 0

    override fun onStartNestedScroll(child: View, target: View, axes: Int) =
        onStartNestedScroll(child, target, axes, ViewCompat.TYPE_TOUCH)

    override fun onNestedScrollAccepted(child: View, target: View, axes: Int, type: Int) {
        settle?.cancel()
        nestedHelper.onNestedScrollAccepted(child, target, axes, type)
    }

    override fun onNestedScrollAccepted(child: View, target: View, axes: Int) =
        onNestedScrollAccepted(child, target, axes, ViewCompat.TYPE_TOUCH)

    override fun getNestedScrollAxes() = nestedHelper.nestedScrollAxes

    override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray, type: Int) {
        if (dy == 0) return
        val current = currentHeaderHeight()
        val amount = when {
            dy > 0 && current > minHeaderHeight -> dy.coerceAtMost(current - minHeaderHeight)
            dy < 0 && !target.canScrollVertically(-1) && current < restingHeight ->
                -((-dy).coerceAtMost(restingHeight - current))
            else -> 0
        }
        if (amount != 0) {
            applyHeaderHeight(current - amount, syncOffset = true)
            consumed[1] += amount
        }
    }

    override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray) =
        onNestedPreScroll(target, dx, dy, consumed, ViewCompat.TYPE_TOUCH)

    override fun onNestedScroll(
        target: View,
        dxConsumed: Int,
        dyConsumed: Int,
        dxUnconsumed: Int,
        dyUnconsumed: Int,
        type: Int,
        consumed: IntArray
    ) {
        if (dyUnconsumed < 0 && type == ViewCompat.TYPE_TOUCH && !target.canScrollVertically(-1)) {
            val current = currentHeaderHeight()
            val next = (current - dyUnconsumed * 0.55f).toInt().coerceAtMost(restingHeight + dp(110))
            applyHeaderHeight(next, syncOffset = true)
            consumed[1] += dyUnconsumed
            syncSubtitleText()
        }
    }

    override fun onNestedScroll(target: View, dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int, type: Int) =
        onNestedScroll(target, dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, type, IntArray(2))

    override fun onNestedScroll(target: View, dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int) =
        onNestedScroll(target, dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, ViewCompat.TYPE_TOUCH)

    override fun onStopNestedScroll(target: View, type: Int) {
        nestedHelper.onStopNestedScroll(target, type)
        if (currentHeaderHeight() > restingHeight) settleTo(restingHeight)
        syncSubtitleText()
    }

    override fun onStopNestedScroll(target: View) = onStopNestedScroll(target, ViewCompat.TYPE_TOUCH)
    override fun onNestedFling(target: View, velocityX: Float, velocityY: Float, consumed: Boolean) = false
    override fun onNestedPreFling(target: View, velocityX: Float, velocityY: Float) = false

    override fun performAccessibilityAction(action: Int, args: android.os.Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && privatePullEnabled) {
            onPrivatePull?.invoke()
            return true
        }
        return super.performAccessibilityAction(action, args)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (privatePullEnabled) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, "Private messages"))
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
