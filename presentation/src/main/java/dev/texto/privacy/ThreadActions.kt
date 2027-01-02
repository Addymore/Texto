package dev.texto.privacy

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.octoshrimpy.quik.model.Conversation
import io.realm.Realm

object ThreadActions {
    fun show(activity: Activity, id: Long, select: () -> Unit, onGroupChanged: (() -> Unit)? = null) {
        val state = Realm.getDefaultInstance().use { r ->
            r.where(Conversation::class.java).equalTo("id", id).findFirst()?.let {
                Triple(it.textoLocked, it.archived, it.pinned)
            }
        } ?: return
        if (state.first && !PrivacyGate.unlocked) return
        val pinLabel = if (state.third) "Unpin from top" else "Pin to top"
        val labels = if (state.first) arrayOf(pinLabel, "Move to group…", "Move to normal messages", "Move to archive (remove lock)", "Move to recycle bin")
            else if (state.second) arrayOf(pinLabel, "Move to group…", "Move to normal messages", "Lock & archive this number", "Move to recycle bin", "Select multiple")
            else arrayOf(pinLabel, "Move to group…", "Archive", "Lock & archive this number", "Move to recycle bin", "Select multiple")
        dev.texto.privacy.TextoDialogs.builder(activity).setTitle("Conversation actions")
            .setItems(labels) { _, rawWhich ->
                if (rawWhich == 0) {
                    togglePinConversation(activity, id, !state.third, onGroupChanged)
                    return@setItems
                }
                if (rawWhich == 1) {
                    showMoveToGroupDialog(activity, id, onGroupChanged)
                    return@setItems
                }
                val which = rawWhich - 2
                if (which == 3) { select(); return@setItems }
                if ((state.first && which < 2) || (state.second && which == 0)) {
                    TextoDialogs.builder(activity).setTitle(labels[rawWhich]).setMessage("This changes the number rules for every conversation containing these participants, including future messages.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Move") { _,_ -> moveOut(activity,id,state.first && which == 1) }.show()
                    return@setItems
                }
                val policy = TextoPolicy(activity)
                if (which == 1) {
                    lockConversation(activity, id)
                    return@setItems
                }
                Thread {
                    val result = runCatching {
                        Realm.getDefaultInstance().use { realm ->
                            val thread = realm.where(Conversation::class.java).equalTo("id",id).findFirst() ?: return@use
                            check(!thread.textoLocked || PrivacyGate.unlocked)
                            when(which) {
                                0 -> { policy.save("archived",policy.entries("archived") + thread.recipients.map { it.address }); realm.executeTransaction { thread.archived = true } }
                                1 -> {
                                    policy.save("locked",policy.entries("locked") + thread.recipients.map { it.address })
                                    realm.executeTransaction {
                                        realm.where(Conversation::class.java).findAll().forEach { conversation ->
                                            if (conversation.recipients.any { policy.decision(it.address).locked }) { conversation.textoLocked=true; conversation.archived=true
                                                if (android.os.Build.VERSION.SDK_INT >= 26) {
                                                    val manager = activity.getSystemService(NotificationManager::class.java)
                                                    manager.getNotificationChannel("notifications_${conversation.id}")?.let { channel -> channel.name="Protected conversation"; channel.description="Content hidden by Texto"; manager.createNotificationChannel(channel) }
                                                } }
                                        }
                                    }
                                }
                                2 -> {
                                    val ids = realm.where(dev.octoshrimpy.quik.model.Message::class.java).equalTo("threadId",id).equalTo("trashedAt",0L).findAll().map { it.id }
                                    realm.executeTransaction { thread.draft="" }
                                    TrashStore(activity).move(ids)
                                }
                            }
                        }
                        activity.getSystemService(NotificationManager::class.java).cancelAll()
                        if (android.os.Build.VERSION.SDK_INT >= 25 && which == 1) {
                            val manager = activity.getSystemService(android.content.pm.ShortcutManager::class.java)
                            manager.removeAllDynamicShortcuts(); manager.disableShortcuts(manager.pinnedShortcuts.map { it.id })
                        }
                        activity.sendBroadcast(Intent(activity,dev.octoshrimpy.quik.feature.widget.WidgetProvider::class.java).setAction("${activity.packageName}.action.ACTION_NOTIFY_DATASET_CHANGED"))
                    }
                    activity.runOnUiThread { if (!activity.isDestroyed) Toast.makeText(activity,
                        if(result.isSuccess) arrayOf("Archived", "Conversation locked.","Moved to recycle bin")[which] else "Could not apply the action. Please try again.",Toast.LENGTH_LONG).show() }
                }.start()
            }.show()
    }
    private fun togglePinConversation(activity: Activity, id: Long, pinned: Boolean, onDone: (() -> Unit)? = null) {
        Thread {
            val result = runCatching {
                Realm.getDefaultInstance().use { realm ->
                    val thread = realm.where(Conversation::class.java).equalTo("id", id).findFirst() ?: return@use
                    realm.executeTransaction { thread.pinned = pinned }
                }
                activity.sendBroadcast(
                    Intent(activity, dev.octoshrimpy.quik.feature.widget.WidgetProvider::class.java)
                        .setAction("${activity.packageName}.action.ACTION_NOTIFY_DATASET_CHANGED")
                )
            }
            activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    Toast.makeText(
                        activity,
                        if (result.isSuccess) {
                            if (pinned) "Pinned to top" else "Unpinned"
                        } else "Could not update pin state.",
                        Toast.LENGTH_SHORT
                    ).show()
                    onDone?.invoke()
                }
            }
        }.start()
    }

    fun lockConversation(activity: Activity, id: Long, onDone: (() -> Unit)? = null) {
        val policy = TextoPolicy(activity)
        if (!policy.hasPin()) {
            PrivacyGate.showDirectPinFingerprintSetup(activity) {
                lockConversation(activity, id, onDone)
            }
            return
        }
        Thread {
            val result = runCatching {
                Realm.getDefaultInstance().use { realm ->
                    val thread = realm.where(Conversation::class.java).equalTo("id", id).findFirst() ?: return@use
                    check(!thread.textoLocked || PrivacyGate.unlocked)
                    policy.save("locked", policy.entries("locked") + thread.recipients.map { it.address })
                    realm.executeTransaction {
                        realm.where(Conversation::class.java).findAll().forEach { conversation ->
                            if (conversation.recipients.any { policy.decision(it.address).locked }) {
                                conversation.textoLocked = true
                                conversation.archived = true
                                if (android.os.Build.VERSION.SDK_INT >= 26) {
                                    val manager = activity.getSystemService(NotificationManager::class.java)
                                    manager.getNotificationChannel("notifications_${conversation.id}")?.let { channel ->
                                        channel.name = "Protected conversation"
                                        channel.description = "Content hidden by Texto"
                                        manager.createNotificationChannel(channel)
                                    }
                                }
                            }
                        }
                    }
                }
                activity.getSystemService(NotificationManager::class.java).cancelAll()
                if (android.os.Build.VERSION.SDK_INT >= 25) {
                    val manager = activity.getSystemService(android.content.pm.ShortcutManager::class.java)
                    manager.removeAllDynamicShortcuts()
                    manager.disableShortcuts(manager.pinnedShortcuts.map { it.id })
                }
                activity.sendBroadcast(
                    Intent(activity, dev.octoshrimpy.quik.feature.widget.WidgetProvider::class.java)
                        .setAction("${activity.packageName}.action.ACTION_NOTIFY_DATASET_CHANGED")
                )
            }
            activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    Toast.makeText(
                        activity,
                        if (result.isSuccess) "Conversation locked." else "Could not lock conversation. Please try again.",
                        Toast.LENGTH_LONG
                    ).show()
                    onDone?.invoke()
                }
            }
        }.start()
    }

    private fun moveOut(activity: Activity, id: Long, archive: Boolean) {
        Thread {
            val result=runCatching {
                Realm.getDefaultInstance().use { r ->
                    val thread=r.where(Conversation::class.java).equalTo("id",id).findFirst() ?: error("Conversation missing")
                    val policy=TextoPolicy(activity)
                    check(!thread.textoLocked || PrivacyGate.unlocked)
                    val numbers=thread.recipients.map { policy.normalize(it.address) }.toSet()
                    policy.save("locked",policy.entries("locked")-numbers)
                    policy.save("archived",if(archive) policy.entries("archived")+numbers else policy.entries("archived")-numbers)
                    r.executeTransaction {
                        r.where(Conversation::class.java).findAll().filter { c -> c.recipients.any { policy.normalize(it.address) in numbers } }.forEach { c ->
                            c.textoLocked=c.recipients.any { policy.decision(it.address).locked }
                            c.archived=c.recipients.any { policy.decision(it.address).archived }
                        }
                    }
                }
                activity.getSystemService(NotificationManager::class.java).cancelAll()
                activity.sendBroadcast(Intent(activity,dev.octoshrimpy.quik.feature.widget.WidgetProvider::class.java).setAction("${activity.packageName}.action.ACTION_NOTIFY_DATASET_CHANGED"))
            }
            activity.runOnUiThread { if(!activity.isDestroyed) Toast.makeText(activity,if(result.isSuccess) "Conversation moved" else "Could not move conversation. Unlock and try again.",Toast.LENGTH_LONG).show() }
        }.start()
    }

    fun showMoveToGroupDialog(activity: Activity, id: Long, onGroupChanged: (() -> Unit)? = null) {
        val info = Realm.getDefaultInstance().use { r ->
            val conv = r.where(Conversation::class.java).equalTo("id", id).findFirst() ?: return@use null
            val addresses = conv.recipients.mapNotNull { it.address.takeIf(String::isNotBlank) }
            val currentGroup = SmsGroups.resolveGroup(activity, conv)
            Triple(conv.getTitle(), addresses, currentGroup)
        } ?: return

        val (title, addresses, currentGroup) = info
        val assignable = SmsGroups.assignableTabs(activity)
        val hasManual = SmsGroups.hasManualAssignment(activity, id, addresses)

        val entries = mutableListOf<String>()
        assignable.forEach { tab ->
            val mark = if (tab.id == currentGroup) " ✓" else ""
            entries.add("${tab.name}$mark")
        }
        val createIdx = entries.size
        entries.add("+ Create new group…")
        val resetIdx = if (hasManual) entries.size.also { entries.add("Reset to automatic") } else -1

        TextoDialogs.builder(activity)
            .setTitle("Move \"$title\" to group")
            .setItems(entries.toTypedArray()) { _, idx ->
                when {
                    idx == createIdx -> {
                        SmsGroupTabsView.showCreateGroupDialog(activity) { created ->
                            SmsGroups.assignConversation(activity, id, addresses, created.id)
                            Toast.makeText(activity, "Moved to ${created.name}", Toast.LENGTH_SHORT).show()
                            onGroupChanged?.invoke()
                        }
                    }
                    idx == resetIdx -> {
                        SmsGroups.assignConversation(activity, id, addresses, null)
                        Toast.makeText(activity, "Restored automatic grouping", Toast.LENGTH_SHORT).show()
                        onGroupChanged?.invoke()
                    }
                    idx in assignable.indices -> {
                        val target = assignable[idx]
                        SmsGroups.assignConversation(activity, id, addresses, target.id)
                        Toast.makeText(activity, "Moved to ${target.name}", Toast.LENGTH_SHORT).show()
                        onGroupChanged?.invoke()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showBatchMoveToGroupDialog(activity: Activity, threadIds: List<Long>, onGroupChanged: (() -> Unit)? = null) {
        if (threadIds.isEmpty()) return
        if (threadIds.size == 1) {
            showMoveToGroupDialog(activity, threadIds.first(), onGroupChanged)
            return
        }
        val items = Realm.getDefaultInstance().use { r ->
            threadIds.mapNotNull { tid ->
                val conv = r.where(Conversation::class.java).equalTo("id", tid).findFirst() ?: return@mapNotNull null
                tid to conv.recipients.mapNotNull { it.address.takeIf(String::isNotBlank) }
            }
        }
        if (items.isEmpty()) return

        val assignable = SmsGroups.assignableTabs(activity)
        val entries = assignable.map { it.name }.toMutableList()
        val createIdx = entries.size
        entries.add("+ Create new group…")
        val resetIdx = entries.size
        entries.add("Reset to automatic")

        TextoDialogs.builder(activity)
            .setTitle("Move ${items.size} conversations to group")
            .setItems(entries.toTypedArray()) { _, idx ->
                when {
                    idx == createIdx -> {
                        SmsGroupTabsView.showCreateGroupDialog(activity) { created ->
                            SmsGroups.assignConversations(activity, items, created.id)
                            Toast.makeText(activity, "Moved ${items.size} conversations to ${created.name}", Toast.LENGTH_SHORT).show()
                            onGroupChanged?.invoke()
                        }
                    }
                    idx == resetIdx -> {
                        SmsGroups.assignConversations(activity, items, null)
                        Toast.makeText(activity, "Restored automatic grouping for ${items.size} conversations", Toast.LENGTH_SHORT).show()
                        onGroupChanged?.invoke()
                    }
                    idx in assignable.indices -> {
                        val target = assignable[idx]
                        SmsGroups.assignConversations(activity, items, target.id)
                        Toast.makeText(activity, "Moved ${items.size} conversations to ${target.name}", Toast.LENGTH_SHORT).show()
                        onGroupChanged?.invoke()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

}
