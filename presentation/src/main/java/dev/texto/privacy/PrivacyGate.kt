package dev.texto.privacy

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import dev.octoshrimpy.quik.feature.main.MainActivity
import dev.octoshrimpy.quik.model.Conversation
import dev.octoshrimpy.quik.model.MmsPart
import io.realm.Realm

object PrivacyGate : Application.ActivityLifecycleCallbacks {
    const val UTILITY_UNLOCK = 4812
    private fun isUtility(a: Activity) = a.javaClass.simpleName in setOf("BackupActivity", "MessageUtilsActivity", "ScheduledActivity")
    fun protectedTools(a: Activity?) = a?.intent?.getBooleanExtra("protected_tools", false) == true && unlocked
    val session = VaultSession()
    val unlocked get() = session.unlocked
    var launchingExternalPicker = false
    @Volatile private var returnToInboxOnResume = false
    @Volatile private var currentActivityRef: java.lang.ref.WeakReference<Activity>? = null
    private var started = 0

    fun currentActivity(): Activity? =
        currentActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun consumeReturnToInbox(): Boolean {
        val value = returnToInboxOnResume
        returnToInboxOnResume = false
        return value
    }

    fun showDirectPinFingerprintSetup(activity: Activity, onConfigured: () -> Unit) {
        val policy = TextoPolicy(activity)
        val d = activity.resources.displayMetrics.density
        val ink = TextoAppearance.readableText(activity)
        val hasBiometric = androidx.biometric.BiometricManager.from(activity)
            .canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((22 * d).toInt(), (8 * d).toInt(), (22 * d).toInt(), 0)
        }
        container.addView(android.widget.TextView(activity).apply {
            text = if (hasBiometric) {
                "Create a 6–12 digit PIN to protect locked messages. Fingerprint unlock will be enabled automatically."
            } else {
                "Create a 6–12 digit PIN to protect locked messages."
            }
            textSize = 14f
            setTextColor(ink)
            setPadding(0, 0, 0, (12 * d).toInt())
        })
        fun pinField(hintText: String) = com.google.android.material.textfield.TextInputEditText(activity).apply {
            hint = hintText
            setTextColor(ink)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            container.addView(this)
        }
        val first = pinField("New PIN (6–12 digits)")
        val second = pinField("Confirm PIN")
        val dialog = TextoDialogs.builder(activity)
            .setTitle(if (hasBiometric) "Set up Fingerprint & PIN" else "Set up Privacy PIN")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val value = first.text?.toString().orEmpty()
                if (!value.matches(Regex("[0-9]{6,12}")) || value != second.text?.toString().orEmpty()) {
                    first.error = "Use 6–12 matching digits"
                    return@setOnClickListener
                }
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled = false
                Thread {
                    policy.setPin(value)
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        dialog.dismiss()
                        Toast.makeText(
                            activity,
                            if (hasBiometric) "PIN & fingerprint protection enabled." else "Privacy PIN enabled.",
                            Toast.LENGTH_SHORT
                        ).show()
                        onConfigured()
                    }
                }.start()
            }
        }
        dialog.show()
    }

    fun pullDown(activity: MainActivity) {
        if (!TextoPolicy(activity).hasPin()) {
            showDirectPinFingerprintSetup(activity) {
                session.request()
                if (session.authenticate()) {
                    activity.startActivity(Intent(activity, VaultActivity::class.java))
                }
            }
            return
        }
        session.request()
        activity.startActivity(Intent(activity, UnlockActivity::class.java))
    }
    fun openBin(activity: Activity) {
        if (!TextoPolicy(activity).hasPin()) {
            Toast.makeText(activity, "Create your privacy PIN first, then open Recycle bin.", Toast.LENGTH_LONG).show()
            activity.startActivity(Intent(activity, ProtectionActivity::class.java)); return
        }
        session.request()
        activity.startActivity(Intent(activity, UnlockActivity::class.java).putExtra("bin", true))
    }
    fun isLocked(activity: Activity, threadId: Long): Boolean = Realm.getDefaultInstance().use { realm ->
        realm.where(Conversation::class.java).equalTo("id", threadId).findFirst()?.recipients?.any {
            TextoPolicy(activity).decision(it.address).locked
        } == true
    }
    fun guardConversation(activity: Activity, threadId: Long): Boolean {
        if (unlocked || !isLocked(activity, threadId)) return true
        deny(activity)
        return false
    }
    fun requiresSecureWindow(a: Activity) = protected(a)
    private fun protected(a: Activity): Boolean {
        if (a is VaultActivity || a is TrashActivity) return true
        if (a is UnlockActivity || a is MainActivity) return false
        val policy = TextoPolicy(a)
        val uri = a.intent?.data
        if (uri?.scheme in listOf("sms", "smsto", "mms", "mmsto") &&
            uri?.schemeSpecificPart?.substringBefore('?')?.split(',', ';')?.any { policy.decision(it).locked } == true) return true
        if (isLocked(a, a.intent?.getLongExtra("threadId", 0) ?: 0)) return true
        val partId = a.intent?.getLongExtra("partId", 0) ?: 0
        if (partId != 0L && Realm.getDefaultInstance().use { realm ->
                realm.where(MmsPart::class.java).equalTo("id", partId).findFirst()?.messages?.any { isLocked(a, it.threadId) || it.trashedAt > 0 } == true
            }) return true
        return isUtility(a) && a.intent.getBooleanExtra("protected_tools", false)
    }
    private fun deny(a: Activity) {
        a.window.decorView.visibility = View.INVISIBLE
        Toast.makeText(a, "This conversation is private.", Toast.LENGTH_LONG).show()
        a.finish()
    }
    override fun onActivityCreated(a: Activity, state: Bundle?) {
        if (protected(a)) {
            a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (!unlocked) a.window.decorView.visibility = View.INVISIBLE
        }
    }
    override fun onActivityStarted(a: Activity) {
        started++
        currentActivityRef = java.lang.ref.WeakReference(a)
    }
    override fun onActivityResumed(a: Activity) {
        if (a.isFinishing) return
        currentActivityRef = java.lang.ref.WeakReference(a)
        launchingExternalPicker = false
        if (a is MainActivity) session.lock()
        if (protected(a)) {
            a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (!unlocked && isUtility(a)) {
                a.window.decorView.visibility = View.INVISIBLE
                session.request()
                a.startActivityForResult(Intent(a, UnlockActivity::class.java).putExtra("utility", true), UTILITY_UNLOCK)
            } else if (!unlocked) deny(a) else a.window.decorView.visibility = View.VISIBLE
        }
    }
    override fun onActivityPaused(a: Activity) { if (protected(a)) a.window.decorView.visibility = View.INVISIBLE }
    override fun onActivityStopped(a: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0 && !a.isChangingConfigurations && !launchingExternalPicker) {
            session.lock()
            returnToInboxOnResume = true
        }
    }
    override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {
        if (currentActivityRef?.get() === a) {
            currentActivityRef = null
        }
    }
}
