package dev.texto.privacy

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils

/**
 * Horizontal card-styled SMS group tab strip positioned directly below the "Texto" header.
 * Supports automatic smart groups (All, Personal, Finance, Codes, Updates) and custom user groups.
 */
class SmsGroupTabsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : HorizontalScrollView(context, attrs) {

    var onGroupSelected: ((String) -> Unit)? = null
    var onGroupsChanged: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(dp(16), dp(4), dp(16), dp(8))
    }

    private var selectedGroupId: String = SmsClassifier.GROUP_ALL
    private var lastRenderKey: Any? = null

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        clipChildren = false
        clipToPadding = false
        addView(row, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun currentGroupId(): String = selectedGroupId

    fun selectGroup(groupId: String, notify: Boolean = true) {
        if (selectedGroupId == groupId) return
        selectedGroupId = groupId
        lastRenderKey = null
        if (notify) onGroupSelected?.invoke(groupId)
    }

    fun render(
        counts: Map<String, Int>,
        unreadGroups: Set<String>,
        force: Boolean = false
    ) {
        val tabs = SmsGroups.allTabs(context)
        if (tabs.none { it.id == selectedGroupId }) {
            selectedGroupId = SmsClassifier.GROUP_ALL
            onGroupSelected?.invoke(selectedGroupId)
        }

        val p = TextoAppearance.prefs(context)
        val appearanceSig = listOf(
            TextoAppearance.accent(context),
            p.getString("card_shape", "soft"),
            p.getString("card_finish", "tonal"),
            p.getString("border_width", "auto"),
            resources.configuration.uiMode
        )
        val key = listOf(tabs, selectedGroupId, counts, unreadGroups, appearanceSig)
        if (!force && lastRenderKey == key) return
        lastRenderKey = key

        row.removeAllViews()

        val accent = TextoAppearance.accent(context)
        val onAccent = TextoAppearance.onAccent(context)
        val ink = TextoAppearance.readableText(context)
        val control = TextoAppearance.controlColor(context)
        val cardRadius = when (p.getString("card_shape", "soft")) {
            "square" -> 0f
            "pill" -> 999f
            "minimal" -> 12f * d
            "round" -> 24f * d
            else -> 16f * d
        }

        var selectedChild: View? = null

        tabs.forEach { tab ->
            val isSelected = tab.id == selectedGroupId
            val count = counts[tab.id] ?: 0
            val hasUnread = tab.id in unreadGroups && !isSelected

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(38)
                elevation = if (isSelected) 3f * d else 1.5f * d
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = if (isSelected) {
                    val shape = GradientDrawable().apply {
                        cornerRadius = cardRadius
                        setColor(accent)
                    }
                    RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null)
                } else {
                    if (TextoAppearance.noCards(context)) {
                        val fallback = GradientDrawable().apply {
                            cornerRadius = cardRadius
                            setColor(ColorUtils.setAlphaComponent(control, 22))
                            setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(control, 64))
                        }
                        RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 44)), fallback, null)
                    } else {
                        TextoAppearance.card(context, selected = false, accentColor = accent)
                    }
                }
            }

            if (hasUnread) {
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(accent)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                        marginEnd = dp(6)
                    }
                }
                card.addView(dot)
            }

            val label = TextView(context).apply {
                text = tab.name
                textSize = 13.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isSelected) onAccent else ink)
            }
            card.addView(label)

            if (count > 0) {
                val countView = TextView(context).apply {
                    text = if (count > 99) "99+" else count.toString()
                    textSize = 11.5f
                    maxLines = 1
                    includeFontPadding = false
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(
                        if (isSelected) ColorUtils.setAlphaComponent(onAccent, 225)
                        else ColorUtils.setAlphaComponent(ink, 170)
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = dp(6)
                    }
                }
                card.addView(countView)
            }

            card.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (selectedGroupId != tab.id) {
                    selectedGroupId = tab.id
                    lastRenderKey = null
                    onGroupSelected?.invoke(tab.id)
                    render(counts, unreadGroups, force = true)
                }
            }

            card.setOnLongClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                val activity = findActivity() ?: return@setOnLongClickListener true
                if (tab.isCustom) {
                    showCustomGroupMenu(activity, tab)
                } else {
                    showGroupingOptionsDialog(activity)
                }
                true
            }

            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
            row.addView(card, lp)
            if (isSelected) selectedChild = card
        }

        // Trailing "+ Group" card for creating custom manual groups
        val addCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(38)
            elevation = 1.5f * d
            setPadding(dp(12), dp(7), dp(14), dp(7))
            background = if (TextoAppearance.noCards(context)) {
                val fallback = GradientDrawable().apply {
                    cornerRadius = cardRadius
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(control, 90))
                }
                RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 44)), fallback, null)
            } else {
                TextoAppearance.card(context, selected = false, accentColor = accent)
            }
            addView(TextView(context).apply {
                text = "+ Group"
                textSize = 13f
                maxLines = 1
                includeFontPadding = false
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(control)
            })
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val activity = findActivity() ?: return@setOnClickListener
                showCreateGroupDialog(activity) { created ->
                    selectedGroupId = created.id
                    lastRenderKey = null
                    onGroupSelected?.invoke(created.id)
                    onGroupsChanged?.invoke()
                }
            }
        }
        row.addView(addCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        selectedChild?.let { child ->
            post {
                val targetX = (child.left - (width - child.width) / 2).coerceAtLeast(0)
                smoothScrollTo(targetX, 0)
            }
        }
    }

    private fun showCustomGroupMenu(activity: Activity, tab: SmsGroups.GroupTab) {
        TextoDialogs.builder(activity)
            .setTitle(tab.name)
            .setItems(arrayOf("Rename group", "Delete group")) { _, which ->
                when (which) {
                    0 -> showRenameGroupDialog(activity, tab)
                    1 -> {
                        TextoDialogs.builder(activity)
                            .setTitle("Delete \"${tab.name}\"?")
                            .setMessage("Messages stay safe in your inbox and return to automatic grouping.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                SmsGroups.deleteCustomGroup(activity, tab.id)
                                if (selectedGroupId == tab.id) {
                                    selectedGroupId = SmsClassifier.GROUP_ALL
                                    onGroupSelected?.invoke(selectedGroupId)
                                }
                                lastRenderKey = null
                                onGroupsChanged?.invoke()
                                Toast.makeText(activity, "Group deleted", Toast.LENGTH_SHORT).show()
                            }
                            .show()
                    }
                }
            }
            .show()
    }

    private fun showRenameGroupDialog(activity: Activity, tab: SmsGroups.GroupTab) {
        val input = EditText(activity).apply {
            setText(tab.name)
            setSelection(tab.name.length)
            hint = "Group name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setTextColor(TextoAppearance.readableText(activity))
        }
        val wrap = LinearLayout(activity).apply {
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        TextoDialogs.builder(activity)
            .setTitle("Rename group")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                if (SmsGroups.renameCustomGroup(activity, tab.id, input.text.toString())) {
                    lastRenderKey = null
                    onGroupsChanged?.invoke()
                }
            }
            .show()
    }

    private fun showGroupingOptionsDialog(activity: Activity) {
        val autoOn = SmsGroups.autoEnabled(activity)
        val items = arrayOf(
            if (autoOn) "Turn off automatic smart groups" else "Turn on automatic smart groups",
            "Create custom group",
            "Reset manual group assignments"
        )
        TextoDialogs.builder(activity)
            .setTitle("SMS grouping")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        SmsGroups.setAutoEnabled(activity, !autoOn)
                        if (autoOn && selectedGroupId != SmsClassifier.GROUP_ALL &&
                            SmsGroups.customGroups(activity).none { it.id == selectedGroupId }
                        ) {
                            selectedGroupId = SmsClassifier.GROUP_ALL
                            onGroupSelected?.invoke(selectedGroupId)
                        }
                        lastRenderKey = null
                        onGroupsChanged?.invoke()
                    }
                    1 -> showCreateGroupDialog(activity) { created ->
                        selectedGroupId = created.id
                        lastRenderKey = null
                        onGroupSelected?.invoke(created.id)
                        onGroupsChanged?.invoke()
                    }
                    2 -> {
                        SmsGroups.clearAllManualAssignments(activity)
                        lastRenderKey = null
                        onGroupsChanged?.invoke()
                        Toast.makeText(activity, "Manual group assignments cleared", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun findActivity(): Activity? {
        var ctx: Context = context
        while (ctx is android.content.ContextWrapper && ctx !is Activity) {
            ctx = ctx.baseContext
        }
        return ctx as? Activity
    }

    companion object {
        fun showCreateGroupDialog(activity: Activity, onCreated: (SmsGroups.GroupTab) -> Unit) {
            val d = activity.resources.displayMetrics.density
            val input = EditText(activity).apply {
                hint = "e.g. Work, Family, VIP"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                setTextColor(TextoAppearance.readableText(activity))
            }
            val wrap = LinearLayout(activity).apply {
                setPadding((22 * d).toInt(), (8 * d).toInt(), (22 * d).toInt(), 0)
                addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            TextoDialogs.builder(activity)
                .setTitle("New SMS group")
                .setView(wrap)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create") { _, _ ->
                    val created = SmsGroups.createCustomGroup(activity, input.text.toString())
                    if (created != null) {
                        onCreated(created)
                    } else {
                        Toast.makeText(activity, "Enter a group name", Toast.LENGTH_SHORT).show()
                    }
                }
                .show()
        }
    }
}
