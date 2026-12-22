/*
 * Copyright (C) 2017 Moez Bhatti <moez.bhatti@gmail.com>
 *
 * This file is part of QKSMS.
 *
 * QKSMS is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * QKSMS is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with QKSMS.  If not, see <http://www.gnu.org/licenses/>.
 */
package dev.octoshrimpy.quik.feature.conversations

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.text.buildSpannedString
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.Navigator
import dev.octoshrimpy.quik.common.base.QkBindingViewHolder
import dev.octoshrimpy.quik.common.base.QkRealmAdapter
import dev.octoshrimpy.quik.common.util.Colors
import dev.octoshrimpy.quik.common.util.DateFormatter
import dev.octoshrimpy.quik.common.util.extensions.resolveThemeColor
import dev.octoshrimpy.quik.common.util.extensions.setTint
import dev.octoshrimpy.quik.databinding.ConversationListItemBinding
import dev.octoshrimpy.quik.model.Conversation
import dev.octoshrimpy.quik.util.PhoneNumberUtils
import io.reactivex.disposables.CompositeDisposable
import javax.inject.Inject

class ConversationsAdapter @Inject constructor(
    private val colors: Colors,
    private val context: Context,
    private val dateFormatter: DateFormatter,
    private val navigator: Navigator,
    private val phoneNumberUtils: PhoneNumberUtils
) : QkRealmAdapter<Conversation, QkBindingViewHolder<ConversationListItemBinding>>() {
    var onConversationLongClick: ((Long) -> Unit)? = null
    var onGroupsSnapshotChanged: ((Map<String, Int>, Set<String>) -> Unit)? = null
    private val disposables = CompositeDisposable()

    private data class FilteredRowSig(
        val id: Long,
        val date: Long,
        val unreadCount: Long,
        val messageCount: Long,
        val pinned: Boolean,
        val titleHash: Int,
        val snippetHash: Int,
        val draftHash: Int
    )

    private var activeGroupId: String = dev.texto.privacy.SmsClassifier.GROUP_ALL
    private var isFilteredMode: Boolean = false
    private var reportGroupCounts: Boolean = true
    private var sourceResults: io.realm.RealmResults<Conversation>? = null
    private var filteredConversations: List<Conversation> = emptyList()
    private var filteredSigs: List<FilteredRowSig> = emptyList()
    private val sourceChangeListener = io.realm.RealmChangeListener<io.realm.RealmResults<Conversation>> { results ->
        recomputeGroupsAndFilter(results)
    }

    fun setConversationsSource(
        results: io.realm.RealmResults<Conversation>?,
        groupId: String,
        reportCounts: Boolean = true
    ) {
        val sourceChanged = sourceResults !== results
        val groupChanged = activeGroupId != groupId
        reportGroupCounts = reportCounts
        if (sourceChanged) {
            detachSourceListener()
            sourceResults = results
            if (results != null && results.isValid) {
                results.addChangeListener(sourceChangeListener)
            }
        }
        activeGroupId = groupId
        if (groupId == dev.texto.privacy.SmsClassifier.GROUP_ALL) {
            val wasFiltered = isFilteredMode
            isFilteredMode = false
            filteredConversations = emptyList()
            filteredSigs = emptyList()
            if (sourceChanged || wasFiltered || super.getData() !== results) {
                super.updateData(results)
            }
            if (results != null && results.isValid && results.isLoaded) {
                recomputeGroupsAndFilter(results)
            }
        } else {
            isFilteredMode = true
            if (super.getData() != null) {
                super.updateData(null)
            }
            if (results != null && results.isValid && results.isLoaded) {
                recomputeGroupsAndFilter(results)
            } else if (groupChanged || sourceChanged) {
                filteredConversations = emptyList()
                filteredSigs = emptyList()
                emptyView?.isVisible = true
                notifyDataSetChanged()
            }
        }
    }

    fun unreadThreadIdsInGroup(groupId: String): List<Long> {
        val results = sourceResults ?: return emptyList()
        if (!results.isValid || !results.isLoaded) return emptyList()
        val ids = ArrayList<Long>()
        for (i in 0 until results.size) {
            val conv = results[i] ?: continue
            if (!conv.isValid || !conv.unread) continue
            if (groupId == dev.texto.privacy.SmsClassifier.GROUP_ALL ||
                dev.texto.privacy.SmsGroups.resolveGroup(context, conv) == groupId
            ) {
                ids.add(conv.id)
            }
        }
        return ids
    }

    fun refreshGroupFilter() {
        val current = sourceResults
        if (current != null && current.isValid && current.isLoaded) {
            recomputeGroupsAndFilter(current)
        }
    }

    private fun detachSourceListener() {
        sourceResults?.takeIf { it.isValid }?.removeChangeListener(sourceChangeListener)
        sourceResults = null
    }

    private fun recomputeGroupsAndFilter(results: io.realm.RealmResults<Conversation>) {
        if (!results.isValid || !results.isLoaded) return
        val counts = HashMap<String, Int>()
        val unreadGroups = HashSet<String>()
        val matched = if (isFilteredMode) ArrayList<Conversation>() else null
        val nextSigs = if (isFilteredMode) ArrayList<FilteredRowSig>() else null

        var total = 0
        for (i in 0 until results.size) {
            val conv = results[i] ?: continue
            if (!conv.isValid) continue
            total++
            val group = dev.texto.privacy.SmsGroups.resolveGroup(context, conv)
            counts[group] = (counts[group] ?: 0) + 1
            if (conv.unread) {
                unreadGroups.add(dev.texto.privacy.SmsClassifier.GROUP_ALL)
                unreadGroups.add(group)
            }
            if (matched != null && nextSigs != null && group == activeGroupId) {
                matched.add(conv)
                nextSigs.add(
                    FilteredRowSig(
                        id = conv.id,
                        date = conv.date,
                        unreadCount = conv.unreadCount,
                        messageCount = conv.messageCount,
                        pinned = conv.pinned,
                        titleHash = conv.getTitle().hashCode(),
                        snippetHash = conv.snippet.orEmpty().hashCode(),
                        draftHash = conv.draft.hashCode()
                    )
                )
            }
        }
        counts[dev.texto.privacy.SmsClassifier.GROUP_ALL] = total
        if (reportGroupCounts) {
            onGroupsSnapshotChanged?.invoke(counts, unreadGroups)
        }

        if (isFilteredMode && matched != null && nextSigs != null) {
            val oldSigs = filteredSigs
            filteredConversations = matched
            filteredSigs = nextSigs
            emptyView?.isVisible = matched.isEmpty()

            if (oldSigs.isEmpty() && nextSigs.isEmpty()) return
            if (oldSigs.isEmpty() || nextSigs.isEmpty()) {
                notifyDataSetChanged()
                return
            }

            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldSigs.size
                override fun getNewListSize(): Int = nextSigs.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    oldSigs[oldItemPosition].id == nextSigs[newItemPosition].id
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    oldSigs[oldItemPosition] == nextSigs[newItemPosition]
            }, false)
            diff.dispatchUpdatesTo(this)
        }
    }

    var hasScheduledConversation: Set<Long> = emptySet()
        set(value) {
            if (field == value) return
            val changed = (field - value) + (value - field)
            field = value
            for(position in 0 until itemCount) {
                if(getItemId(position) in changed) notifyItemChanged(position)
            }
        }

    init {
        // This is how we access the threadId for the swipe actions
        setHasStableIds(true)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QkBindingViewHolder<ConversationListItemBinding> {
        val layoutInflater = LayoutInflater.from(parent.context)
        val binding = ConversationListItemBinding.inflate(layoutInflater, parent, false)

        return QkBindingViewHolder(binding).apply {
            binding.root.setOnClickListener {
                val pos = adapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val conversation = getItem(pos) ?: return@setOnClickListener
                when (toggleSelection(conversation.id, false)) {
                    true -> notifyItemChanged(pos)
                    false -> {
                        var clickCtx: android.content.Context = binding.root.context
                        while (clickCtx is android.content.ContextWrapper && clickCtx !is android.app.Activity) {
                            clickCtx = clickCtx.baseContext
                        }
                        val activity = clickCtx as? android.app.Activity
                        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                            activity.startActivity(
                                android.content.Intent(activity, dev.octoshrimpy.quik.feature.compose.ComposeActivity::class.java)
                                    .putExtra("threadId", conversation.id)
                            )
                        } else {
                            navigator.showConversation(conversation.id)
                        }
                    }
                }
            }
            binding.root.setOnLongClickListener {
                val pos = adapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener true
                val conversation = getItem(pos) ?: return@setOnLongClickListener true
                onConversationLongClick?.let { it(conversation.id); return@setOnLongClickListener true }
                var ctx: android.content.Context = binding.root.context
                while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
                (ctx as? android.app.Activity)?.let { activity ->
                    dev.texto.privacy.ThreadActions.show(activity, conversation.id, select = {
                        toggleSelection(conversation.id); notifyDataSetChanged()
                    }, onGroupChanged = {
                        refreshGroupFilter()
                    })
                }
                true
            }
        }
    }

    override fun onBindViewHolder(holder: QkBindingViewHolder<ConversationListItemBinding>, position: Int) {
        val conversation = getItem(position) ?: return
        val binding = holder.binding

        holder.itemView.isActivated = isSelected(conversation.id)

        binding.avatars.recipients = conversation.recipients
        binding.title.collapseEnabled = conversation.recipients.size > 1
        val title = conversation.getTitle()
        if (!android.text.TextUtils.equals(binding.title.text, title)) binding.title.text = title
        val date = conversation.date.takeIf { it > 0 }?.let(dateFormatter::getConversationTimestamp)
        if (!android.text.TextUtils.equals(binding.date.text, date)) binding.date.text = date
        val snippet = when {
            conversation.draft.isNotEmpty() -> context.getString(R.string.main_sender_draft, conversation.draft)
            conversation.me -> context.getString(R.string.main_sender_you, conversation.snippet)
            else -> conversation.snippet
        }

        if (!android.text.TextUtils.equals(binding.snippet.text, snippet)) binding.snippet.text = snippet

        binding.scheduled.isVisible = conversation.id in hasScheduledConversation

        binding.pinned.isVisible = conversation.pinned
        dev.texto.privacy.TextoAppearance.styleConversation(binding, conversation.messageCount, conversation.unreadCount, isSelected(conversation.id))
        val titleStyle = if (conversation.unread) Typeface.BOLD else Typeface.NORMAL
        val snippetStyle = if (conversation.draft.isNotEmpty()) Typeface.ITALIC else Typeface.NORMAL
        if (binding.title.typeface?.style != titleStyle) binding.title.setTypeface(binding.title.typeface, titleStyle)
        if (binding.snippet.typeface?.style != snippetStyle) binding.snippet.setTypeface(binding.snippet.typeface, snippetStyle)
        binding.root.contentDescription = "${title}, ${conversation.messageCount} messages, ${conversation.unreadCount} unread. ${conversation.snippet.orEmpty()}"
    }

    override fun getItemCount(): Int {
        return if (isFilteredMode) filteredConversations.size else super.getItemCount()
    }

    override fun getItem(index: Int): Conversation? {
        return if (isFilteredMode) {
            filteredConversations.getOrNull(index)?.takeIf { it.isValid }
        } else {
            super.getItem(index)
        }
    }

    override fun getItemId(position: Int): Long {
        return getItem(position)?.id ?: -1
    }

    override fun getItemViewType(position: Int): Int {
        return 0 // Read and unread rows share the same layout and recycling pool.
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        detachSourceListener()
        disposables.clear()
    }


}
