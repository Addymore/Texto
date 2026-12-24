package dev.texto.privacy

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.octoshrimpy.quik.model.Conversation
import io.realm.Realm
import org.json.JSONArray

/**
 * Presentation facade over SmsGroupStore for automatic SMS classification, custom groups,
 * drag-to-reorder tab order, soft-delete & restore, per-group mute, "All" tab visibility,
 * carrier ads filter, and moving entire groups between Inbox (MAIN), Archive (ARCHIVED),
 * and Private Vault (HIDDEN).
 */
object SmsGroups {

    val builtInTabs: List<SmsGroupStore.GroupTab> get() = SmsGroupStore.builtInTabs
    val revision: Int get() = SmsGroupStore.revision

    fun tabsVisible(context: Context): Boolean =
        TextoAppearance.prefs(context).getBoolean(SmsGroupStore.KEY_TABS_VISIBLE, true)

    fun setTabsVisible(context: Context, visible: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(SmsGroupStore.KEY_TABS_VISIBLE, visible).apply()
        SmsGroupStore.invalidate()
    }

    fun showAllTab(context: Context): Boolean = SmsGroupStore.snapshot(context).showAllTab

    fun setShowAllTab(context: Context, show: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(SmsGroupStore.KEY_SHOW_ALL_TAB, show).apply()
        SmsGroupStore.invalidate()
    }

