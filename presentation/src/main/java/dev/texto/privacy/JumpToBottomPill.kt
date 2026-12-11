package dev.texto.privacy

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.octoshrimpy.quik.R

/**
 * Floating jump-to-bottom pill for ComposeActivity.
 * Stays hidden when at the bottom of the conversation, appears when scrolled up > 3 messages,
 * and morphs into an accent "New message" badge when incoming SMS arrive while reading older messages.
 */
class JumpToBottomPill(
    private val activity: Activity,
    root: ConstraintLayout,
    private val recyclerView: RecyclerView,
    private val adapter: RecyclerView.Adapter<*>,
    private val onReachedBottomWithUnread: () -> Unit = {}
) {
    private val d = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val pill: LinearLayout
    private val dotView: View
    private val labelView: TextView
    private val arrowView: ImageView

    private var unreadWhileScrolledUp = 0
    private var initialLoadSettled = false
    private var lastKnownCount = 0
    private var lastThreadKey: Any? = null

    private val dataObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() {
            lastKnownCount = adapter.itemCount
            recyclerView.post { refreshVisibility() }
        }

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
            val total = adapter.itemCount
            val appendedAtBottom = positionStart >= total - itemCount
            if (initialLoadSettled && appendedAtBottom && !isNearBottom()) {
                unreadWhileScrolledUp += itemCount
            }
            lastKnownCount = total
            recyclerView.post { refreshVisibility() }
        }

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
            lastKnownCount = adapter.itemCount
            recyclerView.post { refreshVisibility() }
        }
    }

    init {
        dotView = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(6)
                gravity = Gravity.CENTER_VERTICAL
            }
            visibility = View.GONE
        }

        labelView = TextView(activity).apply {
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            includeFontPadding = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(4)
                gravity = Gravity.CENTER_VERTICAL
            }
        }

        arrowView = ImageView(activity).apply {
            setImageResource(R.drawable.ic_keyboard_arrow_down_black_24dp)
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        }

        pill = LinearLayout(activity).apply {
            id = View.generateViewId()
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            elevation = 8f * d
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            visibility = View.GONE
            contentDescription = "Jump to latest message"
            addView(dotView)
            addView(labelView)
            addView(arrowView)
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                jumpToBottom()
            }
        }

        val lp = ConstraintLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomToBottom = recyclerView.id
            endToEnd = recyclerView.id
            marginEnd = dp(14)
            bottomMargin = dp(12)
        }
        root.addView(pill, lp)

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) initialLoadSettled = true
                refreshVisibility()
            }
        })

        adapter.registerAdapterDataObserver(dataObserver)
    }

    fun onThreadBound(threadKey: Any?) {
        if (lastThreadKey != threadKey) {
            lastThreadKey = threadKey
            unreadWhileScrolledUp = 0
            initialLoadSettled = false
            lastKnownCount = adapter.itemCount
            pill.visibility = View.GONE
            recyclerView.postDelayed({
                initialLoadSettled = true
                refreshVisibility()
            }, 350L)
        }
    }

    private fun isNearBottom(): Boolean {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return true
        val total = adapter.itemCount
        if (total <= 3) return true
        val lastVisible = lm.findLastVisibleItemPosition()
        return lastVisible == RecyclerView.NO_POSITION || lastVisible >= total - 2
    }

    private fun isScrolledFarEnoughForButton(): Boolean {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return false
        val total = adapter.itemCount
        if (total <= 4) return false
        val lastVisible = lm.findLastVisibleItemPosition()
        if (lastVisible == RecyclerView.NO_POSITION) return false
        return lastVisible < total - 3
    }

    private fun refreshVisibility() {
        if (recyclerView.visibility != View.VISIBLE || adapter.itemCount == 0) {
            hidePill()
            return
        }

        if (isNearBottom()) {
            val hadUnread = unreadWhileScrolledUp > 0
            unreadWhileScrolledUp = 0
            hidePill()
            if (hadUnread) {
                onReachedBottomWithUnread()
            }
            return
        }

        if (unreadWhileScrolledUp > 0 || isScrolledFarEnoughForButton()) {
            styleAndShowPill()
        } else {
            hidePill()
        }
    }

    private fun styleAndShowPill() {
        val hasUnread = unreadWhileScrolledUp > 0
        val accent = TextoAppearance.accent(activity)

        if (hasUnread) {
            val onAccent = TextoAppearance.onAccent(activity)
            val bg = GradientDrawable().apply {
                cornerRadius = 999f
                setColor(accent)
            }
            pill.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null)
            pill.setPadding(dp(14), dp(9), dp(10), dp(9))
            dotView.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(onAccent)
            }
            dotView.visibility = View.VISIBLE
            labelView.setTextColor(onAccent)
            labelView.text = if (unreadWhileScrolledUp == 1) "New message" else "$unreadWhileScrolledUp new"
            labelView.visibility = View.VISIBLE
            arrowView.imageTintList = ColorStateList.valueOf(onAccent)
        } else {
            pill.background = TextoAppearance.card(activity)
            pill.setPadding(dp(9), dp(9), dp(9), dp(9))
            dotView.visibility = View.GONE
            labelView.visibility = View.GONE
            arrowView.imageTintList = ColorStateList.valueOf(TextoAppearance.controlColor(activity))
        }

        val reduceMotion = TextoAppearance.prefs(activity).getBoolean("reduce_motion", false)
        if (pill.visibility != View.VISIBLE) {
            pill.animate().cancel()
            pill.visibility = View.VISIBLE
            if (!reduceMotion) {
                pill.alpha = 0f
                pill.scaleX = 0.85f
                pill.scaleY = 0.85f
                pill.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(150L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                pill.alpha = 1f
                pill.scaleX = 1f
                pill.scaleY = 1f
            }
        }
    }

    private fun hidePill() {
        if (pill.visibility != View.VISIBLE) return
        val reduceMotion = TextoAppearance.prefs(activity).getBoolean("reduce_motion", false)
        pill.animate().cancel()
        if (reduceMotion) {
            pill.visibility = View.GONE
            return
        }
        pill.animate()
            .alpha(0f)
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(120L)
            .withEndAction {
                pill.visibility = View.GONE
                pill.alpha = 1f
                pill.scaleX = 1f
                pill.scaleY = 1f
            }
            .start()
    }

    fun jumpToBottom() {
        val total = adapter.itemCount
        if (total <= 0) return
        val hadUnread = unreadWhileScrolledUp > 0
        unreadWhileScrolledUp = 0
        hidePill()

        val lastIndex = total - 1
        val lm = recyclerView.layoutManager as? LinearLayoutManager
        val currentLast = lm?.findLastVisibleItemPosition() ?: RecyclerView.NO_POSITION
        val reduceMotion = TextoAppearance.prefs(activity).getBoolean("reduce_motion", false)

        if (reduceMotion || currentLast == RecyclerView.NO_POSITION) {
            recyclerView.scrollToPosition(lastIndex)
        } else {
            if (lastIndex - currentLast > 24) {
                recyclerView.scrollToPosition((lastIndex - 10).coerceAtLeast(0))
            }
            recyclerView.smoothScrollToPosition(lastIndex)
        }

        if (hadUnread) {
            onReachedBottomWithUnread()
        }
    }

    fun dispose() {
        runCatching { adapter.unregisterAdapterDataObserver(dataObserver) }
        pill.animate().cancel()
    }
}
