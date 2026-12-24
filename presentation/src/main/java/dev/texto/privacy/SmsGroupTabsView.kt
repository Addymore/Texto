package dev.texto.privacy

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Collections

/**
 * Horizontal card-styled SMS group tab strip used across Inbox (MAIN), Archive (ARCHIVED),
 * and Private Vault (HIDDEN) with identical layout and interactions:
 * - Long-press & slide any group card horizontally onto another tab to reorder live
 * - Long-press & release (without dragging) OR tap the active tab to open Group Actions:
 *   Move group to Archive / Private Vault / Inbox, Mark all read, Mute/Unmute, Hide/Show "All" tab,
 *   Carrier & Ads filter toggle, Rename, Delete, Restore
 */
class SmsGroupTabsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var section: SmsGroupStore.GroupSection = SmsGroupStore.GroupSection.MAIN
    var onGroupSelected: ((String) -> Unit)? = null
    var onGroupsChanged: (() -> Unit)? = null
    var onMarkGroupRead: ((String) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private sealed class TabItem {
        data class Group(val tab: SmsGroupStore.GroupTab) : TabItem()
        object AddNew : TabItem()
        data class RestoreChip(val count: Int) : TabItem()
    }

    private var selectedGroupId: String = SmsClassifier.GROUP_ALL
    private var lastRenderKey: Any? = null
    private var currentCounts: Map<String, Int> = emptyMap()
    private var currentUnread: Set<String> = emptySet()
    private val items = ArrayList<TabItem>()

    private var dragMoved = false
    private var draggedTab: SmsGroupStore.GroupTab? = null

    private val recyclerView = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isHorizontalScrollBarEnabled = false
        clipChildren = false
        clipToPadding = false
        itemAnimator = null
        setPadding(dp(16), dp(4), dp(16), dp(8))
    }

    private val tabAdapter = TabsAdapter()

    private val dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, 0) {
        override fun isLongPressDragEnabled(): Boolean = true
        override fun isItemViewSwipeEnabled(): Boolean = false

        override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
            val pos = vh.adapterPosition
            if (pos == RecyclerView.NO_POSITION) return 0
            val item = items.getOrNull(pos) as? TabItem.Group ?: return 0
            if (item.tab.id == SmsClassifier.GROUP_ALL) return 0
            return makeMovementFlags(ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0)
        }

        override fun onMove(
            rv: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder
        ): Boolean {
            val from = viewHolder.adapterPosition
            val to = target.adapterPosition
            if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
            val fromItem = items.getOrNull(from) as? TabItem.Group ?: return false
            val toItem = items.getOrNull(to) as? TabItem.Group ?: return false
            if (fromItem.tab.id == SmsClassifier.GROUP_ALL || toItem.tab.id == SmsClassifier.GROUP_ALL) return false

            dragMoved = true
            Collections.swap(items, from, to)
            tabAdapter.notifyItemMoved(from, to)
            viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

            val newOrder = items.mapNotNull { (it as? TabItem.Group)?.tab?.id }
            SmsGroups.saveOrder(context, newOrder)
            lastRenderKey = null
            return true
        }

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                dragMoved = false
                val pos = viewHolder.adapterPosition
                draggedTab = (items.getOrNull(pos) as? TabItem.Group)?.tab
                viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                viewHolder.itemView.animate()
                    .scaleX(1.06f)
                    .scaleY(1.06f)
                    .alpha(0.92f)
                    .setDuration(120L)
                    .start()
                viewHolder.itemView.elevation = 10f * d
            }
        }

        override fun clearView(rv: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(rv, viewHolder)
            viewHolder.itemView.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(120L)
                .start()
            viewHolder.itemView.elevation = 2f * d

            // Long-press without sliding opens Group Actions (Hide / Move to Archive / Vault / etc.)
            val tab = draggedTab
            val wasMoved = dragMoved
            draggedTab = null
            dragMoved = false
            if (tab != null && !wasMoved) {
                post {
                    val activity = findActivity() ?: return@post
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        showGroupActionsDialog(activity, tab)
                    }
                }
            }
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
    })

    init {
        clipChildren = false
        clipToPadding = false
        recyclerView.adapter = tabAdapter
        dragHelper.attachToRecyclerView(recyclerView)
        addView(recyclerView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
        currentCounts = counts
        currentUnread = unreadGroups

        val tabs = SmsGroups.tabsForSection(context, section, counts)
        val deleted = SmsGroups.deletedGroups(context)
        val muted = SmsGroups.mutedGroups(context)
        if (tabs.none { it.id == selectedGroupId }) {
            selectedGroupId = tabs.firstOrNull()?.id ?: SmsClassifier.GROUP_ALL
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
        val key = listOf(
            section,
            tabs,
            deleted.size,
            muted,
            selectedGroupId,
            counts,
            unreadGroups,
            SmsGroups.showAllTab(context),
            SmsGroups.carrierAdsEnabled(context),
            appearanceSig
        )
        if (!force && lastRenderKey == key) return
        lastRenderKey = key

        items.clear()
        tabs.forEach { items.add(TabItem.Group(it)) }
        items.add(TabItem.AddNew)
        if (section == SmsGroupStore.GroupSection.MAIN && deleted.isNotEmpty()) {
            items.add(TabItem.RestoreChip(deleted.size))
        }
        tabAdapter.notifyDataSetChanged()
    }

    private inner class TabViewHolder(val card: LinearLayout) : RecyclerView.ViewHolder(card) {
        val dotView = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(6)
            }
            visibility = View.GONE
        }
        val labelView = TextView(context).apply {
            textSize = 13.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val countView = TextView(context).apply {
            textSize = 11.5f
            maxLines = 1
            includeFontPadding = false
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
            }
        }
        val menuHintView = TextView(context).apply {
            text = "▾"
            textSize = 11f
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(5)
            }
            visibility = View.GONE
        }

        init {
            card.orientation = LinearLayout.HORIZONTAL
            card.gravity = Gravity.CENTER_VERTICAL
            card.minimumHeight = dp(38)
            card.setPadding(dp(14), dp(7), dp(14), dp(7))
            card.addView(dotView)
            card.addView(labelView)
            card.addView(countView)
            card.addView(menuHintView)
        }
    }

    private inner class TabsAdapter : RecyclerView.Adapter<TabViewHolder>() {
        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabViewHolder {
            val card = LinearLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
            }
            return TabViewHolder(card)
        }

        override fun onBindViewHolder(holder: TabViewHolder, position: Int) {
            val item = items.getOrNull(position) ?: return
            val p = TextoAppearance.prefs(context)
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

            fun unselectedCardBg(dashedStrokeAlpha: Int = 64) =
                if (TextoAppearance.noCards(context)) {
                    val fallback = GradientDrawable().apply {
                        cornerRadius = cardRadius
                        setColor(ColorUtils.setAlphaComponent(control, 20))
                        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(control, dashedStrokeAlpha))
                    }
                    RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 44)), fallback, null)
                } else {
                    TextoAppearance.card(context, selected = false, accentColor = accent)
                }

            when (item) {
                is TabItem.Group -> {
                    val tab = item.tab
                    val isSelected = tab.id == selectedGroupId
                    val isMuted = SmsGroups.isGroupMuted(context, tab.id)
                    val count = currentCounts[tab.id] ?: 0
                    val hasUnread = tab.id in currentUnread && !isSelected

                    holder.card.elevation = if (isSelected) 3f * d else 1.5f * d
                    holder.card.background = if (isSelected) {
                        val shape = GradientDrawable().apply {
                            cornerRadius = cardRadius
                            setColor(accent)
                        }
                        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null)
                    } else {
                        unselectedCardBg()
                    }

                    if (hasUnread) {
                        holder.dotView.background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(accent)
                        }
                        holder.dotView.visibility = View.VISIBLE
                    } else {
                        holder.dotView.visibility = View.GONE
                    }

                    holder.labelView.text = if (isMuted) "${tab.name} 🔇" else tab.name
                    holder.labelView.setTypeface(holder.labelView.typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                    holder.labelView.setTextColor(if (isSelected) onAccent else ink)

                    if (count > 0) {
                        holder.countView.text = if (count > 99) "99+" else count.toString()
                        holder.countView.setTextColor(
                            if (isSelected) ColorUtils.setAlphaComponent(onAccent, 225)
                            else ColorUtils.setAlphaComponent(ink, 170)
                        )
                        holder.countView.visibility = View.VISIBLE
                    } else {
                        holder.countView.visibility = View.GONE
                    }

                    holder.menuHintView.visibility = if (isSelected) View.VISIBLE else View.GONE
                    holder.menuHintView.setTextColor(ColorUtils.setAlphaComponent(onAccent, 220))

                    holder.card.setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (selectedGroupId != tab.id) {
                            selectedGroupId = tab.id
                            lastRenderKey = null
                            onGroupSelected?.invoke(tab.id)
                            render(currentCounts, currentUnread, force = true)
                            val targetPos = holder.adapterPosition
                            if (targetPos != RecyclerView.NO_POSITION) {
                                recyclerView.smoothScrollToPosition(targetPos)
                            }
                        } else {
                            val activity = findActivity() ?: return@setOnClickListener
                            showGroupActionsDialog(activity, tab)
                        }
                    }

                    // "All" isn't draggable, so attach direct long-click to open Group Actions (e.g. Hide "All" tab)
                    if (tab.id == SmsClassifier.GROUP_ALL) {
                        holder.card.setOnLongClickListener { v ->
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            val activity = findActivity() ?: return@setOnLongClickListener true
                            showGroupActionsDialog(activity, tab)
                            true
                        }
                    } else {
                        holder.card.setOnLongClickListener(null)
                    }
                }

                is TabItem.AddNew -> {
                    holder.card.elevation = 1.5f * d
                    holder.card.background = unselectedCardBg(90)
                    holder.dotView.visibility = View.GONE
                    holder.countView.visibility = View.GONE
                    holder.menuHintView.visibility = View.GONE
                    holder.labelView.text = "+ Group"
                    holder.labelView.setTypeface(holder.labelView.typeface, Typeface.BOLD)
                    holder.labelView.setTextColor(control)
                    holder.card.setOnLongClickListener(null)
                    holder.card.setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        val activity = findActivity() ?: return@setOnClickListener
                        showCreateGroupDialog(activity, section) { created ->
                            selectedGroupId = created.id
                            lastRenderKey = null
                            onGroupSelected?.invoke(created.id)
                            onGroupsChanged?.invoke()
                        }
                    }
                }

                is TabItem.RestoreChip -> {
                    holder.card.elevation = 1.5f * d
                    holder.card.background = unselectedCardBg(90)
                    holder.dotView.visibility = View.GONE
                    holder.countView.visibility = View.GONE
                    holder.menuHintView.visibility = View.GONE
                    holder.labelView.text = "Restore (${item.count})"
                    holder.labelView.setTypeface(holder.labelView.typeface, Typeface.BOLD)
                    holder.labelView.setTextColor(control)
                    holder.card.setOnLongClickListener(null)
                    holder.card.setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        val activity = findActivity() ?: return@setOnClickListener
                        showRestoreGroupsDialog(activity)
                    }
                }
            }
        }
    }

    private fun showGroupActionsDialog(activity: Activity, tab: SmsGroupStore.GroupTab) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        val hasUnread = tab.id in currentUnread
        val currentSec = SmsGroups.sectionForGroup(activity, tab.id)

        if (hasUnread) {
            actions += "Mark all read in ${tab.name}" to {
                onMarkGroupRead?.invoke(tab.id)
                Toast.makeText(activity, "Marked ${tab.name} as read", Toast.LENGTH_SHORT).show()
            }
        }

        if (tab.id != SmsClassifier.GROUP_ALL) {
            if (currentSec != SmsGroupStore.GroupSection.ARCHIVED) {
                actions += "Move \"${tab.name}\" to Archive (auto-archive new SMS)" to {
                    SmsGroups.moveGroupToSection(activity, tab.id, SmsGroupStore.GroupSection.ARCHIVED) {
                        if (selectedGroupId == tab.id) {
                            selectedGroupId = SmsGroups.defaultSelectedGroup(activity, section, currentCounts)
                            onGroupSelected?.invoke(selectedGroupId)
                        }
                        lastRenderKey = null
                        onGroupsChanged?.invoke()
                    }
                }
            }
            if (currentSec != SmsGroupStore.GroupSection.HIDDEN) {
                actions += "Hide \"${tab.name}\" in Private Vault (auto-hide new SMS)" to {
                    SmsGroups.moveGroupToSection(activity, tab.id, SmsGroupStore.GroupSection.HIDDEN) {
                        if (selectedGroupId == tab.id) {
                            selectedGroupId = SmsGroups.defaultSelectedGroup(activity, section, currentCounts)
                            onGroupSelected?.invoke(selectedGroupId)
                        }
                        lastRenderKey = null
                        onGroupsChanged?.invoke()
                    }
                }
            }
            if (currentSec != SmsGroupStore.GroupSection.MAIN) {
                actions += "Move \"${tab.name}\" back to Inbox" to {
                    SmsGroups.moveGroupToSection(activity, tab.id, SmsGroupStore.GroupSection.MAIN) {
                        if (selectedGroupId == tab.id) {
                            selectedGroupId = SmsGroups.defaultSelectedGroup(activity, section, currentCounts)
                            onGroupSelected?.invoke(selectedGroupId)
                        }
                        lastRenderKey = null
                        onGroupsChanged?.invoke()
                    }
                }
            }

            val muted = SmsGroups.isGroupMuted(activity, tab.id)
            actions += (if (muted) "Unmute notifications for ${tab.name}" else "Mute notifications for ${tab.name}") to {
                SmsGroups.setGroupMuted(activity, tab.id, !muted)
                lastRenderKey = null
                onGroupsChanged?.invoke()
                Toast.makeText(
                    activity,
                    if (!muted) "${tab.name} notifications muted" else "${tab.name} notifications unmuted",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        if (tab.isCustom) {
            actions += "Rename group" to { showRenameGroupDialog(activity, tab) }
        }

        if (tab.id != SmsClassifier.GROUP_ALL) {
            actions += "Delete group" to {
                TextoDialogs.builder(activity)
                    .setTitle("Delete \"${tab.name}\"?")
                    .setMessage("Messages stay safe. You can restore this group anytime from Restore.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        SmsGroups.deleteGroup(activity, tab.id)
                        if (selectedGroupId == tab.id) {
                            selectedGroupId = SmsGroups.defaultSelectedGroup(activity, section, currentCounts)
                            onGroupSelected?.invoke(selectedGroupId)
                        }
                        lastRenderKey = null
                        onGroupsChanged?.invoke()
                        Toast.makeText(activity, "\"${tab.name}\" deleted — tap Restore to bring it back", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        }

        val showAll = SmsGroups.showAllTab(activity)
        actions += (if (showAll) "Hide \"All\" tab" else "Show \"All\" tab") to {
            SmsGroups.setShowAllTab(activity, !showAll)
            if (showAll && selectedGroupId == SmsClassifier.GROUP_ALL) {
                selectedGroupId = SmsGroups.defaultSelectedGroup(activity, section, currentCounts)
                onGroupSelected?.invoke(selectedGroupId)
            }
            lastRenderKey = null
            onGroupsChanged?.invoke()
        }

        val carrierAdsOn = SmsGroups.carrierAdsEnabled(activity)
        actions += (if (carrierAdsOn) "Turn off Carrier & Ads filter" else "Turn on Carrier & Ads filter") to {
            SmsGroups.setCarrierAdsEnabled(activity, !carrierAdsOn)
            lastRenderKey = null
            onGroupsChanged?.invoke()
        }

        val deletedCount = SmsGroups.deletedGroups(activity).size
        if (deletedCount > 0) {
            actions += "Restore deleted groups ($deletedCount)" to { showRestoreGroupsDialog(activity) }
        }

        val autoOn = SmsGroups.autoEnabled(activity)
        actions += (if (autoOn) "Turn off automatic smart groups" else "Turn on automatic smart groups") to {
            SmsGroups.setAutoEnabled(activity, !autoOn)
            if (autoOn && selectedGroupId != SmsClassifier.GROUP_ALL &&
                SmsGroups.customGroups(activity).none { it.id == selectedGroupId }
            ) {
                selectedGroupId = SmsGroups.defaultSelectedGroup(activity, section, currentCounts)
                onGroupSelected?.invoke(selectedGroupId)
            }
            lastRenderKey = null
            onGroupsChanged?.invoke()
        }

        actions += "Create custom group" to {
            showCreateGroupDialog(activity, section) { created ->
                selectedGroupId = created.id
                lastRenderKey = null
                onGroupSelected?.invoke(created.id)
                onGroupsChanged?.invoke()
            }
        }

        actions += "Reset manual assignments" to {
            SmsGroups.clearAllManualAssignments(activity)
            lastRenderKey = null
            onGroupsChanged?.invoke()
            Toast.makeText(activity, "Manual group assignments reset", Toast.LENGTH_SHORT).show()
        }

        TextoDialogs.builder(activity)
            .setTitle("${tab.name} · Long-press & slide to reorder")
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showRestoreGroupsDialog(activity: Activity) {
        val deleted = SmsGroups.deletedGroups(activity)
        if (deleted.isEmpty()) {
            Toast.makeText(activity, "No deleted groups to restore", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = deleted.map { "Restore \"${it.name}\"" } +
            (if (deleted.size > 1) listOf("Restore all groups") else emptyList())

        TextoDialogs.builder(activity)
            .setTitle("Restore deleted groups")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < deleted.size) {
                    val target = deleted[which]
                    SmsGroups.restoreGroup(activity, target.id)
                    selectedGroupId = target.id
                    lastRenderKey = null
                    onGroupSelected?.invoke(target.id)
                    onGroupsChanged?.invoke()
                    Toast.makeText(activity, "Restored \"${target.name}\"", Toast.LENGTH_SHORT).show()
                } else {
                    SmsGroups.restoreAllDeletedGroups(activity)
                    lastRenderKey = null
                    onGroupsChanged?.invoke()
                    Toast.makeText(activity, "Restored all groups", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showRenameGroupDialog(activity: Activity, tab: SmsGroupStore.GroupTab) {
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

    private fun findActivity(): Activity? {
        var ctx: Context = context
        while (ctx is android.content.ContextWrapper && ctx !is Activity) {
            ctx = ctx.baseContext
        }
        return ctx as? Activity
    }

    companion object {
        fun showCreateGroupDialog(
            activity: Activity,
            initialSection: SmsGroupStore.GroupSection = SmsGroupStore.GroupSection.MAIN,
            onCreated: (SmsGroupStore.GroupTab) -> Unit
        ) {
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
                    val created = SmsGroups.createCustomGroup(activity, input.text.toString(), initialSection)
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
