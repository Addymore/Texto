package dev.texto.privacy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared storage & resolution layer in :common so both :data (ReceiveSmsWorker)
 * and :presentation (SmsGroups, MainActivity, VaultActivity) resolve group membership,
 * group destination section (MAIN / ARCHIVED / HIDDEN), carrier ads filter, and "All" tab visibility
 * from the exact same cached snapshot.
 */
object SmsGroupStore {

    enum class GroupSection(val wire: String) {
        MAIN("main"),
        ARCHIVED("archived"),
        HIDDEN("hidden");

        companion object {
            fun fromWire(value: String?): GroupSection =
                values().firstOrNull { it.wire == value } ?: MAIN
        }
    }

    data class GroupTab(
        val id: String,
        val name: String,
        val isCustom: Boolean
    )

    data class Snapshot(
        val rev: Int,
        val autoEnabled: Boolean,
        val carrierAdsEnabled: Boolean,
        val showAllTab: Boolean,
        val customGroups: List<GroupTab>,
        val deletedBuiltIns: Set<String>,
        val deletedCustoms: List<GroupTab>,
        val tabOrder: List<String>,
        val mutedGroups: Set<String>,
        val groupSections: Map<String, GroupSection>,
        val manualBySender: Map<String, String>,
        val manualByThread: Map<Long, String>
    )

    const val KEY_AUTO_ENABLED = "sms_groups_auto_enabled"
    const val KEY_TABS_VISIBLE = "sms_groups_tabs_visible"
    const val KEY_SHOW_ALL_TAB = "sms_groups_show_all_tab"
    const val KEY_CARRIER_ADS_ENABLED = "sms_groups_carrier_ads_enabled"
    const val KEY_CUSTOM_GROUPS = "sms_groups_custom_v1"
    const val KEY_DELETED_BUILTINS = "sms_groups_deleted_builtins_v1"
    const val KEY_DELETED_CUSTOMS = "sms_groups_deleted_customs_v1"
    const val KEY_TAB_ORDER = "sms_groups_order_v1"
    const val KEY_MUTED_GROUPS = "sms_groups_muted_v1"
    const val KEY_GROUP_SECTIONS = "sms_groups_sections_v1"
    const val KEY_MANUAL_SENDERS = "sms_groups_manual_senders_v1"
    const val KEY_MANUAL_THREADS = "sms_groups_manual_threads_v1"

    val builtInTabs: List<GroupTab> = listOf(
        GroupTab(SmsClassifier.GROUP_ALL, "All", false),
        GroupTab(SmsClassifier.GROUP_PERSONAL, "Personal", false),
        GroupTab(SmsClassifier.GROUP_FINANCE, "Finance", false),
        GroupTab(SmsClassifier.GROUP_OTP, "Codes", false),
        GroupTab(SmsClassifier.GROUP_PROMOS, "Carrier & Ads", false),
        GroupTab(SmsClassifier.GROUP_UPDATES, "Updates", false)
    )

    @Volatile var revision: Int = 1
        private set

    @Volatile private var cached: Snapshot? = null

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("texto_privacy", Context.MODE_PRIVATE)

    fun invalidate() {
        cached = null
        revision++
    }

    fun snapshot(context: Context): Snapshot {
        val p = prefs(context)
        val autoEnabled = p.getBoolean(KEY_AUTO_ENABLED, true)
        val carrierAdsEnabled = p.getBoolean(KEY_CARRIER_ADS_ENABLED, true)
        val showAllTab = p.getBoolean(KEY_SHOW_ALL_TAB, true)
        val current = cached
        val rev = revision
        if (current != null &&
            current.rev == rev &&
            current.autoEnabled == autoEnabled &&
            current.carrierAdsEnabled == carrierAdsEnabled &&
            current.showAllTab == showAllTab
        ) {
            return current
        }

        val fresh = Snapshot(
            rev = rev,
            autoEnabled = autoEnabled,
            carrierAdsEnabled = carrierAdsEnabled,
            showAllTab = showAllTab,
            customGroups = parseGroups(p.getString(KEY_CUSTOM_GROUPS, null)),
            deletedBuiltIns = p.getStringSet(KEY_DELETED_BUILTINS, emptySet())?.toSet() ?: emptySet(),
            deletedCustoms = parseGroups(p.getString(KEY_DELETED_CUSTOMS, null)),
            tabOrder = parseStringList(p.getString(KEY_TAB_ORDER, null)),
            mutedGroups = p.getStringSet(KEY_MUTED_GROUPS, emptySet())?.toSet() ?: emptySet(),
            groupSections = parseSectionMap(p.getString(KEY_GROUP_SECTIONS, null)),
            manualBySender = parseStringMap(p.getString(KEY_MANUAL_SENDERS, null)),
            manualByThread = parseLongMap(p.getString(KEY_MANUAL_THREADS, null))
        )
        cached = fresh
        return fresh
    }

