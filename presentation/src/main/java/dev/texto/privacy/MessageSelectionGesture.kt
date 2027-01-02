package dev.texto.privacy

import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import dev.octoshrimpy.quik.R
import kotlin.math.abs

/**
 * Resolves the long-press conflict between selecting a whole message bubble (for single-message
 * delete, emoji reactions, copy, forward) and selecting partial text inside the message:
 * - Long-pressing anywhere on the message bubble cleanly selects the full message (never hijacked
 *   by TextView's inline text-selection handles).
 * - Tapping links/phone numbers still invokes their ClickableSpan immediately.
 * - Partial text selection is available cleanly via the "Select text" action pill shown right on
 *   the floating message action bar (MessageReactionBar).
 */
class MessageSelectionGesture(
    private val body: TextView,
    private val row: View,
    private val selectionActive: () -> Boolean
) : View.OnTouchListener {

    private var id = Long.MIN_VALUE
    private var downX = 0f
    private var downY = 0f
    private var tapCandidate = false
    private val touchSlop = ViewConfiguration.get(body.context).scaledTouchSlop

    init {
        body.setTextIsSelectable(false)
        body.isFocusable = false
        body.isFocusableInTouchMode = false
        body.isLongClickable = true
        body.setOnLongClickListener {
            row.performLongClick()
            true
        }
        body.setOnTouchListener(this)
    }

    fun bind(messageId: Long) {
        id = messageId
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                tapCandidate = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    tapCandidate = false
                }
            }
            MotionEvent.ACTION_CANCEL -> tapCandidate = false
            MotionEvent.ACTION_UP -> {
                val isShortTap = tapCandidate && (event.eventTime - event.downTime) < ViewConfiguration.getLongPressTimeout()
                tapCandidate = false
                if (selectionActive()) {
                    if (isShortTap) row.performClick()
                    return true
                }
                if (isShortTap) {
                    if (body.linksClickable) {
                        val text = body.text as? Spanned
                        val layout = body.layout
                        val x = event.x - body.totalPaddingLeft + body.scrollX
                        val y = event.y - body.totalPaddingTop + body.scrollY
                        if (text != null && layout != null && y >= 0 && y < layout.height) {
                            val line = layout.getLineForVertical(y.toInt())
                            if (x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)) {
                                val offset = layout.getOffsetForHorizontal(line, x)
                                text.getSpans(offset, offset, ClickableSpan::class.java).firstOrNull()?.let { span ->
                                    span.onClick(body)
                                    return true
                                }
                            }
                        }
                    }
                    row.performClick()
                    return true
                }
            }
        }
        return false
    }

    companion object {
        fun attach(body: TextView, row: View, selectionActive: () -> Boolean) {
            body.setTag(R.id.texto_selection_gesture, MessageSelectionGesture(body, row, selectionActive))
        }

        fun bind(body: TextView, id: Long) {
            (body.getTag(R.id.texto_selection_gesture) as? MessageSelectionGesture)?.bind(id)
        }
    }
}
