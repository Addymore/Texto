package dev.texto.privacy

import android.os.Bundle
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.model.Message
import io.realm.Realm
import io.realm.Sort
import java.text.DateFormat
import java.util.Date

class TrashActivity : AppCompatActivity() {
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    override fun onCreate(state: Bundle?) { setTheme(R.style.TextoTheme); TextoTheme.apply(this); super.onCreate(state); window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    override fun onResume() { super.onResume(); if (!PrivacyGate.unlocked) { finish(); return }; render() }
    override fun onPause() { dialog?.dismiss(); super.onPause() }
    private fun render() {
        if (!PrivacyGate.unlocked) { finish(); return }
        val prefs = TextoPolicy(this).preferences
        val days = TrashRetention.days(prefs.getInt("bin_days", 30))
        val d = resources.displayMetrics.density
        val ink = TextoAppearance.readableText(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((24*d).toInt(), (36*d).toInt(), (24*d).toInt(), (16*d).toInt()) }
        root.addView(TextView(this).apply { text = "Recycle bin"; textSize = 32f; setTextColor(ink) })
        root.addView(TextView(this).apply { text = "Protected by your privacy PIN. Tap a message to restore it. SMS and MMS attachments are retained until expiry."; textSize = 15f; setTextColor(ink); setPadding(0,16,0,16) })
        root.addView(MaterialButton(this).apply { text = "Auto-delete after $days days"; setIconResource(R.drawable.ic_av_timer_black_24dp); TextoAppearance.styleSettingsCard(this); setOnClickListener {
            dialog = dev.texto.privacy.TextoDialogs.builder(this@TrashActivity).setTitle("Keep deleted messages")
                .setSingleChoiceItems(arrayOf("30 days", "60 days", "90 days"), TrashRetention.choices.indexOf(days)) { choice, index ->
                    val selected = TrashRetention.choices[index]
                    choice.dismiss()
                    dialog = dev.texto.privacy.TextoDialogs.builder(this@TrashActivity).setTitle("Keep for $selected days?")
                        .setMessage("Age is measured from when each message was deleted. Items older than $selected days will be permanently removed at the next cleanup.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Apply") { _, _ ->
                            if (PrivacyGate.unlocked) { prefs.edit().putInt("bin_days", selected).apply(); TrashStore.schedule(this@TrashActivity); render() }
                        }.show()
                }.setNegativeButton("Cancel", null).show()
        } })
        val entries = Realm.getDefaultInstance().use { realm -> realm.refresh(); realm.copyFromRealm(realm.where(Message::class.java).greaterThan("trashedAt", 0L).sort("trashedAt", Sort.DESCENDING).findAll()) }
        if (entries.isNotEmpty()) {
            root.addView(MaterialButton(this).apply {
                text = "Empty recycle bin now (${entries.size})"
                setIconResource(R.drawable.ic_delete_white_24dp)
                TextoAppearance.styleSettingsCard(this)
                setOnClickListener {
                    dialog = TextoDialogs.builder(this@TrashActivity)
                        .setTitle("Empty recycle bin?")
                        .setMessage("Permanently delete all ${entries.size} trashed message(s)? This cannot be undone.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Empty now") { _, _ ->
                            if (!PrivacyGate.unlocked) return@setPositiveButton
                            Thread {
                                val res = runCatching { TrashStore(this@TrashActivity).emptyAll() }
                                runOnUiThread {
                                    if (!isDestroyed && PrivacyGate.unlocked) {
                                        val pair = res.getOrNull()
                                        if (pair != null && pair.second > 0) {
                                            Toast.makeText(
                                                this@TrashActivity,
                                                if (pair.first) "Recycle bin emptied (${pair.second} deleted)"
                                                else "Deleted ${pair.second}; some items could not be removed yet.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            render()
                                        } else {
                                            Toast.makeText(this@TrashActivity, "Could not empty recycle bin. Ensure Texto is your default SMS app.", Toast.LENGTH_LONG).show()
                                            render()
                                        }
                                    }
                                }
                            }.start()
                        }.show()
                }
            })
        }
        if (entries.isEmpty()) root.addView(TextView(this).apply { text = "Your recycle bin is empty"; textSize = 18f; setTextColor(ink) })
        val list = ListView(this).apply { divider = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT); dividerHeight = (8*d).toInt() }
        val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
        list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, entries.map {
            "${it.address}\n${it.getSummary().take(140)}\nExpires ${date.format(Date(TrashRetention.expiresAt(it.trashedAt, days)))}"
        }) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View =
                super.getView(position, convertView, parent).also { TextoAppearance.styleSettingsCard(it) }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val message = entries[position]
            dialog = dev.texto.privacy.TextoDialogs.builder(this).setTitle("Trashed message").setMessage(message.getSummary())
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Delete permanently") { _, _ ->
                    if (!PrivacyGate.unlocked) return@setNeutralButton
                    Thread {
                        val result = runCatching { TrashStore(this).purgeIds(listOf(message.id)) }
                        runOnUiThread {
                            if (!isDestroyed && PrivacyGate.unlocked) {
                                result.onSuccess { render() }
                                    .onFailure { Toast.makeText(this, "Could not delete permanently.", Toast.LENGTH_LONG).show() }
                            }
                        }
                    }.start()
                }
                .setPositiveButton("Restore") { _, _ ->
                    if (!PrivacyGate.unlocked) return@setPositiveButton
                    Thread {
                        val result = runCatching { TrashStore(this).restore(listOf(message.id)) }
                        runOnUiThread { if (!isDestroyed && PrivacyGate.unlocked) {
                            result.onSuccess { render() }.onFailure { Toast.makeText(this, "Could not restore. Please try again.", Toast.LENGTH_LONG).show() }
                        } }
                    }.start()
                }.show()
        }
        root.addView(list, LinearLayout.LayoutParams(-1,0,1f))
        root.addView(TextView(this).apply { text = "Cleanup runs daily and when Texto opens. Android may defer it while the phone is idle. Restored private numbers remain locked."; textSize = 12f; setTextColor(ink) })
        root.addView(MaterialButton(this).apply { text = "Lock and close"; setIconResource(R.drawable.ic_texto_privacy); TextoAppearance.styleSettingsCard(this); setOnClickListener { PrivacyGate.session.lock(); finish() } })
        setContentView(root)
    }
}