    fun autoEnabled(context: Context): Boolean = SmsGroupStore.snapshot(context).autoEnabled

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(SmsGroupStore.KEY_AUTO_ENABLED, enabled).apply()
        SmsGroupStore.invalidate()
    }

    fun carrierAdsEnabled(context: Context): Boolean = SmsGroupStore.snapshot(context).carrierAdsEnabled

    fun setCarrierAdsEnabled(context: Context, enabled: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(SmsGroupStore.KEY_CARRIER_ADS_ENABLED, enabled).apply()
        SmsGroupStore.invalidate()
    }

    fun sectionForGroup(context: Context, groupId: String): SmsGroupStore.GroupSection =
        SmsGroupStore.sectionForGroup(context, groupId)

    /**
     * Returns all active groups (regardless of section), ordered with "All" first.
     */
    fun allTabs(context: Context): List<SmsGroupStore.GroupTab> {
        val snap = SmsGroupStore.snapshot(context)
        val activeBuiltIns = if (snap.autoEnabled) {
            builtInTabs.drop(1).filter { tab ->
                (tab.id != SmsClassifier.GROUP_PROMOS || snap.carrierAdsEnabled) &&
                    tab.id !in snap.deletedBuiltIns
            }
        } else {
            emptyList()
        }
        val pool = (activeBuiltIns + snap.customGroups).associateBy { it.id }
        val ordered = ArrayList<SmsGroupStore.GroupTab>(pool.size + 1)
        ordered.add(builtInTabs.first()) // "All"

        snap.tabOrder.forEach { id ->
            pool[id]?.let { ordered.add(it) }
        }
        val seen = ordered.map { it.id }.toHashSet()
        (activeBuiltIns + snap.customGroups).forEach { tab ->
            if (tab.id !in seen) ordered.add(tab)
        }
        return ordered
    }

    /**
     * Returns the visible tabs for a specific section (MAIN, ARCHIVED, HIDDEN).
     * - Respects the "Show 'All' tab" setting (always keeps at least one tab if no other groups exist).
     * - In MAIN: hides groups that have been moved to ARCHIVED or HIDDEN.
     * - In ARCHIVED / HIDDEN: shows groups explicitly moved to that section PLUS any group that has
     *   conversations in that section (so archived/locked threads stay filterable by group).
     */
    fun tabsForSection(
        context: Context,
        section: SmsGroupStore.GroupSection,
        counts: Map<String, Int> = emptyMap()
    ): List<SmsGroupStore.GroupTab> {
        val snap = SmsGroupStore.snapshot(context)
        val all = allTabs(context)
        val nonAll = all.drop(1).filter { tab ->
            val tabSection = snap.groupSections[tab.id] ?: SmsGroupStore.GroupSection.MAIN
            when (section) {
                SmsGroupStore.GroupSection.MAIN -> tabSection == SmsGroupStore.GroupSection.MAIN
                SmsGroupStore.GroupSection.ARCHIVED -> tabSection == SmsGroupStore.GroupSection.ARCHIVED || (counts[tab.id] ?: 0) > 0
                SmsGroupStore.GroupSection.HIDDEN -> tabSection == SmsGroupStore.GroupSection.HIDDEN || (counts[tab.id] ?: 0) > 0
            }
        }
        val result = ArrayList<SmsGroupStore.GroupTab>(nonAll.size + 1)
        if (snap.showAllTab || nonAll.isEmpty()) {
            result.add(builtInTabs.first())
        }
        result.addAll(nonAll)
        return result
    }

    fun defaultSelectedGroup(
        context: Context,
        section: SmsGroupStore.GroupSection,
        counts: Map<String, Int> = emptyMap()
    ): String {
        val tabs = tabsForSection(context, section, counts)
        return tabs.firstOrNull()?.id ?: SmsClassifier.GROUP_ALL
    }

    fun assignableTabs(context: Context): List<SmsGroupStore.GroupTab> =
        allTabs(context).filter { it.id != SmsClassifier.GROUP_ALL }

    fun customGroups(context: Context): List<SmsGroupStore.GroupTab> = SmsGroupStore.snapshot(context).customGroups

    fun deletedGroups(context: Context): List<SmsGroupStore.GroupTab> {
        val snap = SmsGroupStore.snapshot(context)
        val builtIns = builtInTabs.drop(1).filter { it.id in snap.deletedBuiltIns }
        return builtIns + snap.deletedCustoms
    }

    fun mutedGroups(context: Context): Set<String> = SmsGroupStore.snapshot(context).mutedGroups

    fun isGroupMuted(context: Context, groupId: String): Boolean =
        groupId != SmsClassifier.GROUP_ALL && groupId in SmsGroupStore.snapshot(context).mutedGroups

    fun setGroupMuted(context: Context, groupId: String, muted: Boolean) {
        if (groupId == SmsClassifier.GROUP_ALL) return
        val next = SmsGroupStore.snapshot(context).mutedGroups.toMutableSet()
        if (muted) next.add(groupId) else next.remove(groupId)
        TextoAppearance.prefs(context).edit()
            .putStringSet(SmsGroupStore.KEY_MUTED_GROUPS, next)
            .apply()
        SmsGroupStore.invalidate()
    }

    fun saveOrder(context: Context, orderedIds: List<String>) {
        val existing = SmsGroupStore.snapshot(context).tabOrder
        val movedSet = orderedIds.filter { it != SmsClassifier.GROUP_ALL }.toSet()
        val preservedOthers = existing.filter { it !in movedSet }
        val clean = (orderedIds.filter { it != SmsClassifier.GROUP_ALL } + preservedOthers).distinct()
        TextoAppearance.prefs(context).edit()
            .putString(SmsGroupStore.KEY_TAB_ORDER, JSONArray(clean).toString())
            .apply()
        SmsGroupStore.invalidate()
    }

    fun groupName(context: Context, groupId: String): String {
        val snap = SmsGroupStore.snapshot(context)
        return (builtInTabs + snap.customGroups + snap.deletedCustoms)
            .firstOrNull { it.id == groupId }?.name ?: "All"
    }

    fun createCustomGroup(
        context: Context,
        rawName: String,
        initialSection: SmsGroupStore.GroupSection = SmsGroupStore.GroupSection.MAIN
    ): SmsGroupStore.GroupTab? {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return null
        val snap = SmsGroupStore.snapshot(context)
        val existingActive = (builtInTabs + snap.customGroups).firstOrNull {
            it.name.equals(clean, ignoreCase = true)
        }
        if (existingActive != null) {
            if (existingActive.id in snap.deletedBuiltIns) {
                restoreGroup(context, existingActive.id)
            }
            if (initialSection != SmsGroupStore.GroupSection.MAIN) {
                SmsGroupStore.setGroupSection(context, existingActive.id, initialSection)
            }
            return existingActive
        }

        val deletedMatch = snap.deletedCustoms.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (deletedMatch != null) {
            restoreGroup(context, deletedMatch.id)
            if (initialSection != SmsGroupStore.GroupSection.MAIN) {
                SmsGroupStore.setGroupSection(context, deletedMatch.id, initialSection)
            }
            return deletedMatch
        }

        val id = "custom_${System.currentTimeMillis()}"
        val created = SmsGroupStore.GroupTab(id, clean, true)
        val nextOrder = (snap.tabOrder + id).distinct()
        TextoAppearance.prefs(context).edit()
            .putString(SmsGroupStore.KEY_CUSTOM_GROUPS, SmsGroupStore.serializeGroups(snap.customGroups + created))
            .putString(SmsGroupStore.KEY_TAB_ORDER, JSONArray(nextOrder).toString())
            .apply()
        SmsGroupStore.invalidate()
        if (initialSection != SmsGroupStore.GroupSection.MAIN) {
            SmsGroupStore.setGroupSection(context, id, initialSection)
        }
        return created
    }

    fun renameCustomGroup(context: Context, groupId: String, rawName: String): Boolean {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return false
        val snap = SmsGroupStore.snapshot(context)
        if (snap.customGroups.none { it.id == groupId }) return false
        val updated = snap.customGroups.map { if (it.id == groupId) it.copy(name = clean) else it }
        TextoAppearance.prefs(context).edit()
            .putString(SmsGroupStore.KEY_CUSTOM_GROUPS, SmsGroupStore.serializeGroups(updated))
            .apply()
        SmsGroupStore.invalidate()
        return true
    }

    fun deleteGroup(context: Context, groupId: String): Boolean {
        if (groupId == SmsClassifier.GROUP_ALL) return false
        val snap = SmsGroupStore.snapshot(context)
        val edit = TextoAppearance.prefs(context).edit()
        val builtIn = builtInTabs.drop(1).firstOrNull { it.id == groupId }
        if (builtIn != null) {
            val nextDeleted = snap.deletedBuiltIns + groupId
            edit.putStringSet(SmsGroupStore.KEY_DELETED_BUILTINS, nextDeleted)
            edit.apply()
            SmsGroupStore.invalidate()
            return true
        }
        val custom = snap.customGroups.firstOrNull { it.id == groupId } ?: return false
        val remaining = snap.customGroups.filterNot { it.id == groupId }
        val nextDeletedCustoms = (snap.deletedCustoms.filterNot { it.id == groupId } + custom)
        edit.putString(SmsGroupStore.KEY_CUSTOM_GROUPS, SmsGroupStore.serializeGroups(remaining))
        edit.putString(SmsGroupStore.KEY_DELETED_CUSTOMS, SmsGroupStore.serializeGroups(nextDeletedCustoms))
        edit.apply()
        SmsGroupStore.invalidate()
        return true
    }

    fun restoreGroup(context: Context, groupId: String): Boolean {
        val snap = SmsGroupStore.snapshot(context)
        val edit = TextoAppearance.prefs(context).edit()
        if (groupId in snap.deletedBuiltIns) {
            edit.putStringSet(SmsGroupStore.KEY_DELETED_BUILTINS, snap.deletedBuiltIns - groupId)
            edit.apply()
            SmsGroupStore.invalidate()
            return true
        }
        val custom = snap.deletedCustoms.firstOrNull { it.id == groupId } ?: return false
        val nextActive = snap.customGroups.filterNot { it.id == groupId } + custom
        val nextDeleted = snap.deletedCustoms.filterNot { it.id == groupId }
        edit.putString(SmsGroupStore.KEY_CUSTOM_GROUPS, SmsGroupStore.serializeGroups(nextActive))
        edit.putString(SmsGroupStore.KEY_DELETED_CUSTOMS, SmsGroupStore.serializeGroups(nextDeleted))
        edit.apply()
        SmsGroupStore.invalidate()
        return true
    }

    fun restoreAllDeletedGroups(context: Context) {
        val snap = SmsGroupStore.snapshot(context)
        val mergedCustoms = (snap.customGroups + snap.deletedCustoms).distinctBy { it.id }
        TextoAppearance.prefs(context).edit()
            .remove(SmsGroupStore.KEY_DELETED_BUILTINS)
            .remove(SmsGroupStore.KEY_DELETED_CUSTOMS)
            .putString(SmsGroupStore.KEY_CUSTOM_GROUPS, SmsGroupStore.serializeGroups(mergedCustoms))
            .apply()
        SmsGroupStore.invalidate()
    }

    fun moveGroupToSection(
        activity: Activity,
        groupId: String,
        targetSection: SmsGroupStore.GroupSection,
        onDone: (() -> Unit)? = null
    ) {
        if (groupId == SmsClassifier.GROUP_ALL) return
        val policy = TextoPolicy(activity)
        if (targetSection == SmsGroupStore.GroupSection.HIDDEN && !policy.hasPin()) {
            PrivacyGate.showDirectPinFingerprintSetup(activity) {
                moveGroupToSection(activity, groupId, targetSection, onDone)
            }
            return
        }

        val name = groupName(activity, groupId)
        SmsGroupStore.setGroupSection(activity, groupId, targetSection)

        Thread {
            val movedCount = runCatching {
                var count = 0
                Realm.getDefaultInstance().use { realm ->
                    val allConversations = realm.where(Conversation::class.java)
                        .equalTo("blocked", false)
                        .findAll()
                    val matchingIds = ArrayList<Long>()
                    for (i in 0 until allConversations.size) {
                        val c = allConversations[i] ?: continue
                        if (!c.isValid) continue
                        if (resolveGroup(activity, c) == groupId) {
                            matchingIds.add(c.id)
                        }
                    }
                    count = matchingIds.size
                    if (matchingIds.isNotEmpty()) {
                        realm.executeTransaction {
                            matchingIds.forEach { tid ->
                                val c = realm.where(Conversation::class.java).equalTo("id", tid).findFirst()
                                    ?: return@forEach
                                when (targetSection) {
                                    SmsGroupStore.GroupSection.MAIN -> {
                                        c.textoLocked = false
                                        c.archived = false
                                    }
                                    SmsGroupStore.GroupSection.ARCHIVED -> {
                                        c.textoLocked = false
                                        c.archived = true
                                    }
                                    SmsGroupStore.GroupSection.HIDDEN -> {
                                        c.textoLocked = true
                                        c.archived = true
                                        if (android.os.Build.VERSION.SDK_INT >= 26) {
                                            val nm = activity.getSystemService(NotificationManager::class.java)
                                            nm.getNotificationChannel("notifications_${c.id}")?.let { ch ->
                                                ch.name = "Protected conversation"
                                                ch.description = "Content hidden by Texto"
                                                nm.createNotificationChannel(ch)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (targetSection != SmsGroupStore.GroupSection.MAIN) {
                    activity.getSystemService(NotificationManager::class.java).cancelAll()
                }
                activity.sendBroadcast(
                    Intent(activity, dev.octoshrimpy.quik.feature.widget.WidgetProvider::class.java)
                        .setAction("${activity.packageName}.action.ACTION_NOTIFY_DATASET_CHANGED")
                )
                count
            }.getOrDefault(0)

            activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    val destLabel = when (targetSection) {
                        SmsGroupStore.GroupSection.MAIN -> "Inbox"
                        SmsGroupStore.GroupSection.ARCHIVED -> "Archive"
                        SmsGroupStore.GroupSection.HIDDEN -> "Private Vault"
                    }
                    val detail = if (movedCount > 0) " ($movedCount moved)" else ""
                    Toast.makeText(activity, "\"$name\" moved to $destLabel$detail", Toast.LENGTH_LONG).show()
                    onDone?.invoke()
                }
            }
        }.start()
    }

    fun assignConversation(context: Context, threadId: Long, addresses: List<String>, groupId: String?) {
        assignConversations(context, listOf(threadId to addresses), groupId)
    }

    fun assignConversations(context: Context, items: List<Pair<Long, List<String>>>, groupId: String?) {
        if (items.isEmpty()) return
        val policy = TextoPolicy(context)
        val snap = SmsGroupStore.snapshot(context)
        val senders = snap.manualBySender.toMutableMap()
        val threads = snap.manualByThread.toMutableMap()

        for ((threadId, addresses) in items) {
            val normalized = addresses.mapNotNull { addr ->
                policy.normalize(addr).takeIf { it.isNotBlank() }
            }
            if (groupId == null || groupId == SmsClassifier.GROUP_ALL) {
                threads.remove(threadId)
                if (normalized.size == 1) {
                    senders.remove(normalized.first())
                }
            } else {
                threads[threadId] = groupId
                if (normalized.size == 1) {
                    senders[normalized.first()] = groupId
                }
            }
        }

        TextoAppearance.prefs(context).edit()
            .putString(SmsGroupStore.KEY_MANUAL_SENDERS, SmsGroupStore.serializeStringMap(senders))
            .putString(SmsGroupStore.KEY_MANUAL_THREADS, SmsGroupStore.serializeLongMap(threads))
            .apply()
        SmsGroupStore.invalidate()
    }

    fun hasManualAssignment(context: Context, threadId: Long, addresses: List<String>): Boolean {
        val snap = SmsGroupStore.snapshot(context)
        if (snap.manualByThread.containsKey(threadId)) return true
        val policy = TextoPolicy(context)
        return addresses.size == 1 && snap.manualBySender.containsKey(policy.normalize(addresses.first()))
    }

    fun clearAllManualAssignments(context: Context) {
        TextoAppearance.prefs(context).edit()
            .remove(SmsGroupStore.KEY_MANUAL_SENDERS)
            .remove(SmsGroupStore.KEY_MANUAL_THREADS)
            .apply()
        SmsGroupStore.invalidate()
    }

    fun resolveGroup(context: Context, conversation: Conversation): String {
        if (!conversation.isValid) return SmsClassifier.GROUP_PERSONAL
        val recipients = conversation.recipients
        val addresses = recipients.mapNotNull { it.address.takeIf(String::isNotBlank) }
        val hasContact = recipients.any { it.contact != null }
        val snippet = conversation.snippet.orEmpty()
        return SmsGroupStore.resolveGroupId(
            context = context,
            threadId = conversation.id,
            addresses = addresses,
            title = conversation.getTitle(),
            snippet = snippet,
            hasContact = hasContact
        )
    }

    fun isConversationMutedByGroup(context: Context, conversation: Conversation): Boolean {
        val group = resolveGroup(context, conversation)
        return isGroupMuted(context, group)
    }

    fun matchesGroup(context: Context, conversation: Conversation, selectedGroupId: String): Boolean {
        if (selectedGroupId == SmsClassifier.GROUP_ALL) return true
        return resolveGroup(context, conversation) == selectedGroupId
    }
}
