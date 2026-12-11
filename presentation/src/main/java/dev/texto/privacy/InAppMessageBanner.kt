package dev.texto.privacy

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.util.ClipboardUtils
import dev.octoshrimpy.quik.receiver.MessageMarkReceiver
import io.reactivex.Observable
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject

/**
 * Non-intrusive in-app top pill shown when a new SMS arrives in another conversation
 * while the user is actively reading an existing thread.
 */
object InAppMessageBanner {

    data class Event(
        val threadId: Long,
        val title: String,
        val preview: String,
        val otpCode: String? = null
    )

    private val bus: Subject<Event> = PublishSubject.create<Event>().toSerialized()
    val events: Observable<Event> get() = bus

    fun enabled(context: Context): Boolean =
        TextoAppearance.prefs(context).getBoolean("in_app_quiet_banner", true)

    fun emit(event: Event) {
        bus.onNext(event)
    }

    class Controller(
        private val activity: Activity,
        root: ConstraintLayout,
        belowViewId: Int,
        private val onOpenThread: (Long) -> Unit
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private val autoHideRunnable = Runnable { hide() }
        private var currentThreadId: Long = 0L

        private val d = activity.resources.displayMetrics.density
        private val container: LinearLayout
        private val iconView: ImageView
        private val titleView: TextView
        private val previewView: TextView
        private val otpButton: TextView
        private val switchLabel: TextView
        private val closeButton: ImageView

        init {
            fun dp(v: Int) = (v * d).toInt()

            iconView = ImageView(activity).apply {
                setImageResource(R.drawable.ic_message_black_24dp)
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                    marginEnd = dp(10)
                    gravity = Gravity.CENTER_VERTICAL
                }
            }

            titleView = TextView(activity).apply {
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }

            previewView = TextView(activity).apply {
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }

            val textColumn = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                addView(titleView)
                addView(previewView)
            }

            otpButton = TextView(activity).apply {
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(10), dp(6), dp(10), dp(6))
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(8)
                    gravity = Gravity.CENTER_VERTICAL
                }
            }

            switchLabel = TextView(activity).apply {
                text = "View"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(8), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(4)
                    gravity = Gravity.CENTER_VERTICAL
                }
            }

            closeButton = ImageView(activity).apply {
                setImageResource(R.drawable.ic_close_black_24dp)
                contentDescription = "Dismiss"
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    marginStart = dp(2)
                    gravity = Gravity.CENTER_VERTICAL
                }
                setOnClickListener { hide() }
            }

            container = LinearLayout(activity).apply {
                id = View.generateViewId()
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                elevation = 10f * d
                setPadding(dp(14), dp(10), dp(10), dp(10))
                visibility = View.GONE
                addView(iconView)
                addView(textColumn)
                addView(otpButton)
                addView(switchLabel)
                addView(closeButton)
                setOnClickListener {
                    val target = currentThreadId
                    hide(immediate = true)
                    if (target > 0L) {
                        onOpenThread(target)
                    }
                }
            }

            val lp = ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topToBottom = belowViewId
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
                marginStart = dp(12)
                marginEnd = dp(12)
                topMargin = dp(8)
            }
            root.addView(container, lp)
        }

        fun show(event: Event) {
            currentThreadId = event.threadId
            handler.removeCallbacks(autoHideRunnable)

            val accent = TextoAppearance.accent(activity)
            val ink = TextoAppearance.readableText(activity)
            val control = TextoAppearance.controlColor(activity)

            container.background = TextoAppearance.card(activity)
            iconView.imageTintList = ColorStateList.valueOf(control)
            titleView.setTextColor(ink)
            previewView.setTextColor(ColorUtils.setAlphaComponent(ink, 200))
            switchLabel.setTextColor(control)
            closeButton.imageTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 170))

            titleView.text = "New • ${event.title}"
            previewView.text = event.preview

            val code = event.otpCode
            if (!code.isNullOrBlank()) {
                val chipShape = GradientDrawable().apply {
                    cornerRadius = 999f
                    setColor(accent)
                }
                otpButton.background = RippleDrawable(
                    ColorStateList.valueOf(0x33FFFFFF),
                    chipShape,
                    null
                )
                otpButton.setTextColor(TextoAppearance.onAccent(activity))
                otpButton.text = "Copy $code"
                otpButton.visibility = View.VISIBLE
                otpButton.setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    ClipboardUtils.copy(activity, code)
                    Toast.makeText(activity, "Copied code $code", Toast.LENGTH_SHORT).show()
                    if (event.threadId > 0L) {
                        activity.sendBroadcast(
                            Intent(activity, MessageMarkReceiver::class.java)
                                .putExtra("threadId", event.threadId)
                                .putExtra("type", MessageMarkReceiver.MarkType.Read.ordinal)
                        )
                    }
                    hide()
                }
            } else {
                otpButton.visibility = View.GONE
                otpButton.setOnClickListener(null)
            }

            val reduceMotion = TextoAppearance.prefs(activity).getBoolean("reduce_motion", false)
            container.animate().cancel()
            if (container.visibility != View.VISIBLE) {
                container.visibility = View.VISIBLE
                if (!reduceMotion) {
                    container.alpha = 0f
                    container.translationY = -12f * d
                    container.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(180L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                } else {
                    container.alpha = 1f
                    container.translationY = 0f
                }
            }

            handler.postDelayed(autoHideRunnable, 5500L)
        }

        fun hide(immediate: Boolean = false) {
            handler.removeCallbacks(autoHideRunnable)
            container.animate().cancel()
            if (container.visibility != View.VISIBLE) return
            val reduceMotion = TextoAppearance.prefs(activity).getBoolean("reduce_motion", false)
            if (immediate || reduceMotion) {
                container.visibility = View.GONE
                return
            }
            container.animate()
                .alpha(0f)
                .translationY(-10f * d)
                .setDuration(140L)
                .withEndAction {
                    container.visibility = View.GONE
                    container.alpha = 1f
                    container.translationY = 0f
                }
                .start()
        }

        fun dispose() {
            handler.removeCallbacks(autoHideRunnable)
            container.animate().cancel()
        }
    }
}
