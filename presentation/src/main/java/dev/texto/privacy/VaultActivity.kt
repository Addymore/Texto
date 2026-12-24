package dev.texto.privacy

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import dagger.android.AndroidInjection
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.base.QkThemedActivity
import dev.octoshrimpy.quik.feature.conversations.ConversationsAdapter
import dev.octoshrimpy.quik.model.Conversation
import dev.octoshrimpy.quik.repository.MessageRepository
import io.realm.Case
import io.realm.Realm
import io.realm.RealmResults
import io.realm.Sort
import javax.inject.Inject

class VaultActivity : QkThemedActivity() {
    @Inject lateinit var conversationsAdapter: ConversationsAdapter

    private var realm: Realm? = null
    private lateinit var list: RecyclerView
    private lateinit var groupTabs: SmsGroupTabsView
    private lateinit var emptyView: TextView
    private var query = ""
    private var lastResults: RealmResults<Conversation>? = null
    private var lastCounts: Map<String, Int> = emptyMap()
    private var lastUnread: Set<String> = emptySet()
    private var dialog: androidx.appcompat.app.AlertDialog? = null

    override fun onCreate(state: Bundle?) {
        AndroidInjection.inject(this)
        super.onCreate(state)
        TextoTheme.apply(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!PrivacyGate.unlocked) { finish(); return }
        setContentView(R.layout.texto_vault)
        findViewById<ReachableMessagesLayout>(R.id.textoReachable).apply {
            privatePullEnabled = false
            restingSubtitle = "Only visible while unlocked"
        }
        InboxArtwork.background(findViewById(R.id.textoReachable), "background_image")
        InboxArtwork.background(findViewById(R.id.textoHeader), "header_image")
        list = findViewById(R.id.recyclerView)
        emptyView = findViewById(R.id.privateEmpty)
        groupTabs = findViewById(R.id.vaultGroupTabs)
        groupTabs.section = SmsGroupStore.GroupSection.HIDDEN
        groupTabs.onGroupSelected = { groupId ->
            lastResults?.let { conversationsAdapter.setConversationsSource(it, groupId) }
            emptyView.text = if (groupId == SmsClassifier.GROUP_ALL) {
                "No private conversations to show"
            } else {
                "No private conversations in ${SmsGroups.groupName(this, groupId)}"
            }
        }
        groupTabs.onGroupsChanged = {
            load()
            groupTabs.render(lastCounts, lastUnread, force = true)
        }
        groupTabs.onMarkGroupRead = { groupId ->
            val unreadIds = conversationsAdapter.unreadThreadIdsInGroup(groupId)
            if (unreadIds.isNotEmpty()) {
                io.reactivex.Completable.fromAction { messageRepo.markRead(unreadIds) }
                    .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                    .subscribe({}, {})
            }
        }
        conversationsAdapter.onGroupsSnapshotChanged = { counts, unread ->
            lastCounts = counts
            lastUnread = unread
            groupTabs.render(counts, unread)
        }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = conversationsAdapter
        conversationsAdapter.emptyView = emptyView
        findViewById<TextInputEditText>(R.id.privateSearch).doAfterTextChanged { query = it.toString(); load() }
        findViewById<MaterialButton>(R.id.privateThemes).setOnClickListener {
            startActivity(Intent(this, ThemesActivity::class.java).putExtra("from_private", true))
        }
        findViewById<MaterialButton>(R.id.privateMore).setOnClickListener {
            val destinations = arrayOf(
                ProtectionActivity::class.java,
                TrashActivity::class.java,
                dev.octoshrimpy.quik.feature.backup.BackupActivity::class.java,
                dev.octoshrimpy.quik.feature.scheduled.ScheduledActivity::class.java
            )
            dialog = TextoDialogs.builder(this)
                .setTitle("Private options")
                .setItems(arrayOf("Privacy & protection", "Recycle bin", "Backup & restore", "Scheduled messages")) { _, i ->
                    if (PrivacyGate.unlocked) startActivity(Intent(this, destinations[i]).putExtra("protected_tools", true))
                }.show()
        }
        findViewById<MaterialButton>(R.id.privateLock).setOnClickListener {
            PrivacyGate.session.lock()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!PrivacyGate.unlocked) { finish(); return }
        if (!::list.isInitialized) return
        if (realm == null) realm = Realm.getDefaultInstance()
        groupTabs.visibility = if (SmsGroups.tabsVisible(this)) View.VISIBLE else View.GONE
        load()
        groupTabs.render(lastCounts, lastUnread, force = true)
        TextoAppearance.smooth(list)
        TextoAppearance.refreshRate(this)
        listOf(R.id.privateThemes, R.id.privateMore, R.id.privateLock).forEach { id ->
            findViewById<MaterialButton>(id).apply {
                backgroundTintList = android.content.res.ColorStateList.valueOf(TextoAppearance.accent(this@VaultActivity))
                setTextColor(TextoAppearance.onAccent(this@VaultActivity))
            }
        }
    }

    private fun load() {
        if (!PrivacyGate.unlocked) return
        val r = realm ?: return
        r.refresh()
        val matches = r.where(Conversation::class.java).equalTo("textoLocked", true).isNotNull("lastMessage")
        if (query.isNotBlank()) {
            matches.beginGroup()
                .contains("recipients.address", query, Case.INSENSITIVE).or()
                .contains("recipients.contact.name", query, Case.INSENSITIVE).or()
                .contains("lastMessage.body", query, Case.INSENSITIVE)
                .endGroup()
        }
        val results = matches.sort(arrayOf("pinned", "lastMessage.date"), arrayOf(Sort.DESCENDING, Sort.DESCENDING)).findAll()
        lastResults = results
        val selectedGroup = if (SmsGroups.tabsVisible(this)) {
            val visibleTabs = SmsGroups.tabsForSection(this, SmsGroupStore.GroupSection.HIDDEN, lastCounts)
            val cur = groupTabs.currentGroupId()
            if (visibleTabs.any { it.id == cur }) cur
            else {
                val fallback = visibleTabs.firstOrNull()?.id ?: SmsClassifier.GROUP_ALL
                groupTabs.selectGroup(fallback, notify = false)
                fallback
            }
        } else {
            SmsClassifier.GROUP_ALL
        }
        conversationsAdapter.setConversationsSource(results, selectedGroup, reportCounts = true)
    }

    override fun onPause() {
        dialog?.dismiss()
        super.onPause()
    }

    override fun onDestroy() {
        if (::list.isInitialized) {
            list.adapter = null
            conversationsAdapter.setConversationsSource(null, SmsClassifier.GROUP_ALL, reportCounts = false)
        }
        realm?.close()
        realm = null
        super.onDestroy()
    }
}
