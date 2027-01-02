package dev.texto.privacy

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils

/**
 * Floating quick-emoji reaction bar shown below the compose toolbar whenever a single
 * message is selected (long-press any bubble). Tapping an emoji sends a standard SMS
 * reaction compatible with Google Messages / iOS and displays the reaction pill immediately.
 */
class MessageReactionBar(
    private val activity: Activity,
    root: ConstraintLayout,
    belowViewId: Int,
    private val onEmojiChosen: (String) -> Unit
) {
    private val d = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val quickEmojis = listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "👎", "🔥")

    private val container: LinearLayout = LinearLayout(activity).apply {
        id = View.generateViewId()
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        elevation = 8f * d
        setPadding(dp(8), dp(6), dp(8), dp(6))
        visibility = View.GONE
    }

    init {
        rebuildChips()
        val lp = ConstraintLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topToBottom = belowViewId
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            topMargin = dp(8)
        }
        root.addView(container, lp)
    }

    private fun rebuildChips() {
        container.removeAllViews()
        val accent = TextoAppearance.accent(activity)
        val bg = TextoAppearance.card(activity, selected = false, accentColor = accent)
        container.background = bg

        val rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 48))
        for (emoji in quickEmojis) {
            val tv = TextView(activity).apply {
                text = emoji
                textSize = 21f
                gravity = Gravity.CENTER
                includeFontPadding = false
                minimumWidth = dp(40)
                minimumHeight = dp(40)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                background = RippleDrawable(
                    rippleColor,
                    null,
                    GradientDrawable().apply { shape = GradientDrawable.OVAL }
                )
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onEmojiChosen(emoji)
                }
            }
            container.addView(tv)
        }
    }

    fun setVisible(visible: Boolean) {
        if (visible) {
            if (container.visibility != View.VISIBLE) {
                rebuildChips()
                container.alpha = 0f
                container.translationY = -8f * d
                container.visibility = View.VISIBLE
                container.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(140L)
                    .start()
            }
        } else if (container.visibility == View.VISIBLE) {
            container.animate().cancel()
            container.visibility = View.GONE
        }
    }
}
