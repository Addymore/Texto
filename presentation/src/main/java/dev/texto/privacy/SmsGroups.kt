package dev.texto.privacy

import android.content.Context
import dev.octoshrimpy.quik.model.Conversation
import org.json.JSONArray
import org.json.JSONObject

/**
 * Manages automatic SMS classification, custom user groups, drag-to-reorder tab order,
 * soft-delete & restore for both built-in and custom groups, per-group notification mute,
 * and single/batch manual assignments with an O(1) cached snapshot.
 */
object SmsGroups {

    data class GroupTab(
        val id: String,
        val name: String,
        val isCustom: Boolean
    )

    private data class Snapshot(
        val rev: Int,
        val autoEnabled: Boolean,
        val customGroups: List<GroupTab>,
        val deletedBuiltIns: Set<String>,
        val deletedCustoms: List<GroupTab>,
        val tabOrder: List<String>,
        val mutedGroups: Set<String>,
        val manualBySender: Map<String, String>,
        val manualByThread: Map<Long, String>
    )

    private const val KEY_AUTO_ENABLED = "sms_groups_auto_enabled"
    private const val KEY_TABS_VISIBLE = "sms_groups_tabs_visible"
    private const val KEY_CUSTOM_GROUPS = "sms_groups_custom_v1"
    private const val KEY_DELETED_BUILTINS = "sms_groups_deleted_builtins_v1"
    private const val KEY_DELETED_CUSTOMS = "sms_groups_deleted_customs_v1"
    private const val KEY_TAB_ORDER = "sms_groups_order_v1"
    private const val KEY_MUTED_GROUPS = "sms_groups_muted_v1"
    private const val KEY_MANUAL_SENDERS = "sms_groups_manual_senders_v1"
    private const val KEY_MANUAL_THREADS = "sms_groups_manual_threads_v1"

    @Volatile var revision: Int = 1
        private set

    @Volatile private var cached: Snapshot? = null

    val builtInTabs: List<GroupTab> = listOf(
        GroupTab(SmsClassifier.GROUP_ALL, "All", false),
        GroupTab(SmsClassifier.GROUP_PERSONAL, "Personal", false),
        GroupTab(SmsClassifier.GROUP_FINANCE, "Finance", false),
        GroupTab(SmsClassifier.GROUP_OTP, "Codes", false),
        GroupTab(SmsClassifier.GROUP_UPDATES, "Updates", false)
    )

    fun tabsVisible(context: Context): Boolean =
        TextoAppearance.prefs(context).getBoolean(KEY_TABS_VISIBLE, true)

    fun setTabsVisible(context: Context, visible: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(KEY_TABS_VISIBLE, visible).apply()
        invalidate()
    }

