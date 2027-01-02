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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils

/**
 * Floating quick-action & emoji reaction bar shown below the compose toolbar whenever a single
 * message is selected (long-press any bubble):
 * - Top row: quick emoji reactions (👍 ❤️ 😂 😮 😢 🙏 👎 🔥)
 * - Bottom row: conflict-free "Select text" (opens a clean native selectable-text sheet) and
 *   "Delete message" (deletes only this single message, never the whole conversation).
 */
class MessageReactionBar(
    private val activity: Activity,
    root: ConstraintLayout,
    belowViewId: Int,
    private val onEmojiChosen: (String) -> Unit,
    private val onSelectText: () -> Unit,
    private val onDeleteSingle: () -> Unit
) {
    private val d = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val quickEmojis = listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "👎", "🔥")

    private val container: LinearLayout = LinearLayout(activity).apply {
        id = View.generateViewId()
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        elevation = 8f * d
        setPadding(dp(10), dp(6), dp(10), dp(8))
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
        val ink = TextoAppearance.readableText(activity)
        val control = TextoAppearance.controlColor(activity)
        container.background = TextoAppearance.card(activity, selected = false, accentColor = accent)

        val rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 48))
        val emojiRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (emoji in quickEmojis) {
            val tv = TextView(activity).apply {
                text = emoji
                textSize = 21f
                gravity = Gravity.CENTER
                includeFontPadding = false
                minimumWidth = dp(38)
                minimumHeight = dp(38)
                setPadding(dp(3), dp(2), dp(3), dp(2))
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
            emojiRow.addView(tv)
        }
        container.addView(emojiRow)

        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        fun actionPill(label: String, tint: Int, onClick: () -> Unit): TextView {
            val shape = GradientDrawable().apply {
                cornerRadius = 999f
                setColor(ColorUtils.setAlphaComponent(tint, 26))
                setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(tint, 90))
            }
            return TextView(activity).apply {
                text = label
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = RippleDrawable(rippleColor, shape, null)
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick()
                }
            }
        }
        actionRow.addView(
            actionPill("Select text", control, onSelectText),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }
        )
        actionRow.addView(
            actionPill("Delete message", 0xFFD32F2F.toInt(), onDeleteSingle),
            LinearLayout.LayoutParams(-2, -2)
        )
        container.addView(actionRow)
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

    companion object {
        fun showSelectableTextDialog(activity: Activity, text: String) {
            val d = activity.resources.displayMetrics.density
            val ink = TextoAppearance.readableText(activity)
            val tv = TextView(activity).apply {
                this.text = text
                textSize = 16f
                setTextColor(ink)
                setTextIsSelectable(true)
                setPadding((22 * d).toInt(), (14 * d).toInt(), (22 * d).toInt(), (14 * d).toInt())
                setLineSpacing(0f, 1.25f)
            }
            val scroller = ScrollView(activity).apply { addView(tv) }
            TextoDialogs.builder(activity)
                .setTitle("Select text to copy")
                .setView(scroller)
                .setPositiveButton("Done", null)
                .show()
        }
    }
}