    fun sectionForGroup(context: Context, groupId: String): GroupSection {
        if (groupId == SmsClassifier.GROUP_ALL) return GroupSection.MAIN
        return snapshot(context).groupSections[groupId] ?: GroupSection.MAIN
    }

    fun setGroupSection(context: Context, groupId: String, section: GroupSection) {
        if (groupId == SmsClassifier.GROUP_ALL) return
        val next = snapshot(context).groupSections.toMutableMap()
        if (section == GroupSection.MAIN) {
            next.remove(groupId)
        } else {
            next[groupId] = section
        }
        prefs(context).edit()
            .putString(KEY_GROUP_SECTIONS, serializeSectionMap(next))
            .apply()
        invalidate()
    }

    fun activeGroupIds(snap: Snapshot): Set<String> = buildSet {
        if (snap.autoEnabled) {
            builtInTabs.drop(1).forEach { tab ->
                if (tab.id == SmsClassifier.GROUP_PROMOS && !snap.carrierAdsEnabled) return@forEach
                if (tab.id !in snap.deletedBuiltIns) add(tab.id)
            }
        }
        snap.customGroups.forEach { add(it.id) }
    }

    /**
     * Resolves a conversation's group ID using raw fields so :data workers can route incoming
     * messages to archived or hidden group lists without depending on :presentation.
     */
    fun resolveGroupId(
        context: Context,
        threadId: Long,
        addresses: List<String>,
        title: String,
        snippet: String,
        hasContact: Boolean
    ): String {
        val snap = snapshot(context)
        val activeIds = activeGroupIds(snap)

        snap.manualByThread[threadId]?.takeIf { it in activeIds }?.let { return it }

        if (addresses.size == 1) {
            val addr = addresses.first()
            if (addr.isNotBlank()) {
                val normalized = TextoPolicy(context).normalize(addr)
                snap.manualBySender[normalized]?.takeIf { it in activeIds }?.let { return it }
            }
        }

        if (!snap.autoEnabled) return SmsClassifier.GROUP_ALL

        val autoGroup = SmsClassifier.classify(
            addresses = addresses,
            title = title,
            snippet = snippet,
            hasContact = hasContact,
            carrierAdsEnabled = snap.carrierAdsEnabled
        )
        return if (autoGroup in activeIds) autoGroup else SmsClassifier.GROUP_ALL
    }

    fun resolveIncomingSection(
        context: Context,
        threadId: Long,
        addresses: List<String>,
        title: String,
        snippet: String,
        hasContact: Boolean
    ): GroupSection {
        val groupId = resolveGroupId(context, threadId, addresses, title, snippet, hasContact)
        return sectionForGroup(context, groupId)
    }

    fun serializeGroups(groups: List<GroupTab>): String {
        val arr = JSONArray()
        groups.forEach { g ->
            arr.put(JSONObject().apply {
                put("id", g.id)
                put("name", g.name)
            })
        }
        return arr.toString()
    }

    fun parseGroups(raw: String?): List<GroupTab> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                GroupTab(obj.getString("id"), obj.getString("name"), true)
            }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun serializeStringMap(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    fun parseStringMap(raw: String?): Map<String, String> {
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

    fun serializeLongMap(map: Map<Long, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k.toString(), v) }
        return obj.toString()
    }

    fun parseLongMap(raw: String?): Map<Long, String> {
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

    private fun serializeSectionMap(map: Map<String, GroupSection>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v.wire) }
        return obj.toString()
    }

    private fun parseSectionMap(raw: String?): Map<String, GroupSection> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val result = HashMap<String, GroupSection>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = GroupSection.fromWire(obj.optString(k))
                if (k.isNotBlank() && v != GroupSection.MAIN) result[k] = v
            }
            result
        }.getOrDefault(emptyMap())
    }
}