    fun autoEnabled(context: Context): Boolean = snapshot(context).autoEnabled

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply()
        invalidate()
    }

    fun allTabs(context: Context): List<GroupTab> {
        val snap = snapshot(context)
        val activeBuiltIns = if (snap.autoEnabled) {
            builtInTabs.drop(1).filterNot { it.id in snap.deletedBuiltIns }
        } else {
            emptyList()
        }
        val pool = (activeBuiltIns + snap.customGroups).associateBy { it.id }
        val ordered = ArrayList<GroupTab>(pool.size + 1)
        ordered.add(builtInTabs.first()) // "All" always pinned first

        snap.tabOrder.forEach { id ->
            pool[id]?.let { ordered.add(it) }
        }
        val seen = ordered.map { it.id }.toHashSet()
        (activeBuiltIns + snap.customGroups).forEach { tab ->
            if (tab.id !in seen) ordered.add(tab)
        }
        return ordered
    }

    fun assignableTabs(context: Context): List<GroupTab> =
        allTabs(context).filter { it.id != SmsClassifier.GROUP_ALL }

    fun customGroups(context: Context): List<GroupTab> = snapshot(context).customGroups

    fun deletedGroups(context: Context): List<GroupTab> {
        val snap = snapshot(context)
        val builtIns = builtInTabs.drop(1).filter { it.id in snap.deletedBuiltIns }
        return builtIns + snap.deletedCustoms
    }

    fun mutedGroups(context: Context): Set<String> = snapshot(context).mutedGroups

    fun isGroupMuted(context: Context, groupId: String): Boolean =
        groupId != SmsClassifier.GROUP_ALL && groupId in snapshot(context).mutedGroups

    fun setGroupMuted(context: Context, groupId: String, muted: Boolean) {
        if (groupId == SmsClassifier.GROUP_ALL) return
        val next = snapshot(context).mutedGroups.toMutableSet()
        if (muted) next.add(groupId) else next.remove(groupId)
        TextoAppearance.prefs(context).edit()
            .putStringSet(KEY_MUTED_GROUPS, next)
            .apply()
        invalidate()
    }

    fun saveOrder(context: Context, orderedIds: List<String>) {
        val clean = orderedIds.filter { it != SmsClassifier.GROUP_ALL }.distinct()
        TextoAppearance.prefs(context).edit()
            .putString(KEY_TAB_ORDER, JSONArray(clean).toString())
            .apply()
        invalidate()
    }

    fun groupName(context: Context, groupId: String): String {
        val snap = snapshot(context)
        return (builtInTabs + snap.customGroups + snap.deletedCustoms)
            .firstOrNull { it.id == groupId }?.name ?: "All"
    }

    fun createCustomGroup(context: Context, rawName: String): GroupTab? {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return null
        val snap = snapshot(context)
        val existingActive = (builtInTabs + snap.customGroups).firstOrNull {
            it.name.equals(clean, ignoreCase = true)
        }
        if (existingActive != null) {
            if (existingActive.id in snap.deletedBuiltIns) {
                restoreGroup(context, existingActive.id)
            }
            return existingActive
        }

        // If a deleted custom group has the same name, restore it cleanly
        val deletedMatch = snap.deletedCustoms.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (deletedMatch != null) {
            restoreGroup(context, deletedMatch.id)
            return deletedMatch
        }

        val id = "custom_${System.currentTimeMillis()}"
        val created = GroupTab(id, clean, true)
        val nextOrder = (snap.tabOrder + id).distinct()
        TextoAppearance.prefs(context).edit()
            .putString(KEY_CUSTOM_GROUPS, serializeGroups(snap.customGroups + created))
            .putString(KEY_TAB_ORDER, JSONArray(nextOrder).toString())
            .apply()
        invalidate()
        return created
    }

    fun renameCustomGroup(context: Context, groupId: String, rawName: String): Boolean {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return false
        val snap = snapshot(context)
        if (snap.customGroups.none { it.id == groupId }) return false
        val updated = snap.customGroups.map { if (it.id == groupId) it.copy(name = clean) else it }
        TextoAppearance.prefs(context).edit()
            .putString(KEY_CUSTOM_GROUPS, serializeGroups(updated))
            .apply()
        invalidate()
        return true
    }

    /**
     * Soft-deletes any built-in (except All) or custom group so it can be restored later
     * without losing its name or manual assignments.
     */
    fun deleteGroup(context: Context, groupId: String): Boolean {
        if (groupId == SmsClassifier.GROUP_ALL) return false
        val snap = snapshot(context)
        val edit = TextoAppearance.prefs(context).edit()
        val builtIn = builtInTabs.drop(1).firstOrNull { it.id == groupId }
        if (builtIn != null) {
            val nextDeleted = snap.deletedBuiltIns + groupId
            edit.putStringSet(KEY_DELETED_BUILTINS, nextDeleted)
            edit.apply()
            invalidate()
            return true
        }
        val custom = snap.customGroups.firstOrNull { it.id == groupId } ?: return false
        val remaining = snap.customGroups.filterNot { it.id == groupId }
        val nextDeletedCustoms = (snap.deletedCustoms.filterNot { it.id == groupId } + custom)
        edit.putString(KEY_CUSTOM_GROUPS, serializeGroups(remaining))
        edit.putString(KEY_DELETED_CUSTOMS, serializeGroups(nextDeletedCustoms))
        edit.apply()
        invalidate()
        return true
    }

    fun restoreGroup(context: Context, groupId: String): Boolean {
        val snap = snapshot(context)
        val edit = TextoAppearance.prefs(context).edit()
        if (groupId in snap.deletedBuiltIns) {
            edit.putStringSet(KEY_DELETED_BUILTINS, snap.deletedBuiltIns - groupId)
            edit.apply()
            invalidate()
            return true
        }
        val custom = snap.deletedCustoms.firstOrNull { it.id == groupId } ?: return false
        val nextActive = snap.customGroups.filterNot { it.id == groupId } + custom
        val nextDeleted = snap.deletedCustoms.filterNot { it.id == groupId }
        edit.putString(KEY_CUSTOM_GROUPS, serializeGroups(nextActive))
        edit.putString(KEY_DELETED_CUSTOMS, serializeGroups(nextDeleted))
        edit.apply()
        invalidate()
        return true
    }

    fun restoreAllDeletedGroups(context: Context) {
        val snap = snapshot(context)
        val mergedCustoms = (snap.customGroups + snap.deletedCustoms).distinctBy { it.id }
        TextoAppearance.prefs(context).edit()
            .remove(KEY_DELETED_BUILTINS)
            .remove(KEY_DELETED_CUSTOMS)
            .putString(KEY_CUSTOM_GROUPS, serializeGroups(mergedCustoms))
            .apply()
        invalidate()
    }

    fun purgeDeletedCustomGroup(context: Context, groupId: String) {
        val snap = snapshot(context)
        val nextDeleted = snap.deletedCustoms.filterNot { it.id == groupId }
        val cleanedSenders = snap.manualBySender.filterValues { it != groupId }
        val cleanedThreads = snap.manualByThread.filterValues { it != groupId }
        val cleanedOrder = snap.tabOrder.filterNot { it == groupId }
        val cleanedMuted = snap.mutedGroups - groupId
        TextoAppearance.prefs(context).edit()
            .putString(KEY_DELETED_CUSTOMS, serializeGroups(nextDeleted))
            .putString(KEY_MANUAL_SENDERS, serializeStringMap(cleanedSenders))
            .putString(KEY_MANUAL_THREADS, serializeLongMap(cleanedThreads))
            .putString(KEY_TAB_ORDER, JSONArray(cleanedOrder).toString())
            .putStringSet(KEY_MUTED_GROUPS, cleanedMuted)
            .apply()
        invalidate()
    }

    fun assignConversation(context: Context, threadId: Long, addresses: List<String>, groupId: String?) {
        assignConversations(context, listOf(threadId to addresses), groupId)
    }

    fun assignConversations(context: Context, items: List<Pair<Long, List<String>>>, groupId: String?) {
        if (items.isEmpty()) return
        val policy = TextoPolicy(context)
        val snap = snapshot(context)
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
            .putString(KEY_MANUAL_SENDERS, serializeStringMap(senders))
            .putString(KEY_MANUAL_THREADS, serializeLongMap(threads))
            .apply()
        invalidate()
    }

    fun hasManualAssignment(context: Context, threadId: Long, addresses: List<String>): Boolean {
        val snap = snapshot(context)
        if (snap.manualByThread.containsKey(threadId)) return true
        val policy = TextoPolicy(context)
        return addresses.size == 1 && snap.manualBySender.containsKey(policy.normalize(addresses.first()))
    }

    fun clearAllManualAssignments(context: Context) {
        TextoAppearance.prefs(context).edit()
            .remove(KEY_MANUAL_SENDERS)
            .remove(KEY_MANUAL_THREADS)
            .apply()
        invalidate()
    }

    fun resolveGroup(context: Context, conversation: Conversation): String {
        if (!conversation.isValid) return SmsClassifier.GROUP_PERSONAL
        val snap = snapshot(context)
        val activeIds = buildSet {
            if (snap.autoEnabled) {
                builtInTabs.drop(1).forEach { if (it.id !in snap.deletedBuiltIns) add(it.id) }
            }
            snap.customGroups.forEach { add(it.id) }
        }

        snap.manualByThread[conversation.id]?.takeIf { it in activeIds }?.let { return it }

        val recipients = conversation.recipients
        if (recipients.size == 1) {
            val addr = recipients[0]?.address
            if (!addr.isNullOrBlank()) {
                val normalized = TextoPolicy(context).normalize(addr)
                snap.manualBySender[normalized]?.takeIf { it in activeIds }?.let { return it }
            }
        }

        if (!snap.autoEnabled) return SmsClassifier.GROUP_ALL

        val addresses = recipients.mapNotNull { it.address.takeIf(String::isNotBlank) }
        val hasContact = recipients.any { it.contact != null }
        val snippet = conversation.snippet.orEmpty()
        val autoGroup = SmsClassifier.classify(
            addresses = addresses,
            title = conversation.getTitle(),
            snippet = snippet,
            hasContact = hasContact
        )
        return if (autoGroup in activeIds) autoGroup else SmsClassifier.GROUP_ALL
    }

    fun isConversationMutedByGroup(context: Context, conversation: Conversation): Boolean {
        val group = resolveGroup(context, conversation)
        return isGroupMuted(context, group)
    }

    fun matchesGroup(context: Context, conversation: Conversation, selectedGroupId: String): Boolean {
        if (selectedGroupId == SmsClassifier.GROUP_ALL) return true
        return resolveGroup(context, conversation) == selectedGroupId
    }

    private fun invalidate() {
        cached = null
        revision++
    }

    private fun snapshot(context: Context): Snapshot {
        val prefs = TextoAppearance.prefs(context)
        val autoEnabled = prefs.getBoolean(KEY_AUTO_ENABLED, true)
        val current = cached
        val rev = revision
        if (current != null && current.rev == rev && current.autoEnabled == autoEnabled) return current

        val customGroups = parseGroups(prefs.getString(KEY_CUSTOM_GROUPS, null))
        val deletedBuiltIns = prefs.getStringSet(KEY_DELETED_BUILTINS, emptySet())?.toSet() ?: emptySet()
        val deletedCustoms = parseGroups(prefs.getString(KEY_DELETED_CUSTOMS, null))
        val tabOrder = parseStringList(prefs.getString(KEY_TAB_ORDER, null))
        val muted = prefs.getStringSet(KEY_MUTED_GROUPS, emptySet())?.toSet() ?: emptySet()
        val manualSenders = parseStringMap(prefs.getString(KEY_MANUAL_SENDERS, null))
        val manualThreads = parseLongMap(prefs.getString(KEY_MANUAL_THREADS, null))

        val fresh = Snapshot(
            rev = rev,
            autoEnabled = autoEnabled,
            customGroups = customGroups,
            deletedBuiltIns = deletedBuiltIns,
            deletedCustoms = deletedCustoms,
            tabOrder = tabOrder,
            mutedGroups = muted,
            manualBySender = manualSenders,
            manualByThread = manualThreads
        )
        cached = fresh
        return fresh
    }

    private fun serializeGroups(groups: List<GroupTab>): String {
        val arr = JSONArray()
        groups.forEach { g ->
            arr.put(JSONObject().apply {
                put("id", g.id)
                put("name", g.name)
            })
        }
        return arr.toString()
    }

    private fun parseGroups(raw: String?): List<GroupTab> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                GroupTab(obj.getString("id"), obj.getString("name"), true)
            }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun serializeStringMap(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    private fun parseStringMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val result = HashMap<String, String>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) result[k] = v
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun serializeLongMap(map: Map<Long, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k.toString(), v) }
        return obj.toString()
    }

    private fun parseLongMap(raw: String?): Map<Long, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val result = HashMap<Long, String>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val id = k.toLongOrNull()
                val v = obj.optString(k)
                if (id != null && v.isNotBlank()) result[id] = v
            }
            result
        }.getOrDefault(emptyMap())
    }
}
