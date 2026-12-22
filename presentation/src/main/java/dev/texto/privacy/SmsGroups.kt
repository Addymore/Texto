package dev.texto.privacy

import android.content.Context
import dev.octoshrimpy.quik.model.Conversation
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores automatic-grouping preference, custom user groups, and per-sender / per-thread
 * manual group assignments in SharedPreferences with an in-memory cached snapshot for O(1) lookups.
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
        val manualBySender: Map<String, String>,
        val manualByThread: Map<Long, String>
    )

    private const val KEY_AUTO_ENABLED = "sms_groups_auto_enabled"
    private const val KEY_CUSTOM_GROUPS = "sms_groups_custom_v1"
    private const val KEY_MANUAL_SENDERS = "sms_groups_manual_senders_v1"
    private const val KEY_MANUAL_THREADS = "sms_groups_manual_threads_v1"
    private const val KEY_TABS_VISIBLE = "sms_groups_tabs_visible"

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
        val base = if (snap.autoEnabled) builtInTabs else listOf(builtInTabs.first())
        return base + snap.customGroups
    }

    fun assignableTabs(context: Context): List<GroupTab> {
        val snap = snapshot(context)
        val builtInAssignable = builtInTabs.drop(1) // Personal, Finance, Codes, Updates
        return builtInAssignable + snap.customGroups
    }

    fun customGroups(context: Context): List<GroupTab> = snapshot(context).customGroups

    fun groupName(context: Context, groupId: String): String =
        (builtInTabs + snapshot(context).customGroups).firstOrNull { it.id == groupId }?.name ?: "All"

    fun createCustomGroup(context: Context, rawName: String): GroupTab? {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return null
        val snap = snapshot(context)
        val existing = (builtInTabs + snap.customGroups).firstOrNull {
            it.name.equals(clean, ignoreCase = true)
        }
        if (existing != null) return existing

        val id = "custom_${System.currentTimeMillis()}"
        val created = GroupTab(id, clean, true)
        saveCustomGroups(context, snap.customGroups + created)
        return created
    }

    fun renameCustomGroup(context: Context, groupId: String, rawName: String): Boolean {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return false
        val snap = snapshot(context)
        if (snap.customGroups.none { it.id == groupId }) return false
        val updated = snap.customGroups.map { if (it.id == groupId) it.copy(name = clean) else it }
        saveCustomGroups(context, updated)
        return true
    }

    fun deleteCustomGroup(context: Context, groupId: String) {
        val snap = snapshot(context)
        val remaining = snap.customGroups.filterNot { it.id == groupId }
        val cleanedSenders = snap.manualBySender.filterValues { it != groupId }
        val cleanedThreads = snap.manualByThread.filterValues { it != groupId }
        val edit = TextoAppearance.prefs(context).edit()
        edit.putString(KEY_CUSTOM_GROUPS, serializeGroups(remaining))
        edit.putString(KEY_MANUAL_SENDERS, serializeStringMap(cleanedSenders))
        edit.putString(KEY_MANUAL_THREADS, serializeLongMap(cleanedThreads))
        edit.apply()
        invalidate()
    }

    fun assignConversation(context: Context, threadId: Long, addresses: List<String>, groupId: String?) {
        val policy = TextoPolicy(context)
        val snap = snapshot(context)
        val senders = snap.manualBySender.toMutableMap()
        val threads = snap.manualByThread.toMutableMap()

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
            // For 1-to-1 conversations, bind the sender too so future threads stay grouped
            if (normalized.size == 1) {
                senders[normalized.first()] = groupId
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

    /**
     * Resolves a conversation's effective group ID in O(1) using manual overrides first,
     * then automatic offline classification (when enabled).
     */
    fun resolveGroup(context: Context, conversation: Conversation): String {
        if (!conversation.isValid) return SmsClassifier.GROUP_PERSONAL
        val snap = snapshot(context)
        val validIds = buildSet {
            builtInTabs.forEach { add(it.id) }
            snap.customGroups.forEach { add(it.id) }
        }

        snap.manualByThread[conversation.id]?.takeIf { it in validIds }?.let { return it }

        val recipients = conversation.recipients
        if (recipients.size == 1) {
            val addr = recipients[0]?.address
            if (!addr.isNullOrBlank()) {
                val normalized = TextoPolicy(context).normalize(addr)
                snap.manualBySender[normalized]?.takeIf { it in validIds }?.let { return it }
            }
        }

        if (!snap.autoEnabled) return SmsClassifier.GROUP_ALL

        val addresses = recipients.mapNotNull { it.address.takeIf(String::isNotBlank) }
        val hasContact = recipients.any { it.contact != null }
        val snippet = conversation.snippet.orEmpty()
        return SmsClassifier.classify(
            addresses = addresses,
            title = conversation.getTitle(),
            snippet = snippet,
            hasContact = hasContact
        )
    }

    fun matchesGroup(context: Context, conversation: Conversation, selectedGroupId: String): Boolean {
        if (selectedGroupId == SmsClassifier.GROUP_ALL) return true
        return resolveGroup(context, conversation) == selectedGroupId
    }

    private fun saveCustomGroups(context: Context, groups: List<GroupTab>) {
        TextoAppearance.prefs(context).edit()
            .putString(KEY_CUSTOM_GROUPS, serializeGroups(groups))
            .apply()
        invalidate()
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
        val manualSenders = parseStringMap(prefs.getString(KEY_MANUAL_SENDERS, null))
        val manualThreads = parseLongMap(prefs.getString(KEY_MANUAL_THREADS, null))

        val fresh = Snapshot(rev, autoEnabled, customGroups, manualSenders, manualThreads)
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
